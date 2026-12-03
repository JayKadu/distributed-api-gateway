package com.apigw.gateway.metrics;

import com.apigw.gateway.ratelimit.Algorithm;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Custom meters exported at /actuator/prometheus:
 * <ul>
 *   <li>{@code gateway_requests_seconds} - end-to-end latency histogram by route, status and result</li>
 *   <li>{@code gateway_ratelimit_decisions_total} - allow/reject counts by algorithm and tier</li>
 *   <li>{@code gateway_ratelimit_redis_seconds} - time spent in the limiter's Redis round trip</li>
 * </ul>
 */
@Component
public class GatewayMetrics {

    private final MeterRegistry registry;

    public GatewayMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordRequest(String route, int status, long nanos) {
        Timer.builder("gateway.requests")
                .description("Requests handled by the gateway")
                .tag("route", route)
                .tag("status", String.valueOf(status))
                .tag("result", result(status))
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(1))
                .maximumExpectedValue(Duration.ofSeconds(10))
                .register(registry)
                .record(nanos, TimeUnit.NANOSECONDS);
    }

    public void recordDecision(Algorithm algorithm, String tier, String outcome) {
        Counter.builder("gateway.ratelimit.decisions")
                .description("Rate limiter decisions")
                .tag("algorithm", algorithm.name())
                .tag("tier", tier)
                .tag("outcome", outcome)
                .register(registry)
                .increment();
    }

    public void recordRedisLatency(Algorithm algorithm, long nanos) {
        Timer.builder("gateway.ratelimit.redis")
                .description("Latency of the rate limiter Redis script")
                .tag("algorithm", algorithm.name())
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofNanos(100_000))
                .maximumExpectedValue(Duration.ofSeconds(1))
                .register(registry)
                .record(nanos, TimeUnit.NANOSECONDS);
    }

    static String result(int status) {
        if (status == 429) return "rate_limited";
        if (status == 401) return "unauthorized";
        if (status == 403) return "forbidden";
        if (status >= 500) return "server_error";
        if (status >= 400) return "client_error";
        return "success";
    }
}
