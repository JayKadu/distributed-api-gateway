# Distributed API Gateway

[![CI](https://github.com/JayKadu/distributed-api-gateway/actions/workflows/ci.yml/badge.svg)](https://github.com/JayKadu/distributed-api-gateway/actions/workflows/ci.yml)

An API gateway in **Java 17 / Spring Boot 3 (Spring Cloud Gateway, reactive)** that sits in front of backend services and handles **JWT authentication**, **request routing** and **distributed rate limiting** with three swappable algorithms. Limiter state lives in **Redis**, so a limit holds across any number of gateway replicas. A **React** console shows live metrics and lets you compare the algorithms side by side. Prometheus and Grafana handle observability, and a k6 suite handles load testing.

```
docker compose up --build
```

| URL | What |
| --- | --- |
| http://localhost:3000 | React console (live metrics, traffic lab, admin settings) |
| http://localhost:8080 | Gateway, through the nginx load balancer |
| http://localhost:3001 | Grafana dashboard (anonymous view; `admin`/`admin`) |
| http://localhost:9090 | Prometheus |

## Architecture

```mermaid
flowchart LR
    B[Browser<br/>React console] --> FE[nginx<br/>static + proxy]
    K6[k6 load test] --> LB
    FE --> LB[nginx<br/>round-robin LB]
    LB --> G1[gateway #1]
    LB --> G2[gateway #2]
    LB --> G3[gateway #3]
    G1 & G2 & G3 <-->|Lua scripts:<br/>atomic check+consume| R[(Redis<br/>limiter state + config)]
    G1 & G2 & G3 --> U[users-service]
    G1 & G2 & G3 --> O[orders-service]
    G1 & G2 & G3 --> P[products-service]
    PR[Prometheus] -.scrapes.-> G1 & G2 & G3
    GR[Grafana] -.-> PR
    FE -.PromQL.-> PR
```

The request path through a gateway replica:

```
RequestMetricsFilter   times every request, stamps X-Gateway-Instance
  → JwtAuthenticationFilter   verifies Bearer token, enforces ADMIN on /admin/**,
                              strips client identity headers, forwards X-User-Id/Tier/Roles
    → route match (Path=/api/users/** …)
      → RateLimitFilter       one Redis round trip (EVALSHA) → allow, or 429 + Retry-After
        → proxied to backend
```

## Rate limiting algorithms

Every algorithm is a single Lua script ([gateway/src/main/resources/scripts](../gateway/src/main/resources/scripts)), so the read-modify-write is **atomic in Redis** with no locks and costs one network round trip. The active algorithm and per-tier policies can be changed at runtime from the console or `PUT /admin/config`. The change propagates to every replica within ~2 s.

| Algorithm | State per user | Accuracy | Behaviour |
| --- | --- | --- | --- |
| **Token bucket** | 2 numbers (hash) | Exact for its model | Allows a burst up to `burst`, then a steady `limit/window` per second. Good for user-facing APIs. |
| **Sliding window log** | 1 sorted-set entry per accepted request | Exact | Never more than `limit` in any rolling window. Memory grows with the limit. |
| **Sliding window counter** | 2 counters (hash) | Approximate | Weights the previous fixed window by its overlap. O(1) memory, small error at window edges. |

Default tiers (from the JWT `tier` claim): `free` = 20 req / 10 s (bucket: burst 10, refill 2/s), `pro` = 600 req / 10 s (burst 100), and `bench`, which is effectively unlimited and used to measure gateway overhead.

## Design decisions

- **Lua scripts instead of MULTI/WATCH or client-side locks.** Check-and-consume has to be atomic across replicas. A script does it server-side in one round trip with no retry loops under contention.
- **Clock from Redis `TIME`, not the gateway.** Replicas with skewed clocks still agree on refill and window boundaries.
- **Fail-open by default** (`gateway.rate-limit.fail-open`). If Redis is slow or down (100 ms timeout), traffic is allowed and counted as `outcome="fail_open"` instead of turning a limiter outage into a full API outage. Set it to `false` to fail closed with 503 when protecting the backends matters more than availability.
- **Config is stored in Redis and cached locally.** The hot path never pays an extra round trip to read config. Each replica polls every 2 s, so the trade-off is up to ~2 s of propagation delay.
- **The policy values are part of the limiter key.** Changing a tier's numbers starts clean counters instead of reinterpreting state written under different parameters.
- **Limiter keys always carry a TTL**, and Redis runs `volatile-lru` without persistence. Limiter state is disposable; the config key (no TTL) can never be evicted.
- **Auth is a WebFilter, not a gateway GlobalFilter**, so it also protects the gateway's own `/admin` endpoints. It strips client-supplied `X-User-*` headers, so backends can trust them.
- **Single-key scripts.** The sliding window counter stores both windows in one hash, so every script touches exactly one key and stays Redis Cluster-compatible.

**What happens if a gateway node crashes?** Nothing is lost: replicas are stateless. nginx stops routing to it (`max_fails`) and retries idempotent requests on another replica. **If Redis crashes?** Requests fail open (or closed, if configured), and limits restart from zero once it's back.

## Benchmarks

Measured with k6 at a constant arrival rate (open model) through the nginx LB → 3 gateway replicas → backends with 2–5 ms simulated latency. Each request picks one of 200 users at random. **Everything ran on one laptop** (10 cores shared by k6, 3 gateways, 3 backends, Redis and nginx), so these are lower bounds. Rerun on your own hardware before quoting them.

| Target rate | Achieved | Errors | p50 | p95 | p99 |
| --- | --- | --- | --- | --- | --- |
| 1,000 req/s × 60 s | 997 req/s | 0% | 4.98 ms | 7.12 ms | 13.3 ms |
| 1,500 req/s × 60 s | 1,498 req/s | 0% | 4.94 ms | 7.00 ms | 9.95 ms |
| 2,000 req/s × 30 s | ~1,700 req/s | 0% | — | — | saturated (CPU-bound host) |

**Distributed correctness** (`SCENARIO=ratelimit`): one free-tier user sent 1,001 requests at 50 req/s for 20 s, spread round-robin across 3 replicas. **49 were allowed**, against a theoretical maximum of 50 (burst 10 + 2/s × 20 s). The limit held across replicas.

At saturation, the 100 ms limiter timeout started tripping and requests failed open as designed, with no errors returned to clients.

```bash
docker compose --profile loadtest run --rm k6                                   # throughput, 2000 req/s, 60 s
RATE=1500 DURATION=60s docker compose --profile loadtest run --rm k6            # custom rate
SCENARIO=ratelimit docker compose --profile loadtest run --rm k6                # cluster-wide limit check
```

JSON summaries are written to `loadtest/results/`.

## Using the API

Demo accounts: `alice`/`alice123` (free), `bob`/`bob123` (pro), `admin`/`admin123` (pro + ADMIN). With `DEMO_MODE=true` (the default; **disable it outside local use**), any username can log in with password `demo` and pick a tier. The load test relies on this.

```bash
TOKEN=$(curl -s -XPOST localhost:8080/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"alice123"}' | jq -r .accessToken)

curl -i localhost:8080/api/orders/items -H "Authorization: Bearer $TOKEN"
# X-Gateway-Instance: 318b449e…   X-RateLimit-Algorithm: TOKEN_BUCKET
# X-RateLimit-Limit: 10           X-RateLimit-Remaining: 9
# …after the burst: HTTP 429, Retry-After: 1
```

| Endpoint | Auth | Purpose |
| --- | --- | --- |
| `POST /auth/login` | none | Issue a JWT (HS256, 1 h) |
| `GET /api/{users,orders,products}/items[/{id}]` | Bearer | Routed to the backend service |
| `GET /api/{service}/slow?ms=500` | Bearer | Simulated slow dependency |
| `GET /admin/config` | ADMIN | Active config, defaults and the serving instance |
| `PUT /admin/config` | ADMIN | Change the algorithm and tier policies for the whole cluster |
| `POST /admin/config/reset` | ADMIN | Restore the defaults |
| `GET /actuator/prometheus` | none | Metrics (expose only on an internal network in production) |

Metrics exported: `gateway_requests_seconds` (histogram by `route`, `status`, `result`), `gateway_ratelimit_decisions_total` (by `algorithm`, `tier`, `outcome`), and `gateway_ratelimit_redis_seconds` (limiter round-trip histogram).

## Scaling

```bash
docker compose up -d --scale gateway=5 && docker compose restart lb
```

Prometheus discovers replicas through Docker DNS automatically. nginx resolves upstreams at startup, which is why `lb` needs the restart.

## Local development

```bash
docker compose up -d redis users-service orders-service products-service prometheus
# backends inside compose listen on 8080 but aren't published; for a fully local run:
SERVICE_NAME=users PORT=8081 mvn -pl backend-service spring-boot:run      # repeat for orders:8082, products:8083
mvn -pl gateway spring-boot:run                                           # gateway on :8080
cd frontend && npm install && npm run dev                                 # console on :5173 (proxies to :8080/:9090)
```

## Tests

```bash
mvn test
```

21 tests: JWT issuing and verification (expiry, forged signature, wrong issuer), auth and authorization through the real filter chain, `RateLimitFilter` decisions (allow, 429 with Retry-After, fail-open, fail-closed), and the three Lua limiters against a real Redis via Testcontainers. The Redis tests include a **two-connection concurrency test proving 200 parallel requests from two "replicas" admit exactly the limit**. The Testcontainers tests are skipped automatically when Docker isn't running.

## Continuous integration

[.github/workflows/ci.yml](../.github/workflows/ci.yml) runs on every push to `main`, on every pull request, and on demand:

| Job | Does | Fails when |
| --- | --- | --- |
| `backend` | `mvn -B verify`: unit, integration and Testcontainers tests, plus the JaCoCo report and coverage gate. Publishes a coverage table to the job summary and uploads the surefire and JaCoCo reports as artifacts. | Any test fails, or coverage drops below **80% lines / 55% branches** (currently 86.5% / 60.2%; floors are in `gateway/pom.xml`) |
| `frontend` | `npm ci && npm run build` (tsc type-check + Vite build) | Type errors or a broken build |
| `e2e` | After both pass: `docker compose up --build --wait`, then [scripts/smoke-test.sh](../scripts/smoke-test.sh), with container logs printed on failure | Any of the 12 end-to-end checks fail (auth, routing to all 3 services, RBAC, the shared limit across ≥2 replicas, Prometheus scraping 3 gateways) |

Newer pushes to the same branch cancel older runs (`concurrency`), and the workflow token is read-only.

## Project layout

```
gateway/            Spring Cloud Gateway app: auth/, ratelimit/ (+ Lua in resources/scripts), metrics/, admin/
backend-service/    one reactive dummy service, run 3× as users/orders/products via SERVICE_NAME
frontend/           React + Vite + TypeScript console (Recharts), served by nginx
infra/              nginx LB config, Prometheus scrape config, Grafana provisioning + dashboard
loadtest/           k6 script (throughput + ratelimit scenarios)
scripts/            end-to-end smoke test, coverage summary
.github/workflows/  CI pipeline
docker-compose.yml  the whole system with one command
```

## Possible extensions

- Push config changes over Redis pub/sub for instant propagation instead of polling
- Per-route policies, and API-key auth alongside JWT
- Circuit breaker (Resilience4j) and retries per route
- Redis Sentinel/Cluster for limiter high availability
- Deploy (Fly.io / Render / AWS) and link it here
