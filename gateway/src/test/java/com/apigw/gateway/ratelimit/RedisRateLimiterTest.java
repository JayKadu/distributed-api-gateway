package com.apigw.gateway.ratelimit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real Lua scripts against a real Redis. Skipped automatically when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisRateLimiterTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static LettuceConnectionFactory factoryA;
    private static LettuceConnectionFactory factoryB;
    /** Two independent connections stand in for two gateway replicas. */
    private static ReactiveStringRedisTemplate replicaA;
    private static ReactiveStringRedisTemplate replicaB;

    @BeforeAll
    static void connect() {
        factoryA = connect(REDIS.getHost(), REDIS.getMappedPort(6379));
        factoryB = connect(REDIS.getHost(), REDIS.getMappedPort(6379));
        replicaA = new ReactiveStringRedisTemplate(factoryA);
        replicaB = new ReactiveStringRedisTemplate(factoryB);
    }

    @AfterAll
    static void close() {
        factoryA.destroy();
        factoryB.destroy();
    }

    private static LettuceConnectionFactory connect(String host, int port) {
        LettuceConnectionFactory f = new LettuceConnectionFactory(host, port);
        f.afterPropertiesSet();
        f.start();
        return f;
    }

    private static String key() {
        return "test:" + UUID.randomUUID();
    }

    private static long countAllowed(RateLimiter limiter, String key, RateLimitPolicy policy, int requests) {
        return Flux.range(0, requests)
                .concatMap(i -> limiter.tryAcquire(key, policy))
                .filter(RateLimitDecision::allowed)
                .count()
                .block();
    }

    @Test
    void tokenBucketAllowsBurstThenRejects() {
        RateLimiter limiter = new TokenBucketRateLimiter(replicaA);
        // 1 token/s refill, burst of 5: a quick burst of 10 should let ~5 through.
        RateLimitPolicy policy = new RateLimitPolicy(10, 10, 5);

        long allowed = countAllowed(limiter, key(), policy, 10);

        assertThat(allowed).isBetween(5L, 6L);
    }

    @Test
    void tokenBucketReportsRetryAfterWhenEmpty() {
        RateLimiter limiter = new TokenBucketRateLimiter(replicaA);
        RateLimitPolicy policy = new RateLimitPolicy(1, 1, 1);
        String key = key();

        limiter.tryAcquire(key, policy).block();
        RateLimitDecision second = limiter.tryAcquire(key, policy).block();

        assertThat(second.allowed()).isFalse();
        assertThat(second.retryAfterMs()).isBetween(1L, 1000L);
    }

    @Test
    void slidingWindowLogIsExact() {
        RateLimiter limiter = new SlidingWindowLogRateLimiter(replicaA);
        RateLimitPolicy policy = new RateLimitPolicy(7, 60, 1);

        assertThat(countAllowed(limiter, key(), policy, 20)).isEqualTo(7);
    }

    @Test
    void slidingWindowCounterCapsWithinWindow() {
        RateLimiter limiter = new SlidingWindowCounterRateLimiter(replicaA);
        RateLimitPolicy policy = new RateLimitPolicy(7, 60, 1);

        // Approximate algorithm, but it must never exceed the limit.
        assertThat(countAllowed(limiter, key(), policy, 20)).isBetween(1L, 7L);
    }

    @Test
    void limitIsSharedAcrossReplicas() {
        // The "distributed" property: two gateways hammering the same user concurrently
        // must together admit no more than the limit.
        RateLimitPolicy policy = new RateLimitPolicy(50, 60, 1);
        String key = key();
        RateLimiter a = new SlidingWindowLogRateLimiter(replicaA);
        RateLimiter b = new SlidingWindowLogRateLimiter(replicaB);

        long allowed = Flux.range(0, 200)
                .flatMap(i -> (i % 2 == 0 ? a : b).tryAcquire(key, policy), 64)
                .filter(RateLimitDecision::allowed)
                .count()
                .block();

        assertThat(allowed).isEqualTo(50);
    }

    @Test
    void separateKeysAreIndependent() {
        RateLimiter limiter = new SlidingWindowLogRateLimiter(replicaA);
        RateLimitPolicy policy = new RateLimitPolicy(3, 60, 1);

        assertThat(List.of(countAllowed(limiter, key(), policy, 5), countAllowed(limiter, key(), policy, 5)))
                .containsExactly(3L, 3L);
    }
}
