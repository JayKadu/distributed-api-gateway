package com.apigw.gateway.ratelimit;

import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class SlidingWindowLogRateLimiter extends RedisScriptRateLimiter {

    public SlidingWindowLogRateLimiter(ReactiveStringRedisTemplate redis) {
        super(redis, "scripts/sliding_window_log.lua");
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.SLIDING_WINDOW_LOG;
    }

    @Override
    protected List<String> args(RateLimitPolicy policy) {
        // Unique member so two requests in the same millisecond are both recorded.
        return List.of(
                String.valueOf(policy.limit()),
                String.valueOf(policy.windowMillis()),
                UUID.randomUUID().toString());
    }
}
