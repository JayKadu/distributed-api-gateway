package com.apigw.gateway.ratelimit;

/**
 * @param allowed      whether the request may proceed
 * @param remaining    requests (or tokens) left right after this decision
 * @param retryAfterMs when rejected, how long until a retry could succeed
 * @param degraded     true when Redis was unreachable and the failure policy decided instead of the limiter
 */
public record RateLimitDecision(boolean allowed, long remaining, long retryAfterMs, boolean degraded) {

    /** Redis unavailable, policy says let traffic through unlimited. */
    public static RateLimitDecision failOpen() {
        return new RateLimitDecision(true, -1, 0, true);
    }

    /** Redis unavailable, policy says reject (503) rather than run unprotected. */
    public static RateLimitDecision failClosed() {
        return new RateLimitDecision(false, -1, 0, true);
    }
}
