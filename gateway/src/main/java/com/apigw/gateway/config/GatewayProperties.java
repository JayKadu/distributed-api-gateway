package com.apigw.gateway.config;

import com.apigw.gateway.ratelimit.Algorithm;
import com.apigw.gateway.ratelimit.RateLimitPolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Typed view of the {@code gateway.*} section of application.yml.
 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(Jwt jwt, Auth auth, RateLimit rateLimit) {

    public record Jwt(String secret, String issuer, Duration ttl) {
    }

    /**
     * @param users        fixed demo accounts (plain-text passwords: this is a demo, not an identity provider)
     * @param demoMode     when true, any username may log in with {@code demoPassword}; used by the load test
     * @param demoPassword shared password for demo-mode logins
     */
    public record Auth(List<DemoUser> users, boolean demoMode, String demoPassword) {
    }

    public record DemoUser(String username, String password, String tier, List<String> roles) {
    }

    /**
     * @param defaultAlgorithm algorithm used until an admin changes it at runtime
     * @param tiers            per-tier policies (tier comes from the JWT {@code tier} claim)
     * @param redisTimeout     max time to wait for Redis before applying the failure policy
     * @param failOpen         if Redis is unavailable, allow (true) or reject with 503 (false)
     * @param configRefresh    how often each instance re-reads the shared config from Redis
     */
    public record RateLimit(Algorithm defaultAlgorithm,
                            Map<String, RateLimitPolicy> tiers,
                            Duration redisTimeout,
                            boolean failOpen,
                            Duration configRefresh) {
    }
}
