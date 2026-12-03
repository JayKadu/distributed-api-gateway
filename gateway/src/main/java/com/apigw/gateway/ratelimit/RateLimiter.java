package com.apigw.gateway.ratelimit;

import reactor.core.publisher.Mono;

public interface RateLimiter {

    Algorithm algorithm();

    /**
     * Atomically checks and consumes one unit of quota for {@code key}.
     */
    Mono<RateLimitDecision> tryAcquire(String key, RateLimitPolicy policy);
}
