package com.apigw.gateway.metrics;

import com.apigw.gateway.config.InstanceInfo;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Outermost filter: times every request (including ones rejected by auth or the rate
 * limiter) and stamps the response with the instance that served it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestMetricsFilter implements WebFilter {

    public static final String HEADER_INSTANCE = "X-Gateway-Instance";

    private final GatewayMetrics metrics;
    private final InstanceInfo instance;

    public RequestMetricsFilter(GatewayMetrics metrics, InstanceInfo instance) {
        this.metrics = metrics;
        this.instance = instance;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (path.startsWith("/actuator")) {
            return chain.filter(exchange);
        }
        exchange.getResponse().getHeaders().set(HEADER_INSTANCE, instance.id());
        long start = System.nanoTime();
        return chain.filter(exchange).doFinally(signal -> {
            HttpStatusCode status = exchange.getResponse().getStatusCode();
            metrics.recordRequest(routeTag(exchange, path), status == null ? 200 : status.value(),
                    System.nanoTime() - start);
        });
    }

    /** Bounded-cardinality route label: matched route id, else a coarse bucket. */
    private static String routeTag(ServerWebExchange exchange, String path) {
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        if (route != null) return route.getId();
        if (path.startsWith("/api/users")) return "users";
        if (path.startsWith("/api/orders")) return "orders";
        if (path.startsWith("/api/products")) return "products";
        if (path.startsWith("/auth")) return "auth";
        if (path.startsWith("/admin")) return "admin";
        return "unmatched";
    }
}
