package com.apigw.gateway.ratelimit;

import com.apigw.gateway.config.GatewayProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Holds the active limiter config. The source of truth lives in Redis so an admin change on
 * any replica reaches every replica within one refresh interval; each replica keeps a local
 * copy so the hot path never pays an extra Redis round trip to read it.
 */
@Service
public class RateLimitConfigService {

    static final String CONFIG_KEY = "gw:ratelimit:config";
    private static final Logger log = LoggerFactory.getLogger(RateLimitConfigService.class);

    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final GatewayProperties.RateLimit props;
    private final RateLimitConfig defaults;
    private final AtomicReference<RateLimitConfig> current;
    private Disposable refresher;

    public RateLimitConfigService(ReactiveStringRedisTemplate redis, ObjectMapper mapper, GatewayProperties properties) {
        this.redis = redis;
        this.mapper = mapper;
        this.props = properties.rateLimit();
        this.defaults = new RateLimitConfig(props.defaultAlgorithm(), Map.copyOf(props.tiers()));
        this.current = new AtomicReference<>(defaults);
    }

    @PostConstruct
    void startRefreshing() {
        refresher = Flux.interval(props.configRefresh())
                .onBackpressureDrop()
                .concatMap(tick -> load().onErrorResume(e -> {
                    log.debug("Could not refresh rate limit config from Redis: {}", e.toString());
                    return Mono.empty();
                }))
                .subscribe();
    }

    @PreDestroy
    void stopRefreshing() {
        if (refresher != null) {
            refresher.dispose();
        }
    }

    public RateLimitConfig current() {
        return current.get();
    }

    public RateLimitConfig defaults() {
        return defaults;
    }

    Mono<RateLimitConfig> load() {
        return redis.opsForValue().get(CONFIG_KEY)
                .map(this::parse)
                .defaultIfEmpty(defaults)
                .doOnNext(config -> {
                    RateLimitConfig previous = current.getAndSet(config);
                    if (!config.equals(previous)) {
                        log.info("Rate limit config changed: algorithm={} tiers={}", config.algorithm(), config.tiers());
                    }
                });
    }

    public Mono<RateLimitConfig> update(RateLimitConfig config) {
        return redis.opsForValue().set(CONFIG_KEY, serialize(config))
                .doOnSuccess(ok -> current.set(config))
                .thenReturn(config);
    }

    public Mono<RateLimitConfig> reset() {
        return redis.delete(CONFIG_KEY)
                .doOnSuccess(n -> current.set(defaults))
                .thenReturn(defaults);
    }

    private RateLimitConfig parse(String json) {
        try {
            return mapper.readValue(json, RateLimitConfig.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt rate limit config in Redis", e);
        }
    }

    private String serialize(RateLimitConfig config) {
        try {
            return mapper.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
