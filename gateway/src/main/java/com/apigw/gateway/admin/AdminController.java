package com.apigw.gateway.admin;

import com.apigw.gateway.config.InstanceInfo;
import com.apigw.gateway.ratelimit.Algorithm;
import com.apigw.gateway.ratelimit.RateLimitConfig;
import com.apigw.gateway.ratelimit.RateLimitConfigService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Runtime limiter configuration. Requires the ADMIN role (enforced by JwtAuthenticationFilter).
 */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final RateLimitConfigService configService;
    private final InstanceInfo instance;

    public AdminController(RateLimitConfigService configService, InstanceInfo instance) {
        this.configService = configService;
        this.instance = instance;
    }

    public record ConfigView(RateLimitConfig active, RateLimitConfig defaults, List<Algorithm> algorithms, String instance) {
    }

    @GetMapping("/config")
    public ConfigView config() {
        return view(configService.current());
    }

    @PutMapping("/config")
    public Mono<ConfigView> update(@Valid @RequestBody RateLimitConfig config) {
        if (!config.tiers().containsKey("free")) {
            return Mono.error(new IllegalArgumentException("A 'free' tier is required as the fallback policy"));
        }
        return configService.update(config).map(this::view);
    }

    @PostMapping("/config/reset")
    public Mono<ConfigView> reset() {
        return configService.reset().map(this::view);
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("status", 400, "error", "bad_request", "message", e.getMessage()));
    }

    private ConfigView view(RateLimitConfig active) {
        return new ConfigView(active, configService.defaults(), Arrays.asList(Algorithm.values()), instance.id());
    }
}
