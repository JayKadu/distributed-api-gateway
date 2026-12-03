package com.apigw.gateway.auth;

import com.apigw.gateway.config.GatewayProperties;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-1234";
    private final GatewayProperties.Jwt jwt = new GatewayProperties.Jwt(SECRET, "api-gateway", Duration.ofMinutes(5));

    @Test
    void roundTripsClaims() {
        JwtService service = new JwtService(jwt, Clock.systemUTC());
        String token = service.issue("alice", "pro", List.of("USER", "ADMIN"));

        AuthenticatedUser user = service.verify(token);

        assertThat(user.subject()).isEqualTo("alice");
        assertThat(user.tier()).isEqualTo("pro");
        assertThat(user.hasRole("ADMIN")).isTrue();
    }

    @Test
    void rejectsExpiredToken() {
        Instant issuedAt = Instant.parse("2026-01-01T00:00:00Z");
        String token = new JwtService(jwt, Clock.fixed(issuedAt, ZoneOffset.UTC)).issue("alice", "free", List.of());
        JwtService later = new JwtService(jwt, Clock.fixed(issuedAt.plus(Duration.ofMinutes(6)), ZoneOffset.UTC));

        assertThatThrownBy(() -> later.verify(token)).isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void rejectsTokenSignedWithDifferentKey() {
        var other = new GatewayProperties.Jwt("another-secret-another-secret-12345678", "api-gateway", Duration.ofMinutes(5));
        String forged = new JwtService(other, Clock.systemUTC()).issue("mallory", "pro", List.of("ADMIN"));

        assertThatThrownBy(() -> new JwtService(jwt, Clock.systemUTC()).verify(forged))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenFromDifferentIssuer() {
        var other = new GatewayProperties.Jwt(SECRET, "someone-else", Duration.ofMinutes(5));
        String token = new JwtService(other, Clock.systemUTC()).issue("alice", "free", List.of());

        assertThatThrownBy(() -> new JwtService(jwt, Clock.systemUTC()).verify(token))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void refusesShortSecret() {
        var weak = new GatewayProperties.Jwt("too-short", "api-gateway", Duration.ofMinutes(5));
        assertThatThrownBy(() -> new JwtService(weak, Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
    }
}
