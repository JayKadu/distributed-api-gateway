package com.apigw.gateway.ratelimit;

import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class TokenBucketRateLimiter extends RedisScriptRateLimiter {

    public TokenBucketRateLimiter(ReactiveStringRedisTemplate redis) {
        super(redis, "scripts/token_bucket.lua");
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.TOKEN_BUCKET;
    }

    @Override
    protected List<String> args(RateLimitPolicy policy) {
        return List.of(
                String.valueOf(policy.burst()),
                String.valueOf(policy.refillPerSecond()),
                "1");
    }
}
