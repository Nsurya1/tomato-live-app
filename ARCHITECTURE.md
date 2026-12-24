# Tomato Live — Architecture

## 1. Overview

Tomato Live is a Spring Boot 3.5.x / Java 23 modular monolith engineered for **50,000 orders/day** in a single city. It separates synchronous API handling from asynchronous rider dispatch and high-frequency location ingestion so every critical guarantee—zero double assignments, strict rider capacity limits, idempotent orders/webhooks, and live ETA updates—holds under concurrency.

```text
Customer / Restaurant / Rider / Admin
                 │
                 ▼ (HTTPS / JWT / SSE :8080)
     ┌───────────────────────┐
     │   Tomato Live API     │
     │  (Spring Boot 3.5.3)  │
     └──┬────────┬────────┬──┘
        │        │        │
        ▼        ▼        ▼
  PostgreSQL   Redis   RabbitMQ
  (Truth /   (GEO +    (Async
   Locks /    LastSeen  Dispatch &
   Outbox)    Hash)     30s Expiry)
```

## 2. Module Boundaries (`com.tomato.live`)

| Module | Responsibility |
| :--- | :--- |
| `auth` / `security` | JWT access + refresh token rotation, BCrypt hashing, RBAC (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`) |
| `customer` / `restaurant` / `rider` | Actor profiles, server-priced menu items, rider capacity & status |
| `order` | Idempotent order creation (`Idempotency-Key`), state machine, status history, transactional outbox |
| `payment` | Raw-body `HMAC-SHA256` webhook verifier (`X-Signature`), replay window, event deduplication |
| `location` | 5s rider GPS ingestion into Redis GEO + last-seen ZSET + 60s offline sweeper |
| `dispatch` | Outbox publisher, RabbitMQ consumer workers, 30s offer lifecycle, atomic assignment |
| `tracking` | Server-Sent Events (`GET /api/orders/{id}/track`), Haversine ETA, 15s heartbeats |
| `support` | Tool-grounded AI support (`POST /api/support/ask`) with configurable LLM + deterministic fallback |
| `analytics` | Admin metrics: order status counts, dispatch latency, delay category breakdown |
| `evaluation` | Test actor seeding (`POST /api/eval/actors`), only enabled when `EVAL_ENABLED=true` |

## 3. Core Flows

### Order & Payment Flow
1. `POST /api/orders` validates items against `menu_items`, computes `total` server-side, stores `idempotency_records` keyed by `(customer_id, idempotency_key)`, and saves the order in `PLACED`.
2. `POST /api/payments/webhook` reads the **raw request body**, verifies `HMAC-SHA256(secret, "<t>.<raw_body>")` in constant time, checks timestamp freshness, rejects duplicate event IDs, verifies `amount == order.total`, and atomically transitions `PLACED -> ACCEPTED`.

### Async Dispatch Flow
1. When a restaurant transitions `ACCEPTED -> READY`, `OrderService` writes an `outbox_events` row (`ORDER_READY`) in the same DB transaction and returns immediately—dispatch **never** runs inside the HTTP request.
2. `DispatchOutboxPublisher` publishes the event to RabbitMQ (`tomato.dispatch.exchange` -> `tomato.dispatch.queue`) right after commit (backed by a 2s poller for broker reliability).
3. `DispatchWorker` queries Redis `GEOSEARCH` (`riders:geo`) for the nearest online riders, filters out offline/tried/full/busy riders, locks `order` + `rider` in PostgreSQL, creates a `PENDING` offer with a 30s deadline, and schedules a delayed expiry check message.

### Live Tracking Flow (SSE)
- Customers open `GET /api/orders/{id}/track` (`text/event-stream`). Ownership is enforced before subscribing.
- An initial snapshot is sent immediately, followed by updates on every status change and rider location ping, with recalculated Haversine ETA and 15s heartbeats.

## 4. Walkthrough Deep-Dives

### How Double Assignment Is Prevented
PostgreSQL—not Redis—is the final authority for assignment and capacity:
- **Canonical Lock Ordering**: `acceptOffer(...)` locks rows strictly in order `orders` → `riders` → `rider_offers` (`SELECT ... FOR UPDATE`) to prevent deadlocks.
- **Database Constraints**:
  - `uq_rider_assignments_active_order`: partial unique index on `rider_assignments(order_id) WHERE status = 'ACTIVE'`.
  - `uq_rider_offers_one_pending_per_order` and `uq_rider_offers_one_accepted_per_order`.
  - `chk_riders_capacity_bounds`: `CHECK (active_order_count >= 0 AND active_order_count <= capacity)`.
- Redis is used strictly as a fast spatial index to rank nearby candidates.

### What Happens When a Rider Accepts After the 30s Timeout
1. Before acquiring assignment locks, `acceptOffer(...)` executes `expireIfPastDeadline(offerId, now)` in a `REQUIRES_NEW` transaction.
2. If `expires_at <= now`, the row is atomically updated to `EXPIRED` (persisting even when the request fails) and the API returns `409 Conflict` (`OFFER_EXPIRED`).
3. Meanwhile, both the RabbitMQ TTL delay queue (`tomato.offer.expiry.delay.queue` -> `tomato.offer.expired.queue`) and a 2-second DB sweeper expire timed-out offers and re-enqueue the order for the next nearest eligible rider.

### How Location Writes Scale
- 5-second rider pings write **only** to Redis (`GEOADD riders:geo`, `ZADD riders:last_seen`, `HSET rider:state:{id}`), avoiding per-ping PostgreSQL write load (100 riders = ~20 pings/sec in memory).
- PostgreSQL is updated only on rare `OFFLINE ↔ ONLINE` state transitions and throttled 60-second historical breadcrumbs.
- A scheduled sweeper scans `riders:last_seen` for scores older than 60s, removes stale riders from `riders:geo`, and marks them `OFFLINE` in batch.

## 5. Data Model Summary

Normalized PostgreSQL schema managed via Flyway (`src/main/resources/db/migration/V1__init_schema.sql`):

| Table(s) | Purpose & Key Constraints |
| :--- | :--- |
| `users`, `refresh_tokens` | Accounts, roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), hashed rotating refresh tokens |
| `customers`, `restaurants`, `menu_items`, `riders` | Actor profiles; `riders` enforces `CHECK (active_order_count >= 0 AND active_order_count <= capacity)` |
| `orders`, `order_items`, `order_status_history` | Order lifecycle, server-calculated totals, immutable status audit trail |
| `idempotency_records` | `UNIQUE (customer_id, idempotency_key)` + canonical request hash for conflict detection |
| `payments`, `payment_webhook_events` | Payment status per order + `UNIQUE (event_id)` for webhook replay/duplicate protection |
| `rider_offers`, `rider_assignments`, `dispatch_attempts` | Partial unique indexes guaranteeing at most 1 `PENDING` offer, 1 `ACCEPTED` offer, and 1 `ACTIVE` assignment per order |
| `outbox_events` | Transactional outbox guaranteeing `ORDER_READY` events survive transient RabbitMQ outages |
| `rider_locations` | Throttled historical GPS breadcrumbs (60s sampling, never written on every 5s ping) |

## 6. Key Engineering Trade-Offs

| Decision | Chosen Approach | Trade-Off |
| :--- | :--- | :--- |
| Architecture | Modular monolith (`com.tomato.live.*`) | Simpler deploy, transactions, and debugging for 50k orders/day vs. microservices network overhead |
| Assignment correctness | PostgreSQL `FOR UPDATE` + partial unique indexes | Slight lock contention per order/rider in exchange for strict zero double-assignment guarantees |
| Location storage | Redis GEO + `last_seen` ZSET (60s offline) | Sub-millisecond writes & radius search; PostgreSQL only gets sampled history |
| Live tracking transport | Server-Sent Events (SSE) | Simpler HTTP/TLS/reconnect semantics than WebSockets for one-way server→customer updates; currently in-memory registry (add Redis Pub/Sub for multi-instance scale) |
| AI support | Configurable LLM + deterministic tool fallback | Always grounded and functional even without an external AI API key |

## 7. Deployment Topology

`docker-compose.yml` provisions:
- `postgres:16-alpine` (persistent volume, Flyway-managed schema)
- `redis:7-alpine` (AOF persistence, `noeviction`)
- `rabbitmq:3.13-management-alpine` (durable queues, DLX, management UI)
- `app` (`eclipse-temurin:23-jre-alpine`, non-root user, `/actuator/health` healthcheck)
