# Tomato Live Architecture

## System Overview

Tomato Live is a modular monolith backend designed for high-throughput food delivery order lifecycle management, asynchronous rider dispatch, atomic assignment, and real-time customer tracking (~50,000 orders/day in a single metro).

## High-Level Data Flow

```text
Customer ──▶ Order API ──▶ PostgreSQL (orders, order_items, idempotency_records)
Payment  ──▶ Webhook   ──▶ HMAC-SHA256 Verify ──▶ PostgreSQL (PLACED -> ACCEPTED)
Restaurant ─▶ Order API ─▶ PostgreSQL (ACCEPTED -> READY + outbox_events)
                              │
                              ▼ (afterCommit + outbox poller)
                          RabbitMQ (tomato.dispatch.queue)
                              │
                              ▼
                        Dispatch Worker ──▶ Redis GEO (GEOSEARCH nearest online riders)
                              │
                              ▼
                        PostgreSQL (rider_offers: PENDING, 30s TTL)
                              │
Rider ──▶ Accept Offer ──▶ PostgreSQL (SELECT FOR UPDATE + unique active assignment + capacity check)
                              │
Rider ──▶ 5s Location Ping ──▶ Redis GEO + State Hash ──▶ SSE Tracking Gateway ──▶ Customer
```

## Core Design Principles

1. **PostgreSQL as Source of Truth**: Redis GEO accelerates nearest-rider candidate lookup, while PostgreSQL pessimistic locks (`SELECT ... FOR UPDATE`), atomic conditional updates, `CHECK (active_order_count <= capacity)`, and partial unique indexes guarantee zero double-assignments and zero capacity violations.
2. **Zero Per-Ping Database Writes**: 5-second rider pings update Redis GEO (`riders:geo`), Redis ZSET (`riders:last_seen`), and Redis Hash (`rider:state:{id}`), triggering SSE updates directly without hammering PostgreSQL.
3. **Outbox + RabbitMQ Dispatch**: `READY` transitions never run dispatch synchronously inside HTTP threads. Events are recorded in `outbox_events` and published to durable RabbitMQ queues after commit.
4. **Grounded AI Support**: AI customer support can only read order status, rider location, ETA, and delay classification via real backend service tools scoped to the authenticated customer's ownership.
