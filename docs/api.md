# Tomato Live API Reference

Interactive OpenAPI / Swagger UI is served at **`/docs`** (JSON schema at `/v3/api-docs`).

## Authentication & Authorization
- `POST /api/auth/register` — Register `CUSTOMER`, `RESTAURANT`, or `RIDER`
- `POST /api/auth/login` — Obtain `accessToken` + `refreshToken`
- `POST /api/auth/refresh` — Rotate refresh token
- `GET /api/auth/me` — Current authenticated user and `actorId`

All protected endpoints expect `Authorization: Bearer <accessToken>`.

## Error Format
```json
{
  "timestamp": "2026-12-21T10:30:00Z",
  "status": 400,
  "error": "VALIDATION_ERROR",
  "message": "Invalid request",
  "path": "/api/orders",
  "details": []
}
```

## Orders
- `POST /api/orders` (CUSTOMER) — Accepts `Idempotency-Key` header; server calculates `total` from `menu_items`
- `POST /api/orders/{id}/status` — Enforces `PLACED -> ACCEPTED (webhook only) -> READY -> PICKED_UP -> DELIVERED` & cancellation rules
- `GET /api/orders/{id}` — Returns `id`, `status`, `total`, items, and status history
- `GET /api/customers/me/orders` (CUSTOMER)
- `GET /api/restaurants/{id}/orders` (RESTAURANT / ADMIN)

## Payment Webhook
- `POST /api/payments/webhook`
- Required header: `X-Signature: t=<unix_seconds>,v1=<hex_hmac_sha256>`
- Formula: `HMAC-SHA256(PAYMENT_WEBHOOK_SECRET, "<t>.<raw_body>")`
- Validates constant-time signature, replay timestamp window, unique event ID, and exact order total.

## Rider Location & Dispatch
- `POST /api/riders/{id}/location` — Redis GEO + last-seen ZSET + 60s offline detection
- `GET /api/riders/{id}/offers` — Returns `{"offers":[{"offer_id":"...","order_id":"..."}]}`
- `POST /api/riders/{id}/offers/{offerId}/accept` — Atomic lock-ordered assignment & capacity reservation
- `POST /api/riders/{id}/offers/{offerId}/reject` — Immediate reassignment via RabbitMQ

## Live Tracking (SSE)
- `GET /api/orders/{id}/track` (`text/event-stream`) — Supports `Authorization` header or `?token=<jwt>` for browser `EventSource`. Emits `tracking` and `heartbeat` events.

## AI Customer Support
- `POST /api/support/ask` — Calls real backend tools (`getOrderDetails`, `getOrderStatus`, `getRiderLocation`, `calculateOrderETA`, `getOrderDelayReason`) with configurable LLM provider and deterministic fallback.

## Operations & Admin
- `GET /api/analytics/overview` (ADMIN)
- `GET /api/analytics/delays` (ADMIN)
- `GET /api/admin/riders` (ADMIN)
- `GET /api/admin/orders/summary` (ADMIN)
- `GET /api/admin/dispatch-attempts` (ADMIN)

## Evaluation Hooks (`EVAL_ENABLED=true`)
- `POST /api/eval/actors` — Seeds riders (in PostgreSQL + Redis GEO), restaurants (with priced menu items), and customers, returning JWT tokens.
