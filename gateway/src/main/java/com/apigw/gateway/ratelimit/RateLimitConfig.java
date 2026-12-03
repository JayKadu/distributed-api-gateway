package com.apigw.gateway.ratelimit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

/**
 * The runtime-adjustable limiter configuration shared by all replicas via Redis.
 */
public record RateLimitConfig(
        @NotNull Algorithm algorithm,
        @NotEmpty Map<String, @Valid RateLimitPolicy> tiers) {

    public RateLimitPolicy policyFor(String tier) {
        RateLimitPolicy policy = tiers.get(tier);
        return policy != null ? policy : tiers.get("free");
    }
}
