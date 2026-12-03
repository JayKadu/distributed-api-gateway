package com.apigw.gateway.ratelimit;

import com.apigw.gateway.auth.AuthenticatedUser;
import com.apigw.gateway.config.GatewayProperties;
import com.apigw.gateway.metrics.GatewayMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimitFilterTest {

    private static final RateLimitPolicy FREE = new RateLimitPolicy(20, 10, 10);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private RateLimitFilter filter(Mono<RateLimitDecision> limiterResult, boolean failOpen) {
        RateLimiter limiter = new RateLimiter() {
            public Algorithm algorithm() { return Algorithm.TOKEN_BUCKET; }
            public Mono<RateLimitDecision> tryAcquire(String key, RateLimitPolicy policy) { return limiterResult; }
        };
        RateLimitConfigService config = mock(RateLimitConfigService.class);
        when(config.current()).thenReturn(new RateLimitConfig(Algorithm.TOKEN_BUCKET, Map.of("free", FREE)));
        var props = new GatewayProperties(null, null,
                new GatewayProperties.RateLimit(Algorithm.TOKEN_BUCKET, Map.of("free", FREE),
                        Duration.ofMillis(100), failOpen, Duration.ofSeconds(2)));
        return new RateLimitFilter(List.of(limiter), config, new GatewayMetrics(registry), props);
    }

    private static MockServerWebExchange exchange() {
        var ex = MockServerWebExchange.from(MockServerHttpRequest.get("/api/users/items"));
        ex.getAttributes().put(AuthenticatedUser.ATTRIBUTE, new AuthenticatedUser("alice", "free", List.of("USER")));
        return ex;
    }

    private double decisions(String outcome) {
        var c = registry.find("gateway.ratelimit.decisions").tag("outcome", outcome).counter();
        return c == null ? 0 : c.count();
    }

    @Test
    void allowedRequestIsForwardedExactlyOnceAndNotTurnedInto503() {
        AtomicInteger forwarded = new AtomicInteger();
        GatewayFilterChain chain = ex -> Mono.fromRunnable(forwarded::incrementAndGet); // completes empty, like the real chain
        var ex = exchange();

        filter(Mono.just(new RateLimitDecision(true, 9, 0, false)), true).filter(ex, chain).block();

        assertThat(forwarded).hasValue(1);
        assertThat(ex.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ex.getResponse().getHeaders().getFirst(RateLimitFilter.HEADER_REMAINING)).isEqualTo("9");
        assertThat(decisions("allowed")).isEqualTo(1);
        assertThat(decisions("fail_closed")).isZero();
    }

    @Test
    void rejectedRequestGets429WithRetryAfter() {
        AtomicInteger forwarded = new AtomicInteger();
        var ex = exchange();

        filter(Mono.just(new RateLimitDecision(false, 0, 1500, false)), true)
                .filter(ex, e -> Mono.fromRunnable(forwarded::incrementAndGet)).block();

        assertThat(forwarded).hasValue(0);
        assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(ex.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("2");
    }

    @Test
    void redisFailureFailsOpenWhenConfigured() {
        AtomicInteger forwarded = new AtomicInteger();
        var ex = exchange();

        filter(Mono.error(new RuntimeException("redis down")), true)
                .filter(ex, e -> Mono.fromRunnable(forwarded::incrementAndGet)).block();

        assertThat(forwarded).hasValue(1);
        assertThat(decisions("fail_open")).isEqualTo(1);
    }

    @Test
    void redisFailureFailsClosedWhenConfigured() {
        AtomicInteger forwarded = new AtomicInteger();
        var ex = exchange();

        filter(Mono.never(), false) // never answers -> hits the 100ms timeout
                .filter(ex, e -> Mono.fromRunnable(forwarded::incrementAndGet)).block();

        assertThat(forwarded).hasValue(0);
        assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(decisions("fail_closed")).isEqualTo(1);
    }
}
