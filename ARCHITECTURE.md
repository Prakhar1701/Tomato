# Tomato Live architecture

Tomato is a Java 25 / Spring Boot modular monolith with PostgreSQL and a Redis-compatible location store.
One application process handles HTTP, scheduled dispatch and customer SSE subscriptions. The current deployment
uses Render Free in Singapore, Aiven Free PostgreSQL and Aiven Free Valkey in Bengaluru. The API URL and actual
verification status are recorded in the README; deployment success is distinct from workload verification.

## Components

```mermaid
flowchart LR
    C[Customer / evaluator] --> S[JWT authentication and validation]
    R[Restaurant] --> S
    D[Rider] --> S
    S --> O[Order API]
    S --> L[Location API]
    S --> A[Offer API]
    S --> T[Tracking SSE gateway]
    S --> U[Support API]
    P[Mock payment provider] --> H[Raw-body signature verification]
    H --> DB[(PostgreSQL)]
    O --> DB
    O --> Q[dispatch_jobs durable queue]
    Q --> W[Scheduled dispatch worker]
    W --> G[(Redis GEO and presence)]
    W --> DB
    L --> G
    L --> DB
    A --> DB
    A --> G
    T --> DB
    T --> G
    U --> AI[Groq tool selection]
    AI --> F[Authorized read-only tool execution]
    F --> DB
    F --> G
    F --> U
```

The order service only enqueues a READY job inside its database transaction. Matching and Redis searches happen
later in the worker, outside the HTTP request. The queue table itself is stored in PostgreSQL.

## Modules

| Module                                   | Responsibility                                                                          |
|------------------------------------------|-----------------------------------------------------------------------------------------|
| `security`, `actor`, `eval`, `bootstrap` | JWTs, roles, identities, evaluator tokens and operator admin provisioning.              |
| `orders`                                 | Ownership, idempotency, transitions, cancellation and payment/assignment prerequisites. |
| `payments`                               | HMAC verification, timestamp checks, event validation and replay-safe processing.       |
| `riders.location`                        | Latest locations, presence, GEO radius searches and offline cleanup.                    |
| `dispatch`                               | Queue claims, candidate selection, capacity reservation, offers and acceptance.         |
| `tracking`                               | Customer-scoped SSE snapshots, keepalives, status/location changes and ETA.             |
| `support`                                | Validated model tool selection, authorized facts and operational delay classification.  |
| `common`                                 | Consistent errors and OpenAPI documentation.                                            |

## Data model

```mermaid
erDiagram
    ACTORS ||--o| RIDER_PROFILES: rider_identity
    ACTORS ||--o| RESTAURANT_PROFILES: restaurant_identity
    ACTORS ||--o{ ORDERS: customer_id
    RESTAURANT_PROFILES ||--o{ ORDERS: restaurant_id
    RIDER_PROFILES o|--o{ ORDERS: assigned_rider_id
    ORDERS ||--o{ PAYMENT_EVENTS: payment_receipts
    ORDERS ||--o| DISPATCH_JOBS: durable_dispatch
    ORDERS ||--o{ RIDER_OFFERS: offer_history
    RIDER_PROFILES ||--o{ RIDER_OFFERS: recipient
```

| Table                 | Key information and constraints                                                                                                                                          |
|-----------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `actors`              | UUID primary key, role, creation time; role restricted to customer, restaurant, rider or admin.                                                                          |
| `rider_profiles`      | Actor primary/foreign key, positive capacity and initial coordinates.                                                                                                    |
| `restaurant_profiles` | Actor primary/foreign key and pickup coordinates.                                                                                                                        |
| `orders`              | Customer, restaurant, status, total, delivery coordinates, payment time, optional rider, status time, idempotency key and request fingerprint. Unique customer/key pair. |
| `payment_events`      | Unique provider event ID, order, type, amount and receipt time.                                                                                                          |
| `dispatch_jobs`       | One job per order, next attempt time, lease token and completion time.                                                                                                   |
| `rider_offers`        | Recipient, order, state, creation/expiry times. Partial unique index permits one pending/accepted winner per order.                                                      |

Redis holds a GEO sorted set, last-seen sorted set and position hash under a shared hash-tagged prefix. Atomic Lua
updates keep the three structures consistent. Redis server time governs freshness; riders silent for 60 seconds
are excluded by reads/searches before physical cleanup runs. Pings overwrite current observations rather than
append a SQL history row. The ingestion service still checks the rider identity/profile in PostgreSQL.

## Correctness flows

### Order creation and transitions

The JWT supplies the customer identity. The same customer/key and equivalent request replay the original creation
response; a different payload conflicts. PostgreSQL uniqueness and a separate READ COMMITTED read resolve concurrent
creation. Legal status changes are `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`, with role-specific cancellation
before pickup. Acceptance requires recorded successful payment. Status updates lock the scoped order row.

### Dispatch and capacity

1. READY and queue insertion commit together.
2. Workers claim due jobs with `FOR UPDATE SKIP LOCKED` and a random token/10-second lease.
3. The worker fetches fresh nearby riders from Redis, in distance order.
4. Matching locks the order, validates the current claim, expires old offers and selects an eligible rider.
5. Load increases serialize on the rider row. Load includes active assigned orders plus live pending offers.
6. A pending offer reserves one slot for 30 seconds. Expiry causes the queue worker to try another eligible rider.
7. Acceptance locks/rechecks the order and recipient, rechecks capacity and updates the offer only while its expiry
   is still in the future. That final SQL predicate uses wall-clock time after lock waits.
8. Offer acceptance, rider assignment and queue completion commit together. Delivery/cancellation free active load.

The order lock and winner index prevent two riders winning an order. The rider lock plus a separate committed-load
read prevents concurrent orders exceeding capacity. Redis observations are snapshots; PostgreSQL remains the
authority for reservations and assignment. Failed workers leave durable retryable jobs, and stale lease tokens
cannot override newer claims.

### Payments

The webhook verifies HMAC-SHA256 over `timestamp + '.' + exact raw body`, checks a 300-second tolerance and validates
event type/order/amount. The event ID is deduplicated durably. Concurrent replays cannot apply a second payment
effect. Restaurant acceptance remains a separate API operation after payment succeeds.

### Live tracking and ETA

Only the owning customer can subscribe. The first SSE event is an immediate snapshot. A scheduled refresh batches
SQL reads, shares rider lookups per refresh and sends changed snapshots plus 15-second keepalives. Writes are bounded
per connection; slow clients can skip intermediate snapshots. Delivery/cancellation, disconnection or JWT expiry
closes the stream. Reconnection reads current state rather than replaying a durable event log.

ETA is a heuristic based on distance, a road factor, assumed speed and pickup handling time. Missing/stale rider
positions produce no fabricated location/ETA. It is not traffic-aware route planning or a promised delivery deadline.

### AI support

Ownership is checked before calling Groq. The model chooses one allowlisted tool with empty arguments:
`get_order_status`, `explain_order_delay` or `unsupported_question`. The server binds the order/customer identity,
executes the authorized read and constructs the answer from the observed facts. The model cannot supply SQL,
another customer's order ID or an invented status. Delay reasons are returned and logged for ops. With no stored
promised deadline, lateness is reported as `UNKNOWN` rather than asserted from age alone.

## Trade-offs and limits

- A modular monolith keeps deployment and transactions simple. PostgreSQL queue polling adds a small delay but
  avoids a separate broker and an enqueue/transaction consistency gap.
- Reserving offer capacity avoids over-offering but holds a slot while the rider considers the offer.
  Simulator runs share the same queue and geography by default. Unfinished orders from earlier runs can reserve
  capacity through offers that a later simulator deliberately skips. Isolated geography avoids those foreign
  offers, but old jobs still consume background resources.
- Latest-only Redis observations reduce write/storage volume; historical route analysis is not implemented.
- Tracking uses refreshed snapshots, not a durable event feed. Customers reconnect after instance restarts.
- Capacity two is supported. Coordinated route batching, surge-aware dispatch and app-level rate limiting are
  not implemented as bonus features.
- One local run is not a production capacity guarantee. Check the public host with the 200-order simulator and
  evaluator-style 100-rider/300-order load, including actual SSE subscribers.
- A working Groq key/model/quota is required for real support calls. Provider failures return explicit errors.
- The current Free deployment has intermittent multi-second request stalls. Database access, connection waits,
  network setup and CPU scheduling have not yet been separated as causes. Region proximity alone does not prove
  low latency, and increasing client timeouts does not establish the required performance.

## Validation

Historical local verification at `9c2cb58` passed 417 Java tests, including the opt-in 200-order/100-rider HTTP test,
and 19 Python simulator tests in local verification. The workload observed zero duplicate assignments or rider
capacity violations. These tests were not rerun as part of preparing these submission documents. As of
27 December 2026, the developer reports public docs working and cloud simulator runs reaching assignment/pickup,
but no successful end-to-end deployed simulator run. The 300-order/two-minute evaluation target remains unverified.
