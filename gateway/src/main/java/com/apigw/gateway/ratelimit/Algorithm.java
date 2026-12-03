package com.apigw.gateway.ratelimit;

public enum Algorithm {
    /** Smooth refill with a configurable burst. Two numbers of state per key. */
    TOKEN_BUCKET("tb"),
    /** Exact count over a rolling window. One sorted-set entry per accepted request. */
    SLIDING_WINDOW_LOG("swl"),
    /** Weighted blend of two fixed windows. O(1) state, small approximation error. */
    SLIDING_WINDOW_COUNTER("swc");

    private final String keyPrefix;

    Algorithm(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public String keyPrefix() {
        return keyPrefix;
    }
}
