package com.apigw.gateway;

import com.apigw.gateway.auth.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.List;
import java.util.Map;

/**
 * Exercises the auth layer end to end through the real filter chain. Redis is not needed:
 * these requests are rejected (or handled by /auth) before the rate limiter runs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.data.redis.port=1", "gateway.rate-limit.config-refresh=1h"})
class GatewaySecurityIntegrationTest {

    @Autowired
    WebTestClient client;

    @Autowired
    JwtService jwtService;

    @Test
    void loginIssuesToken() {
        client.post().uri("/auth/login")
                .bodyValue(Map.of("username", "alice", "password", "alice123"))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Gateway-Instance")
                .expectBody()
                .jsonPath("$.accessToken").isNotEmpty()
                .jsonPath("$.tier").isEqualTo("free");
    }

    @Test
    void loginRejectsBadPassword() {
        client.post().uri("/auth/login")
                .bodyValue(Map.of("username", "alice", "password", "nope"))
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void apiRequiresToken() {
        client.get().uri("/api/users/items")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.error").isEqualTo("unauthorized");
    }

    @Test
    void apiRejectsGarbageToken() {
        client.get().uri("/api/users/items")
                .header("Authorization", "Bearer not-a-jwt")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.error").isEqualTo("invalid_token");
    }

    @Test
    void adminRequiresAdminRole() {
        String userToken = jwtService.issue("alice", "free", List.of("USER"));
        client.get().uri("/admin/config")
                .header("Authorization", "Bearer " + userToken)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void adminCanReadConfig() {
        String adminToken = jwtService.issue("admin", "pro", List.of("USER", "ADMIN"));
        client.get().uri("/admin/config")
                .header("Authorization", "Bearer " + adminToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.active.algorithm").isEqualTo("TOKEN_BUCKET")
                .jsonPath("$.active.tiers.free.limit").isEqualTo(20);
    }
}
