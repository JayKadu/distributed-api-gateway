package com.apigw.gateway.auth;

import com.apigw.gateway.config.GatewayProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minimal token endpoint. A real deployment would delegate to an identity provider;
 * the gateway's job is verifying tokens, which {@link JwtAuthenticationFilter} does.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final JwtService jwtService;
    private final GatewayProperties.Auth auth;
    private final Map<String, ?> knownTiers;

    public AuthController(JwtService jwtService, GatewayProperties properties) {
        this.jwtService = jwtService;
        this.auth = properties.auth();
        this.knownTiers = properties.rateLimit().tiers();
    }

    public record LoginRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.-]{1,64}") String username,
            @NotBlank String password,
            String tier) {
    }

    public record TokenResponse(String accessToken, String tokenType, long expiresIn,
                                String subject, String tier, List<String> roles) {
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        Optional<GatewayProperties.DemoUser> user = auth.users().stream()
                .filter(u -> u.username().equals(request.username()))
                .findFirst();

        String tier;
        List<String> roles;
        if (user.isPresent()) {
            if (!constantTimeEquals(user.get().password(), request.password())) {
                return invalidCredentials();
            }
            tier = user.get().tier();
            roles = user.get().roles();
        } else if (auth.demoMode() && constantTimeEquals(auth.demoPassword(), request.password())) {
            // Demo mode lets the load test mint tokens for many distinct users.
            tier = request.tier() != null && knownTiers.containsKey(request.tier()) ? request.tier() : "free";
            roles = List.of("USER");
        } else {
            return invalidCredentials();
        }

        String token = jwtService.issue(request.username(), tier, roles);
        return ResponseEntity.ok(new TokenResponse(token, "Bearer", jwtService.ttl().toSeconds(),
                request.username(), tier, roles));
    }

    private static ResponseEntity<Map<String, Object>> invalidCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("status", 401, "error", "invalid_credentials", "message", "Invalid username or password"));
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
    }
}
