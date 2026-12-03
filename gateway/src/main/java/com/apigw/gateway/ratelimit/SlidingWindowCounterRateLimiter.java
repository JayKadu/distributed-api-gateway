package com.apigw.gateway.ratelimit;

import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class SlidingWindowCounterRateLimiter extends RedisScriptRateLimiter {

    public SlidingWindowCounterRateLimiter(ReactiveStringRedisTemplate redis) {
        super(redis, "scripts/sliding_window_counter.lua");
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.SLIDING_WINDOW_COUNTER;
    }

    @Override
    protected List<String> args(RateLimitPolicy policy) {
        return List.of(String.valueOf(policy.limit()), String.valueOf(policy.windowMillis()));
    }
}
