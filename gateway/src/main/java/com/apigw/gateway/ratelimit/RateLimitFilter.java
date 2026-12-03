package com.apigw.gateway.ratelimit;

import com.apigw.gateway.auth.AuthenticatedUser;
import com.apigw.gateway.config.GatewayProperties;
import com.apigw.gateway.metrics.GatewayMetrics;
import com.apigw.gateway.web.ErrorResponses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Applies the active rate limit to every routed request, keyed by the authenticated user.
 * Adds the conventional X-RateLimit-* headers and returns 429 with Retry-After when rejected.
 */
@Component
public class RateLimitFilter implements GlobalFilter, Ordered {

    public static final String HEADER_LIMIT = "X-RateLimit-Limit";
    public static final String HEADER_REMAINING = "X-RateLimit-Remaining";
    public static final String HEADER_ALGORITHM = "X-RateLimit-Algorithm";
    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final Map<Algorithm, RateLimiter> limiters = new EnumMap<>(Algorithm.class);
    private final RateLimitConfigService configService;
    private final GatewayMetrics metrics;
    private final GatewayProperties.RateLimit props;

    public RateLimitFilter(List<RateLimiter> limiters, RateLimitConfigService configService,
                           GatewayMetrics metrics, GatewayProperties properties) {
        limiters.forEach(l -> this.limiters.put(l.algorithm(), l));
        this.configService = configService;
        this.metrics = metrics;
        this.props = properties.rateLimit();
    }

    @Override
    public int getOrder() {
        // Before the routing filters, so rejected requests never reach a backend.
        return -100;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        AuthenticatedUser user = exchange.getAttribute(AuthenticatedUser.ATTRIBUTE);
        String tier = user != null ? user.tier() : "anonymous";
        String subject = user != null ? user.subject() : "ip:" + clientIp(exchange);

        RateLimitConfig config = configService.current();
        Algorithm algorithm = config.algorithm();
        RateLimitPolicy policy = config.policyFor(tier);
        // Policy values are part of the key so changing a tier's policy starts fresh counters
        // instead of reinterpreting state written under different parameters.
        String key = "rl:" + algorithm.keyPrefix() + ":" + tier + ":"
                + policy.limit() + "-" + policy.windowSeconds() + "-" + policy.burst() + ":" + subject;

        long start = System.nanoTime();
        return limiters.get(algorithm).tryAcquire(key, policy)
                .timeout(props.redisTimeout())
                .doOnNext(d -> metrics.recordRedisLatency(algorithm, System.nanoTime() - start))
                .onErrorResume(e -> {
                    log.warn("Rate limiter unavailable ({}), failOpen={}", e.toString(), props.failOpen());
                    return Mono.just(props.failOpen() ? RateLimitDecision.failOpen() : RateLimitDecision.failClosed());
                })
                // Note: no switchIfEmpty after this flatMap. chain.filter() completes empty
                // for every successful request, so an empty signal can't mean "limiter failed".
                .flatMap(decision -> apply(exchange, chain, decision, algorithm, tier, policy));
    }

    private Mono<Void> apply(ServerWebExchange exchange, GatewayFilterChain chain, RateLimitDecision decision,
                             Algorithm algorithm, String tier, RateLimitPolicy policy) {
        HttpHeaders headers = exchange.getResponse().getHeaders();
        headers.set(HEADER_ALGORITHM, algorithm.name());
        headers.set(HEADER_LIMIT, String.valueOf(algorithm == Algorithm.TOKEN_BUCKET ? policy.burst() : policy.limit()));
        if (decision.remaining() >= 0) {
            headers.set(HEADER_REMAINING, String.valueOf(decision.remaining()));
        }

        if (decision.degraded()) {
            if (decision.allowed()) {
                metrics.recordDecision(algorithm, tier, "fail_open");
                return chain.filter(exchange);
            }
            metrics.recordDecision(algorithm, tier, "fail_closed");
            return ErrorResponses.write(exchange, HttpStatus.SERVICE_UNAVAILABLE,
                    "rate_limiter_unavailable", "Rate limiter backend is unavailable");
        }
        if (decision.allowed()) {
            metrics.recordDecision(algorithm, tier, "allowed");
            return chain.filter(exchange);
        }

        metrics.recordDecision(algorithm, tier, "rejected");
        long retryAfterSeconds = Math.max(1, (decision.retryAfterMs() + 999) / 1000);
        headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        return ErrorResponses.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
                "Rate limit exceeded; retry in " + decision.retryAfterMs() + " ms");
    }

    private static String clientIp(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote != null && remote.getAddress() != null ? remote.getAddress().getHostAddress() : "unknown";
    }
}
