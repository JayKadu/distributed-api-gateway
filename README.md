# Distributed API Gateway

[![CI](https://github.com/JayKadu/distributed-api-gateway/actions/workflows/ci.yml/badge.svg)](https://github.com/JayKadu/distributed-api-gateway/actions/workflows/ci.yml)

**A "front door" for web services that checks who you are, sends you to the right place, and stops anyone from sending too many requests, even when the door is run by several servers at once.**

Built with **Java (Spring Boot)** on the backend, **React** on the frontend, and **Redis**, **Docker**, **Prometheus** and **Grafana** around them.

> In a hurry? Jump to [Run it in 3 steps](#run-it-in-3-steps).
> Want the deep technical version? See [docs/TECHNICAL.md](docs/TECHNICAL.md).

---

## What problem does this solve?

Imagine an office building with several departments: **Users**, **Orders** and **Products**. Visitors shouldn't wander in and knock on random doors. Instead, everyone goes through **reception** first.

The receptionist does three jobs:

1. **Checks your ID badge.** Are you allowed in? *(this is **authentication**)*
2. **Points you to the right department.** "Orders? Third floor." *(this is **routing**)*
3. **Stops people who keep coming back too often.** "You've been here 20 times in 10 seconds, please wait." *(this is **rate limiting**)*

An **API gateway** is that receptionist for software. Every request from an app goes through the gateway before it reaches the services behind it. Big companies (Netflix, Amazon, Stripe) all run something like this.

### Why "distributed"?

One receptionist can't handle a huge crowd, so this project runs **three gateways side by side** with a load balancer handing out visitors in turn.

That creates a tricky problem. If each receptionist keeps their own notes, a visitor could go to desk 1, then desk 2, then desk 3 and get three times their allowance. 😬

**The fix:** all three receptionists write in **one shared notebook**. That notebook is **Redis**, a very fast in-memory database. However many gateways you run, a user's limit is counted in one place, so it stays fair.

```mermaid
flowchart LR
    You([👤 You / an app]) --> LB[⚖️ Load balancer<br/>takes turns]
    LB --> G1[🚪 Gateway 1]
    LB --> G2[🚪 Gateway 2]
    LB --> G3[🚪 Gateway 3]
    G1 & G2 & G3 <--> R[(📒 Redis<br/>shared notebook)]
    G1 & G2 & G3 --> S1[👥 Users service]
    G1 & G2 & G3 --> S2[📦 Orders service]
    G1 & G2 & G3 --> S3[🏷️ Products service]
```

---

## What happens when you send a request?

Say Alice's app asks for her orders:

```
1. 📨 Request arrives           GET /api/orders/items   (with Alice's ID token)
2. ⚖️  Load balancer             "Gateway 2, you take this one"
3. 🪪 Gateway checks the token   Valid, not expired, belongs to alice → OK
4. 📒 Gateway asks Redis         "Has alice used up her allowance?" → 9 requests left → OK
5. ➡️  Gateway forwards it        sends it on to the Orders service
6. 📦 Orders service replies     the list of orders comes back to Alice
```

If anything fails along the way, the gateway answers right away and the request never reaches the service:

| Situation | Gateway replies | Meaning |
| --- | --- | --- |
| No token, or a fake one | **401 Unauthorized** | "I don't know who you are." |
| Regular user tries an admin page | **403 Forbidden** | "I know you, but you can't go in there." |
| Too many requests too fast | **429 Too Many Requests** | "Slow down, try again in 1 second." |

---

## Rate limiting, explained simply

The gateway can count requests in three ways. You can switch between them live from the dashboard and compare them.

### 🪣 1. Token bucket (the default)
Every user has a bucket that holds up to **10 tokens**. Each request uses one token, and the bucket refills by **2 tokens every second**.
→ Good for real apps: a short burst (opening an app loads many things at once) is fine, but nobody can keep hammering.

### 📜 2. Sliding window log
The gateway writes down the time of every request and asks: *"How many in the last 10 seconds?"* If it's under 20, you're in.
→ Perfectly exact, but it stores one entry per request, so it uses more memory.

### 🧮 3. Sliding window counter
Instead of storing every timestamp, it keeps just two numbers, *"requests in this period"* and *"requests in the last period"*, and blends them to estimate.
→ Tiny memory use and almost exact. A good trade-off at large scale.

**Try it:** the **Traffic lab** in the dashboard sends the same traffic under all three methods and draws them on one chart.

---

## Run it in 3 steps

**You need:** [Docker Desktop](https://www.docker.com/products/docker-desktop/) installed and running. Nothing else: Java, Node and everything else run inside containers.

```bash
# 1. Get the code and go into the folder
cd distributed-api-gateway

# 2. Start everything (the first run takes a few minutes to build)
docker compose up --build

# 3. Open the dashboard
open http://localhost:3000
```

To stop everything: press `Ctrl+C`, then run `docker compose down`.

### What you can open

| Address | What it is |
| --- | --- |
| **http://localhost:3000** | 🖥️ **The dashboard.** Start here! |
| http://localhost:3001 | 📊 Grafana, professional monitoring charts |
| http://localhost:9090 | 📈 Prometheus, the raw metrics database |
| http://localhost:8080 | 🚪 The gateway itself (for API calls) |

### Demo accounts

| Username | Password | What they can do |
| --- | --- | --- |
| `alice` | `alice123` | **Free** plan: 20 requests per 10 seconds |
| `bob` | `bob123` | **Pro** plan: 600 requests per 10 seconds |
| `admin` | `admin123` | Pro plan **and** can change the rate limit settings |

---

## A 5-minute tour

1. **Open http://localhost:3000** and sign in as **alice** (top right).
2. Go to **Traffic lab** and click **Send as alice**. Each little square is one request:
   🟩 green = allowed, 🟧 orange = blocked for going too fast.
   Under the squares you'll see that requests were handled by **3 different gateways**, yet the limit still held. That's the shared notebook (Redis) at work.
3. **Sign out, sign in as admin**, then click **Compare all 3 algorithms**. Watch how each method lets traffic through differently.
4. Open **Live metrics** to see requests per second, blocked requests and response times update every 5 seconds.
5. Open **Grafana** at http://localhost:3001 for the same data in a professional monitoring dashboard.

### Prefer the command line?

```bash
# Log in and save the token
TOKEN=$(curl -s -X POST localhost:8080/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"alice123"}' | jq -r .accessToken)

# Make a request. Look at the X-RateLimit-Remaining header count down
curl -i localhost:8080/api/orders/items -H "Authorization: Bearer $TOKEN"
```

Run the second command 12 times quickly and you'll get a `429 Too Many Requests`.

---

## How well does it perform?

We hit it with fake traffic using **k6**, a load-testing tool:

| Test | Result |
| --- | --- |
| 1,500 requests every second, for 1 minute | ✅ **0 errors**, 99% of requests answered in **under 10 ms** |
| One user sends 1,000 requests across all 3 gateways | ✅ Only **49 got through**; the rule allowed at most 50 |

*All of this ran on a single laptop, so a real server would do better.*

Run the tests yourself:

```bash
docker compose --profile loadtest run --rm k6                          # speed test
SCENARIO=ratelimit docker compose --profile loadtest run --rm k6       # fairness test
```

---

## Automatic checks (CI)

Every time code is pushed to GitHub, **GitHub Actions** automatically checks that nothing broke. The green badge at the top means the latest version passed.

| Check | What it proves |
| --- | --- |
| 🧪 **Backend tests** | All 21 Java tests pass, including the rate limiters running against a real Redis |
| 📏 **Coverage gate** | At least 80% of the code is exercised by tests (currently ~86%); the build fails if this drops |
| ⚛️ **Frontend build** | The React dashboard type-checks and builds |
| 🐳 **End-to-end smoke test** | Starts the whole system with Docker and checks login, routing, admin access, the shared rate limit across 3 gateways, and metrics |

Run the same smoke test yourself while the stack is up: `scripts/smoke-test.sh`

---

## What's in the folders?

```
📁 gateway/            The main app (Java). The "receptionist".
   ├─ auth/            Checks ID tokens (JWT) and handles login
   ├─ ratelimit/       The three counting methods + the "too many requests" logic
   ├─ metrics/         Records numbers for the charts
   └─ resources/scripts/   Small Lua programs that run inside Redis
📁 backend-service/    A pretend service (Java). Runs 3 times as Users, Orders, Products
📁 frontend/           The dashboard website (React)
📁 infra/              Settings for the load balancer, Prometheus and Grafana
📁 loadtest/           The k6 speed and fairness tests
📁 scripts/            Smoke test and coverage report helpers
📁 .github/workflows/  The CI pipeline (GitHub Actions)
📄 docker-compose.yml  Starts everything with one command
📁 docs/               Deep technical documentation
```

---

## Mini glossary

| Word | Plain-English meaning |
| --- | --- |
| **API** | A way for programs to talk to each other over the web. |
| **API gateway** | A single front door that all requests pass through. |
| **JWT (token)** | A digital ID badge. It's signed, so it can't be faked or edited. |
| **Rate limiting** | Capping how many requests someone can make in a period of time. |
| **Redis** | A super-fast database that keeps data in memory. Our shared notebook. |
| **Load balancer** | Spreads incoming requests across several servers. |
| **Docker / Compose** | Packages each piece into a "container" so the whole system starts with one command. |
| **Prometheus** | Collects numbers (metrics) from every server every few seconds. |
| **Grafana** | Turns those numbers into charts. |
| **p99 latency** | 99 out of 100 requests were faster than this. |

---

## Frequently asked questions

**What if one gateway crashes?**
Nothing breaks. The gateways don't store anything themselves (it's all in Redis), so the load balancer just sends traffic to the other two.

**What if Redis crashes?**
By default the gateway lets traffic through without limits rather than blocking everyone (called *fail-open*), and records that it did so. You can flip one setting to block instead (*fail-closed*) if protecting the services matters more.

**Why do the counting rules run inside Redis instead of in Java?**
If two gateways read *"1 request left"* at the same moment, both might let a request through. Running the check-and-update as one small script inside Redis makes it happen all at once (*atomically*), so that can't happen.

**Can I add more gateways?**
Yes: `docker compose up -d --scale gateway=5 && docker compose restart lb`.

**Is this safe to put on the internet as-is?**
Not quite. It's a learning and demo project. Before deploying, change the secret key (`JWT_SECRET`), turn off demo logins (`DEMO_MODE=false`), and replace the hard-coded demo accounts with a real login system.

---

## Built with

☕ Java 17 · 🍃 Spring Boot 3 / Spring Cloud Gateway · ⚛️ React 18 + TypeScript · 🟥 Redis 7 · 🐳 Docker Compose · 📈 Prometheus · 📊 Grafana · 🧪 JUnit + Testcontainers + JaCoCo · 🤖 GitHub Actions · 🚀 k6

**Want the details?** [docs/TECHNICAL.md](docs/TECHNICAL.md) covers the design decisions, every API endpoint, the metrics, and the full benchmark numbers.
