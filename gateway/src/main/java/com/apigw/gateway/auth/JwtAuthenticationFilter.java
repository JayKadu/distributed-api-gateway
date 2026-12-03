package com.apigw.gateway.auth;

import com.apigw.gateway.web.ErrorResponses;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Verifies the Bearer token on protected paths, enforces the ADMIN role on /admin/**,
 * and forwards the caller identity to backend services as trusted headers.
 *
 * <p>This is a {@link WebFilter} (not a gateway GlobalFilter) so it also protects the
 * gateway's own /admin endpoints, which are served by a controller rather than a route.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class JwtAuthenticationFilter implements WebFilter {

    public static final String HEADER_USER_ID = "X-User-Id";
    public static final String HEADER_USER_TIER = "X-User-Tier";
    public static final String HEADER_USER_ROLES = "X-User-Roles";
    private static final String BEARER = "Bearer ";

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        boolean adminPath = path.startsWith("/admin/") || path.equals("/admin");
        if (!adminPath && !path.startsWith("/api/")) {
            return chain.filter(exchange);
        }

        String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER)) {
            return ErrorResponses.write(exchange, HttpStatus.UNAUTHORIZED, "unauthorized", "Missing Bearer token");
        }

        AuthenticatedUser user;
        try {
            user = jwtService.verify(header.substring(BEARER.length()).trim());
        } catch (ExpiredJwtException e) {
            return ErrorResponses.write(exchange, HttpStatus.UNAUTHORIZED, "token_expired", "Token has expired");
        } catch (JwtException | IllegalArgumentException e) {
            return ErrorResponses.write(exchange, HttpStatus.UNAUTHORIZED, "invalid_token", "Token is invalid");
        }

        if (adminPath && !user.hasRole("ADMIN")) {
            return ErrorResponses.write(exchange, HttpStatus.FORBIDDEN, "forbidden", "ADMIN role required");
        }

        // Strip any client-supplied identity headers, then set our own from the verified token.
        ServerHttpRequest mutated = exchange.getRequest().mutate()
                .headers(h -> {
                    h.remove(HttpHeaders.AUTHORIZATION);
                    h.set(HEADER_USER_ID, user.subject());
                    h.set(HEADER_USER_TIER, user.tier());
                    h.set(HEADER_USER_ROLES, String.join(",", user.roles()));
                })
                .build();

        ServerWebExchange next = exchange.mutate().request(mutated).build();
        next.getAttributes().put(AuthenticatedUser.ATTRIBUTE, user);
        return chain.filter(next);
    }
}
