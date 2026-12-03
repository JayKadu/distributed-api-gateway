package com.apigw.backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

@RestController
@RequestMapping("/api/${service.name}")
public class ItemController {

    private final String service;
    private final int baseLatencyMs;
    private final int jitterMs;

    public ItemController(@Value("${service.name}") String service,
                          @Value("${service.latency-ms}") int baseLatencyMs,
                          @Value("${service.jitter-ms}") int jitterMs) {
        this.service = service;
        this.baseLatencyMs = baseLatencyMs;
        this.jitterMs = jitterMs;
    }

    @GetMapping
    public Mono<Map<String, Object>> info(@RequestHeader(value = "X-User-Id", required = false) String user) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", service);
        body.put("caller", user);
        body.put("endpoints", List.of("/api/" + service + "/items", "/api/" + service + "/items/{id}",
                "/api/" + service + "/slow?ms=500"));
        return delayed(body);
    }

    @GetMapping("/items")
    public Mono<Map<String, Object>> list(@RequestHeader(value = "X-User-Id", required = false) String user,
                                         @RequestParam(defaultValue = "10") int size) {
        int n = Math.max(1, Math.min(size, 100));
        List<Map<String, Object>> items = IntStream.rangeClosed(1, n).mapToObj(this::item).toList();
        return delayed(Map.of("service", service, "caller", String.valueOf(user), "count", n, "items", items));
    }

    @GetMapping("/items/{id}")
    public Mono<ResponseEntity<Map<String, Object>>> get(@PathVariable int id) {
        if (id < 1 || id > 1000) {
            return Mono.just(ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "not_found", "message", service + " item " + id + " not found")));
        }
        return delayed(ResponseEntity.ok(item(id)));
    }

    /** Simulates a slow dependency, useful for watching latency percentiles move. */
    @GetMapping("/slow")
    public Mono<Map<String, Object>> slow(@RequestParam(defaultValue = "500") int ms) {
        int capped = Math.max(0, Math.min(ms, 4000));
        return Mono.just(Map.<String, Object>of("service", service, "sleptMs", capped))
                .delayElement(Duration.ofMillis(capped));
    }

    private Map<String, Object> item(int id) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        switch (service) {
            case "users" -> {
                item.put("name", "user-" + id);
                item.put("email", "user" + id + "@example.com");
            }
            case "orders" -> {
                item.put("orderNumber", String.format("ORD-%06d", id));
                item.put("total", Math.round(id * 13.37 * 100) / 100.0);
                item.put("status", id % 3 == 0 ? "SHIPPED" : "PENDING");
            }
            case "products" -> {
                item.put("sku", String.format("SKU-%05d", id));
                item.put("price", Math.round((5 + id % 50 * 1.99) * 100) / 100.0);
            }
            default -> item.put("value", service + "-" + id);
        }
        return item;
    }

    /** Non-blocking simulated work: base latency plus random jitter. */
    private <T> Mono<T> delayed(T value) {
        int delay = baseLatencyMs + (jitterMs > 0 ? ThreadLocalRandom.current().nextInt(jitterMs + 1) : 0);
        Mono<T> mono = Mono.just(value);
        return delay > 0 ? mono.delayElement(Duration.ofMillis(delay)) : mono;
    }
}
