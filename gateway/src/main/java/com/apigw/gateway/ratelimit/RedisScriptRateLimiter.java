package com.apigw.gateway.ratelimit;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;

/**
 * Base class for limiters implemented as a single Lua script. Running the whole
 * read-modify-write inside Redis makes each decision atomic across every gateway
 * replica, without locks and in one network round trip.
 */
abstract class RedisScriptRateLimiter implements RateLimiter {

    private final ReactiveStringRedisTemplate redis;
    @SuppressWarnings("rawtypes")
    private final RedisScript<List> script;

    protected RedisScriptRateLimiter(ReactiveStringRedisTemplate redis, String scriptPath) {
        this.redis = redis;
        // EVALSHA is used under the hood; the script body is only sent on a cache miss.
        this.script = RedisScript.of(new ClassPathResource(scriptPath), List.class);
    }

    protected abstract List<String> args(RateLimitPolicy policy);

    @Override
    public Mono<RateLimitDecision> tryAcquire(String key, RateLimitPolicy policy) {
        return redis.execute(script, List.of(key), args(policy))
                .collectList()
                .map(RedisScriptRateLimiter::flatten)
                .map(r -> new RateLimitDecision(r.get(0) == 1L, r.get(1), r.get(2), false));
    }

    @SuppressWarnings("rawtypes")
    private static List<Long> flatten(List<List> results) {
        List<Long> out = new ArrayList<>(3);
        for (List chunk : results) {
            for (Object o : chunk) {
                out.add(((Number) o).longValue());
            }
        }
        if (out.size() != 3) {
            throw new IllegalStateException("Unexpected rate limit script result: " + out);
        }
        return out;
    }
}
