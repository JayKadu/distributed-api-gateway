package com.apigw.gateway.auth;

import com.apigw.gateway.config.GatewayProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * Issues and verifies HS256-signed JWTs. Every gateway instance shares the same secret,
 * so a token issued by one replica is accepted by all of them (stateless auth).
 */
@Service
public class JwtService {

    private final SecretKey key;
    private final String issuer;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    public JwtService(GatewayProperties properties) {
        this(properties.jwt(), Clock.systemUTC());
    }

    JwtService(GatewayProperties.Jwt jwt, Clock clock) {
        byte[] secret = jwt.secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("gateway.jwt.secret must be at least 32 bytes for HS256");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.issuer = jwt.issuer();
        this.ttl = jwt.ttl();
        this.clock = clock;
    }

    public String issue(String subject, String tier, List<String> roles) {
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(subject)
                .issuer(issuer)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .claim("tier", tier)
                .claim("roles", roles)
                .signWith(key)
                .compact();
    }

    /**
     * @throws JwtException if the token is malformed, has a bad signature, wrong issuer or is expired
     */
    public AuthenticatedUser verify(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(issuer)
                .clock(() -> Date.from(clock.instant()))
                .build()
                .parseSignedClaims(token)
                .getPayload();

        Object rawRoles = claims.get("roles");
        List<String> roles = rawRoles instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of();
        String tier = claims.get("tier", String.class);
        return new AuthenticatedUser(claims.getSubject(), tier == null ? "free" : tier, roles);
    }

    public Duration ttl() {
        return ttl;
    }
}
