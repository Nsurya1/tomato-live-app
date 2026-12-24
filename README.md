# Tomato Live — Food Order Dispatch & Live Rider Tracking Backend

Production-quality Spring Boot 3.5.x / Java 23 modular monolith backend built for high-throughput food delivery (~50,000 orders/day), HMAC-SHA256 verified payments, Redis GEO high-frequency rider tracking, RabbitMQ asynchronous dispatch, PostgreSQL concurrency-safe rider assignment, real-time SSE tracking, and tool-grounded AI customer support.

## Technology Stack

- **Backend**: Java 23, Spring Boot 3.5.3, Spring Web, Spring Security (JWT + BCrypt), Spring Data JPA, Spring Validation, Spring AMQP, Spring Data Redis, Spring Actuator, Springdoc OpenAPI (`/docs`)
- **Infrastructure**: PostgreSQL 16 (Flyway), Redis 7 (GEO + AOF persistence), RabbitMQ 3.13 (durable queues, delayed TTL retry & DLX)
- **Testing**: JUnit 5, Mockito, Spring Boot Test, Testcontainers (PostgreSQL, Redis, RabbitMQ)
- **Simulator**: Python (`simulator/load_simulator.py`)

## Architecture & Modules

```text
src/main/java/com/tomato/live/
├── auth/          JWT register, login, refresh rotation, /me, bootstrap admin
├── customer/      Customer profile management
├── restaurant/    Restaurant discovery & server-priced menu items
├── rider/         Rider profile & status
├── order/         Idempotent order creation, state machine, history, outbox
├── payment/       HMAC-SHA256 raw-body webhook verifier & replay protection
├── location/      Redis GEO + last-seen ZSET pings & 60s offline sweeper
├── dispatch/      RabbitMQ outbox publisher, async worker, atomic assignment
├── tracking/      SSE live tracking stream, Haversine ETA, heartbeats
├── support/       Tool-grounded AI support with deterministic fallback
├── analytics/     Operational overview, dispatch latency, delay categories
├── evaluation/    Conditional test hooks (EVAL_ENABLED=true)
├── security/      JWT filter, RBAC SecurityFilterChain, JSON error handlers
├── common/        Standard ApiErrorResponse, exceptions, geo validation
└── config/        AppProperties, OpenAPI, async & scheduler pools
```

See [ARCHITECTURE.md](ARCHITECTURE.md), [docs/architecture.md](docs/architecture.md), and [docs/api.md](docs/api.md) for detailed design, concurrency guarantees, and endpoint contracts.

## Quick Start (Docker Compose)

1. Copy environment variables:
   ```bash
   cp .env.example .env
   ```
2. Build and start the full stack (`postgres`, `redis`, `rabbitmq`, `app`):
   ```bash
   docker compose up --build -d
   ```
3. Verify health & documentation:
   - Health: `http://localhost:8080/actuator/health`
   - Swagger UI: `http://localhost:8080/docs`
   - RabbitMQ Management: `http://localhost:15672`

## Running Tests

```bash
mvn test
```

- **Unit tests** run immediately without external services (JWT, Order State Machine, HMAC-SHA256 verifier, ETA calculator, AI support deterministic tool grounding, Error JSON contract).
- **Integration & Concurrency tests** (`TomatoLiveIntegrationTest`) use Testcontainers (`postgres:16-alpine`, `redis:7-alpine`, `rabbitmq:3.13-alpine`) and automatically run whenever Docker is active. They verify end-to-end order lifecycle, webhook replay/forgery/amount rejection, RabbitMQ async dispatch, 10-thread parallel offer acceptance safety, expired offer rejection, and customer data isolation.

## Running the Load Simulator

Start the backend with `EVAL_ENABLED=true`, then run:

```bash
pip install -r simulator/requirements.txt
python simulator/load_simulator.py --base-url http://localhost:8080 --riders 100 --orders 200
```

## Live Deployment

- **API Base URL**: `https://tomato-live-app.onrender.com`
- **Health Check**: `https://tomato-live-app.onrender.com/actuator/health`
- **Swagger UI**: `https://tomato-live-app.onrender.com/docs`

## Test Logins & Actor Seeding

- **Bootstrap Admin** (configured via `ADMIN_BOOTSTRAP_EMAIL` / `ADMIN_BOOTSTRAP_PASSWORD` env vars; defaults in `.env.example`):
  - Email: `admin@tomatolive.local`
  - Password: `ChangeMeAdmin123!`
- **Eval Actor Seeding** (enabled when `EVAL_ENABLED=true`):
  - `POST /api/eval/actors` creates fresh riders, restaurants (with server-priced menu items), and customers near a coordinate and returns ready-to-use JWT tokens.
- **Self-Registration**: `POST /api/auth/register` (`CUSTOMER`, `RESTAURANT`, or `RIDER`).

## Feature Status

| Area | Status |
| :--- | :--- |
| M1 Auth, JWT, RBAC, validation, uniform error JSON, `/docs` | Complete |
| M2 Order state machine (`PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED` + cancel) & `Idempotency-Key` | Complete |
| M3 Rider locations (5s Redis GEO pings, `last_seen` ZSET, 60s offline detection) | Complete |
| M4 Async RabbitMQ dispatch, 30s timeout, reassignment, concurrency-safe locking | Complete |
| M5 Live tracking (SSE `GET /api/orders/{id}/track`, Haversine ETA, heartbeats) | Complete |
| M6 Payment webhook (raw-body HMAC-SHA256, replay window, event dedupe, amount check) | Complete |
| M7 AI support (`POST /api/support/ask` with 5 real backend tools + deterministic fallback + delay categories) | Complete |
| G1 Integration & concurrency race tests (`TomatoLiveIntegrationTest`) | Complete |
| G2 Load simulator (`simulator/load_simulator.py` — 100 riders, 200 orders) | Complete |
| Bonus: Multi-order route batching, surge-aware assignment, rate limiting | Not implemented |

## AI Usage Log

- **Tools used**: AI coding assistant for scaffolding boilerplate, reviewing concurrency/transaction boundaries, and generating test cases.
- **Key fixes made during review**:
  - Wrapped `OFFLINE -> ONLINE` DB transition in `RiderLocationService` inside `TransactionTemplate(PROPAGATION_REQUIRES_NEW)` to avoid `TransactionRequiredException` on 5s pings.
  - Replaced `@Transactional` self-invocation in `DispatchOutboxPublisher` with `TransactionTemplate(PROPAGATION_REQUIRES_NEW)`.
  - Fixed `RiderLocationService` Redis GEO distance conversion and `GeoLocation` type mismatch.
  - Tuned Dockerfile JVM flags (`-XX:+UseSerialGC`, capped heap/metaspace) to fit within Render Free Tier's 512 MB RAM limit and removed deprecated `-XX:+ZGenerational`.
- **Verification**: Ran `mvn test` (14 unit tests passing), verified syntax on `simulator/load_simulator.py`, and executed a 13-step end-to-end live smoke test against `https://tomato-live-app.onrender.com`.

## Notes & Environment Status

- Docker image targets exact **Java 23** (`eclipse-temurin:23-jdk` / `eclipse-temurin:23-jre`).
- Local Maven compilation targets bytecode `--release 23`.
- To run Testcontainers integration tests and `docker compose up`, ensure Docker Desktop is running on the host.
- Keep `EVAL_ENABLED=false` in production deployments.
