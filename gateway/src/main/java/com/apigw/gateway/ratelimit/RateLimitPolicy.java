package com.apigw.gateway.ratelimit;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * One policy, interpreted by each algorithm:
 * <ul>
 *   <li>Sliding window (log/counter): at most {@code limit} requests in any {@code windowSeconds} span.</li>
 *   <li>Token bucket: refill at {@code limit / windowSeconds} tokens/s, holding at most {@code burst} tokens.</li>
 * </ul>
 */
public record RateLimitPolicy(
        @Min(1) @Max(1_000_000) int limit,
        @Min(1) @Max(86_400) int windowSeconds,
        @Min(1) @Max(1_000_000) int burst) {

    public double refillPerSecond() {
        return (double) limit / windowSeconds;
    }

    public long windowMillis() {
        return windowSeconds * 1000L;
    }
}
