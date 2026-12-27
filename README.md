# Tomato Live

Spring Boot backend for order dispatch and live tracking, built incrementally against the assignment contract.

## Submission guide and feature status

Public API: [https://tomato-l1vj.onrender.com](https://tomato-l1vj.onrender.com)

Interactive docs: [Swagger UI](https://tomato-l1vj.onrender.com/docs).
Specification: [OpenAPI JSON](https://tomato-l1vj.onrender.com/v3/api-docs).

The backend has implementations for M1–M7, dispatch-race integration tests (G1) and the API simulator (G2).
Historical local verification at `9c2cb58` passed 417 Java tests and 19 Python tests. These results are local,
not a successful deployed load benchmark. Deployment configuration is committed at `e57e65f`.

Status as reported on 27 December 2026: Render deployment is Live and both documentation endpoints work.
Cloud simulator runs have reached payment, READY, rider assignment and pickup, but none has completed delivery
successfully. Intermittent request stalls remain under investigation. A geographically isolated one-order run
had no foreign offers and 4.506-second READY-to-accept time, but later timed out on the offers endpoint.
This is not a passing end-to-end result. The 100-rider/300-order/two-minute target remains unverified.

| Feature                                                         | Status                                                                            |
|-----------------------------------------------------------------|-----------------------------------------------------------------------------------|
| M1–M7                                                           | Implemented with local tests; deployed end-to-end verification incomplete.        |
| G1 dispatch races                                               | Implemented and locally tested.                                                   |
| G2 200-order/100-rider simulator                                | Implemented and locally tested.                                                   |
| Capacity two                                                    | Implemented and exercised.                                                        |
| Coordinated route batching, surge assignment, app rate limiting | Not implemented.                                                                  |
| Public documentation                                            | Working as reported by the developer. Incognito access still needs a final check. |
| Deployed delivery lifecycle and load                            | Not passed; intermittent timeouts under investigation.                            |
| Deployed SSE and real Groq questions                            | Not yet recorded as verified.                                                     |

Architecture, data model and trade-offs are in [ARCHITECTURE.md](ARCHITECTURE.md).
Development AI assistance and runtime model/tool usage are recorded in [AI_USAGE.md](AI_USAGE.md).

### Environment setup

Copy `.env.example` to a local `.env`, fill `JWT_SECRET_BASE64` and, for real support calls, `GROQ_API_KEY`.
The template contains only documented defaults/placeholders. Generate a signing key once with
`openssl rand -base64 32` and keep it stable. The real `.env` is ignored by Git.

Spring Boot does not automatically load `.env`. For a file you created and trust, export its values in your shell:

```bash
set -a
. ./.env
set +a
docker compose up -d --wait postgres redis
./mvnw spring-boot:run
```

On a hosting provider, configure deployment variables through its secrets/variables interface and use the deployed
database/Redis addresses. Keep the evaluator hook enabled for the evaluation service. Do not use localhost URLs
for databases in other containers/services.

### Test access and actor tokens

The evaluator contract uses JWTs, not a shared username/password login. With `EVAL_ENABLED=true`, call:

```bash
curl -sS -X POST https://tomato-l1vj.onrender.com/api/eval/actors \
  -H 'Content-Type: application/json' \
  -d '{"riders":2,"restaurants":1,"customers":1,"near":{"lat":28.6139,"lng":77.2090},"rider_capacity":2}'
```

Use each returned actor's token as `Authorization: Bearer <token>`, or paste it into Swagger's Authorize dialog
without the Bearer prefix. Tokens expire; provision fresh actors when needed. Rider seed coordinates do not make
the rider online, so post live locations before expecting dispatch. Admin access uses the separate operator-only
provisioning command documented below; admin tokens and the signing key are not published as test credentials.

### Before submitting the fixed links

Verify `/docs`, evaluator provisioning, the full order/payment/dispatch lifecycle, real customer SSE tracking and
both support questions through the public URL. Run the simulator against the public host and retain its report.
Record subsequent successful cloud checks here without replacing failures with assumed passes. Keep dispatch
and evaluator provisioning enabled for evaluation, retain the required mock webhook secret, and maintain the
service through 31 January 2027. Free hosting does not guarantee uninterrupted availability. The submission form
says links lock after submitting. Before declaring readiness, also complete public-repository, creation-date and
secret-history checks; those are separate from the local test results above.

## Current implementation

- Java 25, Spring Boot 4.2.1, Maven, PostgreSQL and Flyway.
- Customer, restaurant, rider and admin actor identities.
- JWT issuance and verification, role checks and actor ownership checks.
- Request validation and consistent JSON errors.
- Flag-controlled evaluator actor provisioning, with rider capacity and initial coordinates persisted.
- Operator-only admin provisioning command.
- Customer order creation with PostgreSQL-enforced idempotency.
- Order retrieval scoped to the customer, restaurant, assigned rider or admin.
- Legal order transitions, role-specific cancellation and durable READY dispatch jobs.
- Signed payment webhooks with timestamp checks, durable event deduplication and amount validation.
- Rider location ingestion, Redis GEO radius searches and 60-second offline detection.
- Asynchronous dispatch, capacity reservations, 30-second offers and rider assignment.
- Customer-only live order tracking with Server-Sent Events and an updated delivery ETA.
- AI support through cloud tool calls, owned order snapshots and operational delay classifications.
- OpenAPI JSON at `/v3/api-docs` and Swagger UI through `/docs`.
- API simulator for 200 orders and 100 moving riders, with an opt-in real HTTP integration test.

M1–M7 have local implementations. Render is deployed; end-to-end cloud verification remains incomplete as described
above.

## Local setup

Requirements: JDK 25, Docker with Compose, and OpenSSL for generating a development signing key. Run the commands from
the repository root.

Generate a development key once in your terminal:

```bash
export JWT_SECRET_BASE64="$(openssl rand -base64 32)"
```

Reuse the same signing key when provisioning tokens and running the API. Generating another key invalidates previously
issued tokens. Supply the key through environment configuration; do not commit it.

Start PostgreSQL and Redis, then run the tests:

```bash
docker compose up -d --wait postgres redis
./mvnw test
```

Start the API with the evaluator hook enabled:

```bash
EVAL_ENABLED=true ./mvnw spring-boot:run
```

The API runs at `http://localhost:8080`.

## Interactive API documentation

Open [Swagger UI](http://localhost:8080/docs). `/docs` redirects to the Swagger UI page. The generated specification is
available at [OpenAPI JSON](http://localhost:8080/v3/api-docs).

To call a protected endpoint:

1. Obtain an actor token using the evaluator hook or admin command below.
2. Click **Authorize** in Swagger UI and paste the JWT without the `Bearer` prefix.
3. Choose an endpoint, select **Try it out**, and execute the request.

Swagger UI adds the `Authorization: Bearer <token>` header. The API continues to enforce authentication and ownership
independently of its documentation.

The evaluator operation appears only when `EVAL_ENABLED=true`. Restart the application after changing that flag.

## Evaluator actor hook

`POST /api/eval/actors` requires no JWT and is controlled by `EVAL_ENABLED`, which defaults to `false`. Enable it on the
evaluator deployment. When disabled, the endpoint returns `404` and is absent from the OpenAPI document.

```bash
curl -i -X POST http://localhost:8080/api/eval/actors \
  -H 'Content-Type: application/json' \
  -d '{"riders":2,"restaurants":1,"customers":1,"near":{"lat":28.6139,"lng":77.2090},"rider_capacity":2}'
```

The `200` response has exactly these groups and entry fields:

```json
{
  "riders": [
    {
      "id": "<UUID>",
      "token": "<JWT>",
      "capacity": 2
    }
  ],
  "restaurants": [
    {
      "id": "<UUID>",
      "token": "<JWT>"
    }
  ],
  "customers": [
    {
      "id": "<UUID>",
      "token": "<JWT>"
    }
  ]
}
```

This example shows entry shapes; array lengths match the requested counts. Counts may be zero, capacity must be at least
one, and latitude and longitude must be valid geographic coordinates. Initial rider coordinates are seed data. A rider
becomes online only after an accepted live location ping; provisioning alone does not refresh live presence.

## Order creation and idempotency

`POST /api/orders` requires a CUSTOMER JWT and an `Idempotency-Key` header containing 1 to 128 characters and at least
one non-whitespace character. The customer ID is always taken from the JWT.

The brief specifies the endpoint, header and required response fields but does not specify the creation request body.
This implementation defines the following body:

```json
{
  "restaurant_id": "<restaurant UUID returned by the evaluator hook>",
  "total": 250.00,
  "delivery": {
    "lat": 28.6200,
    "lng": 77.2100
  }
}
```

`total` is a mock checkout amount in major currency units. It must be positive, fit ten integer digits and have at most
two decimal places. It is stored as PostgreSQL `NUMERIC(12,2)`. Coordinates must be valid latitude and longitude. The
restaurant profile must exist.

Creation returns `201` with these fields, without a response wrapper:

```json
{
  "id": "<order UUID>",
  "status": "PLACED",
  "total": 250.00
}
```

Idempotency behavior:

| Request                                | Result                                           |
|----------------------------------------|--------------------------------------------------|
| New customer/key pair                  | Create one order and return `201`                |
| Same customer/key and equivalent input | Return the original creation response with `201` |
| Same customer/key and different input  | Return `409` with `IDEMPOTENCY_CONFLICT`         |
| Different customers using the same key | Independent orders                               |
| Same customer using another key        | Another order                                    |
| Rejected creation                      | No order or key reservation is stored            |

JSON property order and whitespace are ignored. Equivalent decimal representations such as `250`, `250.0` and `250.00`
have the same fingerprint. The fingerprint covers the restaurant ID, total and delivery coordinates. Keys are scoped to
customers and retained with their orders, without an expiry in this implementation.

PostgreSQL's unique constraint on `(customer_id, idempotency_key)` and `INSERT ... ON CONFLICT DO NOTHING` enforce
uniqueness across concurrent requests and application instances. The following read runs in `READ COMMITTED` isolation
and retrieves the committed winner. A preliminary lookup is only a retry optimization.

POST retries replay the original creation response, including `status: PLACED`, even if the stored order later changes
state. `GET /api/orders/{id}` returns the current stored state. The order starts at `PLACED`. Dispatch begins after
payment, restaurant acceptance and a committed READY transition.

The two parallel-request integration checks use committed fixtures, a start barrier, separate HTTP requests and database
transactions, and clean up their own fixture data afterward.

## Order retrieval and ownership

`GET /api/orders/{id}` requires a valid JWT and returns `200` with the current stored `id`, `status` and `total`. No
`Idempotency-Key` header is required for a read.

```json
{
  "id": "<order UUID>",
  "status": "PLACED",
  "total": 250.00
}
```

| Caller                         | Access                                            |
|--------------------------------|---------------------------------------------------|
| Owning customer                | Read their own order                              |
| Order's restaurant             | Read an order placed with that restaurant         |
| Admin                          | Read any order                                    |
| Another customer or restaurant | `404`, using the same response as a missing order |
| Rider                          | Assigned orders only, otherwise `403`             |
| Missing or invalid JWT         | `401`                                             |

Customer and restaurant access is enforced in the database query, using both order ID and the caller's ownership ID. The
caller ID and role come from the validated JWT. Query parameters cannot change that identity or role. The service also
checks the supplied identity and role against the security context before querying.

For customer and restaurant reads, a missing order and an order outside the permitted scope both return `NOT_FOUND` with
the message `Order not found`.
This policy avoids confirming another customer's or restaurant's order exists. An invalid UUID returns `400`.

The GET response reports current state; a repeated POST continues to replay its original creation response. Internal
idempotency keys and request fingerprints are excluded from the GET response. The order includes `assigned_rider_id`once
a rider accepts. Receiving an offer alone grants no order access.

## Order status transitions and cancellation

`POST /api/orders/{id}/status` requires a JWT and a body containing the target status. It does not require
`Idempotency-Key`.

```json
{
  "status": "READY"
}
```

A successful transition or authorized same-state retry returns `200` with the current `id`, `status` and `total`.

| Caller                     | Allowed transition                   | Prerequisite                           |
|----------------------------|--------------------------------------|----------------------------------------|
| Owning restaurant          | `PLACED -> ACCEPTED`                 | Stored successful payment confirmation |
| Owning restaurant          | `ACCEPTED -> READY`                  | Normal forward progression             |
| Assigned rider             | `READY -> PICKED_UP`                 | Stored rider assignment                |
| Assigned rider             | `PICKED_UP -> DELIVERED`             | Same assigned rider                    |
| Owning customer            | `PLACED/ACCEPTED -> CANCELLED`       | Before READY                           |
| Owning restaurant or admin | `PLACED/ACCEPTED/READY -> CANCELLED` | Before pickup                          |

Admin permissions are limited to cancellation here. Admins cannot bypass payment, preparation or delivery rules.
`DELIVERED` and `CANCELLED` are terminal: they cannot change to another status. An authorized repeat of the current
target status is a no-op and does not change the status timestamp or enqueue another job. Role permission is checked
before treating a request as a retry.

Status updates load an owner-scoped row using a pessimistic write lock. The lock is held through the transaction, so
concurrent requests validate the latest committed state in sequence. Unrelated customers, restaurants and riders get the
same `404` as a missing order. An owner whose role cannot request the target receives `403`.

Illegal transitions return `409 INVALID_ORDER_TRANSITION`; customer cancellation at READY returns
`409 CANCELLATION_NOT_ALLOWED`; acceptance without successful payment returns `409 PAYMENT_REQUIRED`. Malformed JSON,
unknown status values and invalid UUIDs return `400`. Errors retain the shared envelope and request ID.

### Payment and assignment prerequisites

V4 adds `paid_at`, `assigned_rider_id` and `status_changed_at` to orders. The status request accepts only `status`;
request fields cannot supply payment confirmation or assign a rider. Database constraints also require payment before
accepted/prepared/delivery states and an assigned rider for pickup and delivery.

The signed payment webhook writes payment confirmation after verifying the signature and amount. Order acceptance
requires successful payment. Rider acceptance of a dispatch offer assigns the rider and keeps the order READY.
The assigned rider then requests PICKED_UP and DELIVERED.

`status_changed_at` records actual transitions and is preserved on no-op retries and rider assignment.
The assigned rider ID remains in order history after delivery or cancellation. Only assigned READY and PICKED_UP
orders count toward active work.

### Durable dispatch handoff

A new transition to READY stores one row in `dispatch_jobs` in the same PostgreSQL transaction as the order change.
`DispatchQueue.enqueue` requires an existing transaction. A queue write failure rolls back the order update, timestamp
and job together. The order ID is the queue row's primary key, preventing duplicate READY jobs.

The background worker polls committed jobs with `processed_at IS NULL` whose `next_attempt_at` is due.
It checks the current order status and claim token after looking up nearby riders. Cancellation finishes the
job and invalidates any pending offer in the same PostgreSQL transaction as the status change.

The status integration tests cover permission and prerequisite failures, terminal states, cancellation windows, no-op
retries, real database constraints and rollback after an actual queue insert. Parallel tests check repeated READY
requests and cancellation racing with READY.

## Signed payment webhook

The evaluator contract is:

- `POST /api/payments/webhook`
- `Content-Type: application/json`
- Header: `X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256>`
- Signing input: the timestamp text, a dot, and the exact raw body bytes.
- The HMAC key is the UTF-8 secret string, including its `whsec_` prefix.

```json
{
  "id": "evt_example_001",
  "type": "payment.succeeded",
  "data": {
    "order_id": "<order UUID>",
    "amount": 250.00
  }
}
```

Set the evaluator deployment environment to:

```text
PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test
EVAL_ENABLED=true
```

The webhook secret is independent of `JWT_SECRET_BASE64`. The configuration defaults to the evaluator's published mock
secret and can be supplied through the environment. The webhook requires its signature rather than a JWT; only this
exact POST path is exempt from JWT authentication.

The controller reads raw bytes, verifies the signature and timestamp, then decodes and validates JSON before starting
payment processing. It does not reserialize JSON to verify a signature. Signature hex is compared using the JDK
digest-comparison API. Each verification has its own `Mac` instance for concurrent-request safety.

The default timestamp tolerance is 300 seconds in either direction, inclusive. `app.payments.webhook.tolerance-seconds`
is configurable from 1 to 3600 seconds. Missing, malformed, incorrect, expired or far-future signatures return
`401 INVALID_WEBHOOK_SIGNATURE`.

A successful event returns:

```json
{
  "received": true
}
```

The order is write-locked and the amount is compared numerically to its stored total. Amounts are in the same major
currency units as `order.total`, with at most two decimal places. The transaction records `paid_at` only if it was
previously absent and inserts a durable `payment_events` receipt. The event ID is the primary key. Both operations
commit or roll back together.

| Delivery                                             | Result                                                      |
|------------------------------------------------------|-------------------------------------------------------------|
| New valid event, matching amount and existing order  | `200` and a committed receipt                               |
| Repeated event ID, including a fresh valid signature | `409 PAYMENT_EVENT_REPLAY`, no repeated payment effect      |
| Amount differs from the stored total                 | `409 PAYMENT_AMOUNT_MISMATCH`, no receipt or payment change |
| Unknown order                                        | `404`, no receipt                                           |
| Correct signature but malformed/invalid payload      | `400`                                                       |
| Invalid or expired signature                         | `401`, no processing                                        |

Failed processing does not consume an event ID, so a corrected and correctly signed retry can succeed. The database
primary key and a transactional conflict check protect deduplication across concurrent requests and application
instances. A race reusing one event ID for two orders cannot leave both orders paid.

Distinct valid event IDs for an already-paid order are recorded as separate confirmations without changing the original
payment timestamp or applying the payment state again. The webhook does not automatically accept or prepare an order:the
owning restaurant must still request ACCEPTED through the status API. A late confirmation is recorded for a cancelled
order without reopening it.

### Local mock-provider script

Python 3's standard library is used only for the mock-provider helper. No Python packages are required by the backend or
script.

In the terminal carrying the existing JWT key, start the API with:

```bash
export PAYMENT_WEBHOOK_SECRET='whsec_aiopen_r2_test'
EVAL_ENABLED=true ./mvnw spring-boot:run
```

Provision actors and create an order through `/docs`. In another terminal, send a matching payment:

```bash
python3 scripts/send_payment_webhook.py <order-UUID> 250.00 --event-id evt_demo_001
```

The script constructs JSON with a numeric amount, signs the exact bytes using the evaluator formula, and sends those
same bytes. It prints the HTTP status and response. Rerunning that command with the same event ID returns the expected
`409` replay rejection; the script exits nonzero for non-2xx responses.

The helper uses the published mock secret by default. If you override it, supply the same `PAYMENT_WEBHOOK_SECRET` to
the helper process and API process. Use `--base-url https://your-deployment.example` to target a deployment.

After a successful payment, authorize as the order's restaurant in `/docs` and request ACCEPTED, then READY. That
creates the durable dispatch job consumed by the background worker.

## Rider locations and offline detection

### Ingestion and presence

The required endpoint is `POST /api/riders/{id}/location`. Send the rider's JWT in the Authorization header. A rider can
write only their own location; customers, restaurants, admins and other riders cannot send pings on their behalf.
The actor must also have an existing rider profile.

The brief fixes the endpoint but not the location body. This implementation accepts:

```json
{
  "lat": 28.6139,
  "lng": 77.2090
}
```

`lat` and `lng` are required numbers. Latitude is limited to Redis GEO's supported range of -85.05112878 through
85.05112878 degrees; longitude is -180 through 180. An optional ISO-8601 UTC `recorded_at` can be supplied. Send pings
every five seconds. Timestamps are compared at millisecond precision.

A successful ping returns `200`:

```json
{
  "id": "<rider UUID>",
  "online": true,
  "location": {
    "lat": 28.6139,
    "lng": 77.2090,
    "recorded_at": "2026-12-26T10:00:00Z",
    "last_seen_at": "2026-12-26T10:00:01Z"
  }
}
```

`last_seen_at` comes from Redis server time. `recorded_at` is the supplied sample time, or server receipt time if
omitted.
The optional timestamp must be no more than 60 seconds old or 5 seconds ahead of Redis time. Devices should keep their
clocks synchronized when supplying timestamps. Without `recorded_at`, the latest arrival wins, including delayed network
requests; clients needing sample-order protection must supply it consistently.

| Timestamped delivery                           | Result                                   |
|------------------------------------------------|------------------------------------------|
| Newer sample within the allowed window         | Update the point and heartbeat           |
| Older sample than the stored sample            | `409 STALE_RIDER_LOCATION`               |
| Identical timestamp and equivalent coordinates | `200`, preserving the original heartbeat |
| Identical timestamp and different coordinates  | `409 LOCATION_TIMESTAMP_CONFLICT`        |
| Timestamp outside the allowed window           | `400 INVALID_LOCATION_TIMESTAMP`         |

An expired duplicate does not bring a rider online. Repeated requests without a timestamp count as fresh heartbeats,
including when a stationary rider sends the same coordinates.

The companion `GET /api/riders/{id}/location` lets the rider or an admin inspect presence. It returns the same online
shape, or `{"id":"<rider UUID>","online":false,"location":null}` when there has been no live ping or the latest accepted
fresh ping is at least 60 seconds old. Customers use the order tracking endpoint below.
No live ping updates the PostgreSQL seed coordinates.

Missing/invalid JWTs return `401`; an unauthorized identity/role returns `403`; a missing authorized rider profile
returns
`404`; malformed coordinates or timestamps return `400`; Redis failures return `503 LOCATION_STORE_UNAVAILABLE`. All
use the existing error envelope and request ID. The operations are documented at `/docs`.

### Redis data and request flow

The Redis server runs as a separate Compose service. Spring Boot's Redis starter supplies Spring Data Redis and its
Lettuce client. The application uses StringRedisTemplate and cached RedisScript beans; no Redis repository entities
are needed. All three keys use the same configurable hash tag so a future cluster can execute each script in one slot:

| Key                         | Structure      | Purpose                                                   |
|-----------------------------|----------------|-----------------------------------------------------------|
| `{tomato:riders}:geo`       | GEO sorted set | Rider coordinates for radius searches                     |
| `{tomato:riders}:last_seen` | Sorted set     | Rider UUID scored by accepted server receipt milliseconds |
| `{tomato:riders}:positions` | Hash           | Rider UUID mapped to latest coordinates and timestamps    |

The prefix is configurable through `RIDER_LOCATION_KEY_PREFIX`. Do not change the three keys independently.

The HTTP flow is JWT verification, DTO validation, service ownership check, an indexed PostgreSQL profile-existence
read, and one Redis update script. The profile read's transaction finishes before the Redis operation. There is no
cross-database transaction and no PostgreSQL location write per ping. Memory holds one latest point per indexed rider,
not a growing ping history.

The Lua update script validates timestamp ordering and updates GEO, metadata and heartbeat without interleaving with
another ping or cleanup script. Lua is Redis's server-side scripting language. Scripts provide isolation from other
commands, not rollback of earlier commands on an error. The write scripts therefore check key types before mutation;
reads also require matching metadata and heartbeat timestamps. Redis errors are surfaced as unavailable rather than
pretending a ping succeeded.

An internal nearby search uses GEOSEARCH with a radius, ascending distance and freshness filtering. It filters stale
candidates before returning results, without a raw nearest-N limit that could hide an online rider behind stale ones.
The worker checks and reserves capacity in PostgreSQL before sending an offer.
Ingestion does not run dispatch or consume the durable queue in an HTTP request.

### Offline timing and cleanup

Presence reads and nearby searches use Redis TIME and exclude a rider when `now - last_seen_at >= 60,000 ms`.
Offline correctness does not depend on a timer, Java process clock, TTL notification or cleanup having run.

A scheduled Lua cleanup runs every five seconds by default, removing up to 500 stale riders from all three structures.
It cannot interleave with a new ping. Multiple API instances may run cleanup safely. A backlog can delay physical
removal but cannot make stale riders eligible. After a Redis restart, recovered entries are still checked for freshness.

The scheduler runs only in the servlet application, so the admin provisioning CLI does not run background cleanup.
`RIDER_LOCATION_CLEANUP_ENABLED=false` disables physical cleanup for operational/debugging use; freshness checks remain
active. The local Redis Compose service uses append-only persistence and a dedicated volume.

### Configuration and verification

`REDIS_URL` defaults to `redis://localhost:6379`. Use the deployment Redis URL in hosting configuration. If the API is
later placed inside Compose, use the service hostname `redis`, because localhost would refer to the API container.
Redis connection and command timeouts default to two seconds.

Run tests with both services available. The existing test properties keep Hikari minimum-idle at zero and disable the
background location scheduler. New tests use a unique Redis key prefix and delete only their own three keys. They call
cleanup explicitly and age fixture timestamps instead of sleeping for a minute. They exercise real Redis GEO and Lua,
nearest ordering, radius filtering, offline reads, duplicate/out-of-order pings, cleanup bounds, cleanup racing with
pings,
parallel timestamped updates, ownership, validation, the common error response and OpenAPI. No Testcontainers, embedded
Redis dependency or Redis database flush is introduced.

Manual check: provision a rider, authorize with that rider's JWT at `/docs`, send a location ping and read its presence.
Stop pings for at least 60 seconds, then read again; `online` must be false. Send a fresh ping to bring it online again.
There is no new Flyway migration in M3.

## Dispatch worker and rider offers

The same Spring Boot deployment runs an HTTP API and a scheduled worker. The PostgreSQL `dispatch_jobs` table is
the durable queue. Redis provides the latest online locations. The READY endpoint commits a queue row with the
order status and returns. The location endpoint only updates the rider position. Matching runs on the scheduler.

### Try the two rider endpoints

1. Enable the evaluator hook and provision two riders, a restaurant and a customer near the same point.
2. For each rider, send a live location ping every five seconds with that rider's JWT. Initial profile coordinates
   alone do not create online presence. Put rider A closer to the restaurant than rider B.
3. Create an order, send its signed payment, then request ACCEPTED and READY with the restaurant JWT.
4. Poll the following endpoint as rider A. An empty list is normal before the worker runs.

```bash
curl -sS "http://localhost:8080/api/riders/$RIDER_ID/offers" -H "Authorization: Bearer $RIDER_TOKEN"
```

```json
{
  "offers": [
    {
      "offer_id": "<offer UUID>",
      "order_id": "<order UUID>"
    }
  ]
}
```

Only the rider whose JWT matches the path can list or accept their offers. A successful list always contains
the `offers` array. Expired, accepted and cancelled offers disappear. Accept a listed offer without a request body.

```bash
curl -i -X POST "http://localhost:8080/api/riders/$RIDER_ID/offers/$OFFER_ID/accept" -H "Authorization: Bearer $RIDER_TOKEN"
```

```json
{
  "id": "<order UUID>",
  "status": "READY",
  "total": 250.00,
  "assigned_rider_id": "<rider UUID>"
}
```

A successful acceptance returns 200. To verify timeout, leave a second order's offer unanswered for 30 seconds
while both riders keep sending pings. The expired ID cannot be accepted. The next eligible rider gets a new ID
on the next worker pass. Use the assigned rider JWT for PICKED_UP and DELIVERED through the order status API.

| Situation                                            | Result                                                            |
|------------------------------------------------------|-------------------------------------------------------------------|
| Missing or invalid JWT                               | 401                                                               |
| Wrong role or a different rider ID in the URL        | 403                                                               |
| Unknown offer or an offer owned by another rider     | 404                                                               |
| Expired offer, including before the next worker pass | 409 OFFER_EXPIRED                                                 |
| Cancellation or repeated acceptance                  | 409 OFFER_CLOSED                                                  |
| Offline at acceptance                                | 409 RIDER_OFFLINE, send a fresh ping while the offer remains open |
| Capacity conflict                                    | 409 RIDER_AT_CAPACITY                                             |
| Redis unavailable during acceptance                  | 503 LOCATION_STORE_UNAVAILABLE                                    |

### Queue, timeouts and recovery

Flyway V6 adds a due time and a claim token to each job. PostgreSQL selects one due row using
`FOR UPDATE SKIP LOCKED` and records a unique token with a ten-second lease. The worker commits the claim
before looking up online riders around the restaurant in Redis. The matching transaction locks the order,
validates the claim and verifies the order is still unassigned and READY. A later worker can recover an abandoned
lease. The old token cannot publish an offer or reschedule a newer attempt.

The default search radius is 5,000 metres. Within the radius the nearest eligible rider who has not yet had
an offer for this order is preferred. After everyone has had a turn, the worker rotates through previous
candidates by oldest expiry, with a five-second cooldown after a timeout. Each new offer gets a new ID.
If no rider is available or a capacity race was lost, the job becomes due again in one second. A Redis failure
also defers the job. A worker crash leaves the lease to expire.

A pending offer and its job's next due time are committed together. The worker returns immediately and polls other
jobs. At the deadline, expired offers stop appearing in GET and stop consuming capacity even if the worker is
delayed. The worker marks the previous offer EXPIRED before inserting a replacement. PostgreSQL wall-clock time
is checked again in the final conditional acceptance update after any lock waits. The deadline itself is excluded.

### Concurrency rules

- The order row lock serializes matching, acceptance, status changes and cancellation for one order. A partial
  unique index allows at most one PENDING or ACCEPTED offer per order. The assigned rider is stored on the order.
- Every new reservation locks the rider profile and counts usage again in a separate READ COMMITTED statement.
  That count sees transactions that committed while the worker waited. A candidate list is only a starting point.
- Usage equals unexpired pending offers plus assigned orders in READY or PICKED_UP. Accepting converts one existing
  reservation into one assignment. A rider with zero spare places may accept their own reserved offer.
- Accepting the offer, writing the rider ID and finishing the job share a transaction. An error rolls back all
  three. Cancellation closes pending offers. Delivery or cancellation releases capacity through the order status.

The scheduler is enabled in servlet mode by default. Set `DISPATCH_WORKER_ENABLED=false` to stop polling in a given
instance. At least one deployed instance needs polling enabled. Set `DISPATCH_RADIUS_METERS` to change the radius.
The worker processes up to 32 jobs per pass with a 250 ms delay between passes. Spring's scheduler has two threads
so location cleanup can run while dispatch is busy. Redis GEO location observations are snapshots. The rider
must still be online when requesting acceptance. PostgreSQL is authoritative for the reservation and assignment.

### Integration tests

Run `./mvnw -Dtest=DispatchIntegrationTests,DispatchSchedulerTests test` with PostgreSQL and Redis running.
The database user needs permission to create a temporary schema. Each dispatch test context gets a random
schema and Redis prefix so it cannot poll development jobs. Test cleanup removes these fixtures. The regular test
configuration disables polling. The scheduler test explicitly enables it and waits for a committed READY job to
produce an offer. Other tests advance fixture deadlines and run worker attempts explicitly for deterministic races.

## Live order tracking

Open `GET /api/orders/{id}/track` with the owning customer's JWT and `Accept: text/event-stream`.
The endpoint takes no request body or idempotency key. A successful subscription returns HTTP 200 with
`Content-Type: text/event-stream` and keeps the response open. The endpoint is also documented at `/docs`.

Run the API using the local setup above. In a second terminal, replace the following placeholders with an
order ID from `POST /api/orders` and that order's owning customer JWT from the evaluator hook.

```bash
ORDER_ID='<order UUID>'
CUSTOMER_TOKEN='<owning customer JWT>'

curl -i -N "http://localhost:8080/api/orders/$ORDER_ID/track" \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H "Accept: text/event-stream"
```

`-i` displays response headers and `-N` displays streamed output without curl's normal output buffering. Keep
this terminal open. Starting from a newly created PLACED order, use another terminal or Swagger UI to exercise
the following flow.

1. Send the signed payment webhook with an amount matching the order total, using the mock provider script above.
2. As the owning restaurant, request ACCEPTED and then READY through `POST /api/orders/{id}/status`.
3. Send rider location pings every five seconds. The dispatch worker offers the READY order to an eligible rider.
4. As the offered rider, poll `GET /api/riders/{id}/offers`, then accept with
   `POST /api/riders/{id}/offers/{offerId}/accept`. The stream should now include the assigned rider and ETA.
5. As that rider, request PICKED_UP and continue sending location pings toward the delivery coordinates.
   The stream should show the new location and an updated estimate.
6. Request DELIVERED. Expect one final tracking event followed by a closed response.

Each named `tracking` event contains a complete JSON snapshot. A frame ends with a blank line. The following
illustrative frame shows a rider who has picked up an order.

```text
event:tracking
data:{"id":"<order UUID>","status":"PICKED_UP","total":250.00,"rider_id":"<rider UUID>","location_status":"ONLINE","location":{"lat":28.619,"lng":77.209,"recorded_at":"2026-12-26T10:00:00Z","last_seen_at":"2026-12-26T10:00:00Z"},"eta_seconds":34}

```

| Field             | Meaning                                                                                              |
|-------------------|------------------------------------------------------------------------------------------------------|
| `id`              | The subscribed order UUID.                                                                           |
| `status`          | The current order status stored in PostgreSQL.                                                       |
| `total`           | The stored order total, in the same major currency units used by the order API.                      |
| `rider_id`        | The assigned rider UUID during an active assignment, otherwise null. Terminal snapshots return null. |
| `location_status` | The availability of tracking data, as described below.                                               |
| `location`        | Fresh coordinates for the assigned rider with `recorded_at` and `last_seen_at`, otherwise null.      |
| `eta_seconds`     | Estimated seconds remaining, or null when no estimate is available. DELIVERED returns zero.          |

A new connection gets the current state immediately. Spring MVC pushes changes using Server-Sent Events (SSE).
Each instance refreshes only its own active subscriptions, with a one-second delay between passes by default.
Set `app.tracking.refresh-ms` to adjust that delay. The server deduplicates identical subscriptions for database
reads, matches every order with its customer in one PostgreSQL query, and reuses a rider's location across orders
within that refresh. PostgreSQL supplies order state and assignment, and Redis supplies live rider positions.
Riders still send pings every five seconds. The refresh does not generate additional position samples.

Each connection may have one write in progress. The feed represents current state, so fast successive changes
can appear together in a later snapshot. A slow client can skip an intermediate snapshot. There is no event
history replay or `Last-Event-ID` resume. Reconnecting starts with the latest stored state. A terminal order
returns its final snapshot and closes again. Idle streams receive a comment heartbeat approximately every
15 seconds. That heartbeat does not refresh rider presence.

| Location status | What the customer sees                                                                                                               |
|-----------------|--------------------------------------------------------------------------------------------------------------------------------------|
| `UNASSIGNED`    | The current order status, without coordinates or an ETA. A pending offer grants no location access.                                  |
| `ONLINE`        | The assigned rider's latest point, both timestamps and `eta_seconds`.                                                                |
| `OFFLINE`       | A rider is assigned but has no fresh point. A rider silent for 60 seconds is offline. Coordinates and ETA are null until a new ping. |
| `UNAVAILABLE`   | Redis could not provide a position. The order status remains visible. A later refresh retries.                                       |
| `FINISHED`      | No rider ID or coordinates. ETA is zero for DELIVERED and null for CANCELLED. The stream closes.                                     |

Before pickup the estimate covers rider to restaurant, then restaurant to customer, with 90 seconds for collection.
After pickup only rider to customer remains. The calculation uses Haversine distance, a road distance multiplier of
1.25 and a speed assumption of 20 km/h. An active trip reports at least one second. This is a distance-based
estimate, with no live traffic input.

The JWT must carry the CUSTOMER role. Missing or invalid credentials return 401, other roles get 403, and both
a missing order and another customer's order return 404. Invalid UUIDs return 400. These errors use the shared
JSON error envelope before the stream opens. Expired credentials also return 401. An open stream ends when
its JWT expires. Use fresh credentials when reconnecting. A customer token can subscribe only to orders owned
by its subject. Restaurant, rider and admin tokens do not grant access to this stream.

Delivery and cancellation send a final event and close the stream. Cancellation clears the rider ID, location
and ETA. If PostgreSQL becomes unavailable or ownership can no longer be verified, the existing stream closes.
After a committed SSE response, failures are handled through stream closure or tracking availability fields.
They cannot replace the existing HTTP response with a new JSON error status.

The response includes `Cache-Control: no-store, no-transform` and `X-Accel-Buffering: no`. Configure deployment
proxies to forward SSE frames promptly and allow responses to remain open. These headers alone do not verify the
deployed proxy configuration. Test streaming through the public deployment URL.

Run `./mvnw -Dtest=DeliveryEtaTests,OrderTrackingTests test` with PostgreSQL and Redis running to check ETA,
authorization, assignment, movement, offline recovery, Redis failure, subscriber isolation, terminal events,
JWT expiry and the OpenAPI schema. The stream tests use a real HTTP connection. Run `./mvnw test` for the full suite.

## Order support and delay classification

`POST /api/support/ask` requires the owning customer's JWT. The request identifies the order and supplies a
question of 1 to 500 characters with at least one non-whitespace character. Ask where the order is or why it
is taking time. The customer identity comes from the validated JWT.

```json
{
  "order_id": "<order UUID>",
  "question": "Why is my order late?"
}
```

The cloud provider is Groq, using the configurable `openai/gpt-oss-20b` model hosted there. Groq publishes a
Free plan with quotas. Confirm the selected model's actual limits in your account's
[Limits page](https://console.groq.com/settings/limits). The published limits and model availability may change.
See [Groq's rate limits](https://console.groq.com/docs/rate-limits) and
[tool-calling documentation](https://console.groq.com/docs/tool-use/overview).

Create a key in the [Groq Console](https://console.groq.com/keys) using the Free plan. In your API terminal,
set it through the environment and start the application using the existing JWT signing key.

```bash
export GROQ_API_KEY='<your Groq API key>'
EVAL_ENABLED=true ./mvnw spring-boot:run
```

Keep the key out of source control. No OpenAI API key is used. The model's `openai/` prefix identifies the
hosted model, while requests go to Groq. Application startup and other endpoints work without a Groq key.
Support requests then return `503 SUPPORT_AI_NOT_CONFIGURED` until a key is configured and the API restarted.

Use the owning customer token and order ID in a second terminal.

```bash
curl -i -X POST http://localhost:8080/api/support/ask \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"order_id\":\"$ORDER_ID\",\"question\":\"Where is my order?\"}"
```

The successful JSON response has `answer`, `order`, `delay`, `tool_calls` and `tracking_url` fields. `order`
contains the stored `id`, `status`, `total`, payment confirmation, assignment and status-change time, plus
offer evidence and rider location availability. `observed_at` is the database observation time. Rider position
is read separately from Redis afterward, with its own timestamps. Terminal snapshots omit the rider ID and
live coordinates. `tracking_url` points to the existing SSE endpoint for location and delivery ETA updates.

The following example illustrates an observed classification while a prepared order has no rider assignment.

```json
{
  "reason": "RIDER_ASSIGNMENT_PENDING",
  "explanation": "The food is ready and is waiting for a rider assignment.",
  "age_in_status_seconds": 120,
  "lateness": "UNKNOWN"
}
```

The service checks order ownership before contacting Groq. The model receives the question and three function
definitions. It must request exactly one registered function with empty arguments. The application binds the
order and customer IDs itself. Model arguments cannot change identity, choose another order or supply SQL.

| Tool                   | Behavior                                                                                       |
|------------------------|------------------------------------------------------------------------------------------------|
| `get_order_status`     | Read an owned order and format its status, assignment and latest available rider position.     |
| `explain_order_delay`  | Read the same authorized facts and explain the observed stage, blocker and elapsed stage time. |
| `unsupported_question` | Return an explicit unsupported-question error for unrelated requests.                          |

There is one model request per support question. The application executes the selected read-only function,
reads fresh facts after the provider responds and formats the verified tool result directly as the answer.
It does not use the provider's free-form text as an order answer or send the tool result back for another
generated response. This keeps all returned order statuses, amounts and operational reasons tied to stored facts.
Only the question and function definitions are sent to Groq. The application does not automatically send order
IDs, customer IDs, coordinates or database rows to the provider. Question text supplied by the caller is sent.

| Stored evidence                                      | Operational reason              |
|------------------------------------------------------|---------------------------------|
| PLACED with no payment confirmation                  | `PAYMENT_PENDING`               |
| PLACED with payment confirmed                        | `RESTAURANT_ACCEPTANCE_PENDING` |
| ACCEPTED and not READY                               | `PREPARATION_PENDING`           |
| READY, unassigned, with an unexpired pending offer   | `RIDER_ACCEPTANCE_PENDING`      |
| READY and unassigned, with no live offer             | `RIDER_ASSIGNMENT_PENDING`      |
| READY and assigned                                   | `PICKUP_PENDING`                |
| PICKED_UP                                            | `DELIVERY_IN_PROGRESS`          |
| Active assignment with no fresh rider position       | `RIDER_LOCATION_STALE`          |
| Active assignment with an unavailable location store | `LOCATION_UNAVAILABLE`          |
| DELIVERED or CANCELLED                               | `COMPLETED` or `CANCELLED`      |

Each response includes a machine-readable reason for operations, and a structured application log records
the order ID, selected tool, reason, stage age and lateness value. Offline and unavailable location conditions
take precedence over pickup/delivery stage reasons. Terminal statuses take precedence over location conditions.

Orders have no promised delivery deadline. `age_in_status_seconds` measures time in the current status.
`lateness` remains UNKNOWN. The response does not infer traffic, restaurant overload or an absence of available
riders from elapsed time. Recorded expired offers can be reported as evidence of an earlier offer timeout.

| Failure                                             | HTTP status and error code                  |
|-----------------------------------------------------|---------------------------------------------|
| Invalid request                                     | `400 VALIDATION_ERROR` or `400 BAD_REQUEST` |
| Unsupported question                                | `400 SUPPORT_QUESTION_UNSUPPORTED`          |
| Missing, invalid or expired JWT                     | `401 UNAUTHORIZED`                          |
| Restaurant, rider or admin role                     | `403 FORBIDDEN`                             |
| Missing order or another customer's order           | `404 NOT_FOUND`                             |
| Missing, malformed, unknown or excessive tool calls | `502 SUPPORT_AI_INVALID_RESPONSE`           |
| Missing provider key                                | `503 SUPPORT_AI_NOT_CONFIGURED`             |
| Provider quota exhausted                            | `503 SUPPORT_AI_RATE_LIMITED`               |
| Provider unavailable                                | `503 SUPPORT_AI_UNAVAILABLE`                |
| Provider timeout                                    | `504 SUPPORT_AI_TIMEOUT`                    |

Errors use the existing JSON envelope and request ID. Provider bodies and credentials are excluded from errors.
Requests have a 10-second provider timeout by default, and automatic retries are disabled. Quota exhaustion
does not produce a fabricated successful answer. The Free plan is a demo allowance, so confirm remaining quota
before the evaluator run. The application does not automatically upgrade to a paid plan.

The configuration is under `app.support.ai`. Set `GROQ_API_KEY` for the key, `SUPPORT_AI_MODEL` for a compatible
tool-capable model, and `SUPPORT_AI_ENDPOINT` for the full provider URL. Endpoint overrides are server-side
configuration and are used by tests to target the local provider simulation.

Run `./mvnw -Dtest=DelayClassifierTests,GroqToolClientTests,SupportEndpointTests test` for the support checks,
or `./mvnw test` for the full suite. These tests use a local HTTP provider simulation with dummy credentials.
Integration checks use real PostgreSQL and Redis with isolated fixtures. They consume no cloud API quota.
After setting a real key, manually check both supported questions against the live deployment.

## API simulator

G2 uses Python 3.10 or newer and its standard library. No `pip` packages or additional Maven dependencies are needed.
Run commands from the repository root. The default run provisions 100 riders with capacity 2, 10 restaurants and
20 customers, then creates, pays for and delivers 200 orders through the HTTP APIs.

Start the dependencies and API in one terminal, using the development signing key from Local setup:

```bash
docker compose up -d --wait postgres redis
export PAYMENT_WEBHOOK_SECRET='whsec_aiopen_r2_test'
EVAL_ENABLED=true DISPATCH_WORKER_ENABLED=true ./mvnw spring-boot:run
```

After the API starts, run the simulator in another terminal:

```bash
export PAYMENT_WEBHOOK_SECRET='whsec_aiopen_r2_test'
python3 scripts/simulate.py \
  --base-url http://localhost:8080 \
  --orders 200 \
  --riders 100 \
  --capacity 2
```

The webhook secret must match the API configuration. Actor JWTs come from `POST /api/eval/actors`; keep the
application signing key stable throughout the run. An unavailable evaluator hook or disabled dispatch worker prevents
a successful run. This simulation makes no AI provider calls.

Each order follows this sequence:

1. Create an order with its customer's JWT and a unique `Idempotency-Key`.
2. Send a signed payment webhook, signing exactly the JSON bytes transmitted.
3. Use its restaurant's JWT to transition `PLACED → ACCEPTED → READY`.
4. Let the server's queue worker create rider offers. Poll the rider offers API approximately once per second and
   accept offers with the recipient rider's JWT.
5. Move the assigned rider toward pickup, then its delivery destination, sending location pings approximately every
   five seconds. Use that rider's JWT for `PICKED_UP` and `DELIVERED`.
6. Read every order through its customer's `GET /api/orders/{id}` and verify the final status, amount and assigned
   rider.

The client uses three bounded worker pools for order creation, rider actions and GPS writes. Each pool defaults to
16 threads. The main loop submits finite tasks, so riders do not occupy a worker while waiting for another polling
interval. A lock protects shared observations. The simulator attempts all offers for its own orders and checks the
successful responses for rider capacity and duplicate assignment. Expected expired, closed, offline and capacity
conflicts are counted. Other API errors fail the run. Offers for other runs are counted and left untouched.

The evaluator seeds all restaurants at the same origin. Riders start within 80 metres of that origin and deliveries
are 120–240 metres away. Movement uses straight lines at 10 metres per second and stops at pickup and delivery points.
Idle riders also move, so success requires changed coordinates from all 100 riders. Route selection here belongs to
the simulator; it does not add backend route planning. The default random seed is 7.

Progress is printed every five seconds. The final report is written to `target/simulator-report.json`, which is
ignored by Git. It contains counts, HTTP response totals, observed maximum rider load, ping gaps and a 95th percentile
READY-request-to-offer-acceptance time. This latency includes the READY HTTP request, client polling and acceptance.
It is not a measurement of worker execution alone. JWTs and the webhook secret are excluded from the report.

A successful default run has `success=true`, all seven order phase counts equal to 200, `moving_riders=100`, at least
200 location pings, `max_active_per_rider` no greater than 2 and both violation counters equal to zero. Exit code 0
requires final GET verification too. API failures, observed invariant violations, interruption or the default
180-second deadline produce a nonzero exit. POST requests are not retried automatically after ambiguous failures.

Useful options:

| Option                         | Default                        | Purpose                                         |
|--------------------------------|--------------------------------|-------------------------------------------------|
| `--base-url`                   | `http://localhost:8080`        | API address, including an optional path prefix. |
| `--orders`, `--riders`         | `200`, `100`                   | Workload sizes.                                 |
| `--restaurants`, `--customers` | `10`, `20`                     | Actor counts.                                   |
| `--capacity`                   | `2`                            | Capacity requested from the evaluator hook.     |
| `--workers`                    | `16`                           | Maximum threads in each of the three pools.     |
| `--lat`, `--lng`               | `28.6139`, `77.2090`           | Shared restaurant origin.                       |
| `--speed-mps`                  | `10`                           | Synthetic movement speed.                       |
| `--timeout-seconds`            | `180`                          | Overall run deadline, including final reads.    |
| `--http-timeout`               | `5`                            | Timeout applied to HTTP network operations.     |
| `--seed`                       | `7`                            | Repeatable delivery coordinates.                |
| `--report`                     | `target/simulator-report.json` | JSON output path.                               |

Use a dedicated test instance for manual runs. Created actors, orders and payment events remain in that instance,
including after failure or interruption. Repeated runs create new data. No deletion endpoint is required. Existing
live offers may affect a shared instance even though the simulator only accepts offers for its own orders.

Run the fast Python checks:

```bash
python3 -m unittest discover -s scripts -p 'test_simulator.py' -v
```

Run the full 200-order/100-rider HTTP integration test:

```bash
./mvnw -Dsimulator.integration=true -Dtest=SimulatorApiTests test
```

This opt-in test requires PostgreSQL, Redis, Python and the normal test JWT environment. It starts Spring Boot on a
random port with its own database schema and Redis key prefix, launches the same Python simulator, then checks the
report and persisted outcomes. Its temporary actors and orders are removed by the existing test fixture. Child
process logs and reports go to `target/g2-api-*.log` and `target/g2-api-*.json`. Regular `./mvnw test` skips this longer
test unless `-Dsimulator.integration=true` is supplied.

This is a repeatable API workload for G2. It drives location and status changes that tracking can expose, but does
not subscribe to SSE or establish production throughput and latency guarantees.

## Render Free deployment with Aiven

API base URL: `https://tomato-l1vj.onrender.com`

Interactive API documentation: `/docs`. OpenAPI JSON: `/v3/api-docs`.
The API root requires authentication; a 401 from `/` does not indicate a failed deployment.

The web service runs the existing API, PostgreSQL-backed dispatch worker and SSE gateway in one Docker
container. Aiven Free PostgreSQL stores durable application data and queued dispatch jobs. Aiven Free Valkey
provides the existing Redis GEO/location store. No additional Maven dependency is needed for deployment.

### Deployment configuration

1. Connect this repository to a Render **Web Service**, select Docker and the **Free** instance type.
2. Select the branch containing the root `Dockerfile`; leave Root Directory and Docker Command empty.
3. Set Health Check Path to `/v3/api-docs`.
4. Add a Render Secret File named `aiven-pg-ca.pem`, containing the full downloaded Aiven PostgreSQL CA PEM.
   It is mounted at `/etc/secrets/aiven-pg-ca.pem`; the Docker application runs as user 10001/group 1000
   so it can read Render's runtime secret file.
5. Set the following environment variables in Render and deploy:

| Variable                         | Value                                                                                               |
|----------------------------------|-----------------------------------------------------------------------------------------------------|
| `SPRING_PROFILES_ACTIVE`         | `render`                                                                                            |
| `DB_URL`                         | `jdbc:postgresql://HOST:PORT/DATABASE?sslmode=verify-full&sslrootcert=/etc/secrets/aiven-pg-ca.pem` |
| `DB_USER`                        | Aiven PostgreSQL username                                                                           |
| `DB_PASSWORD`                    | Aiven PostgreSQL password                                                                           |
| `REDIS_URL`                      | Aiven Valkey URI with the `rediss://` scheme; preserve credentials and URI escaping                 |
| `JWT_SECRET_BASE64`              | Stable Base64 signing key containing at least 32 random bytes                                       |
| `EVAL_ENABLED`                   | `true` for evaluation                                                                               |
| `PAYMENT_WEBHOOK_SECRET`         | `whsec_aiopen_r2_test`                                                                              |
| `DISPATCH_WORKER_ENABLED`        | `true`                                                                                              |
| `RIDER_LOCATION_CLEANUP_ENABLED` | `true`                                                                                              |
| `ADMIN_BOOTSTRAP_ENABLED`        | `false`                                                                                             |
| `GROQ_API_KEY`                   | Working provider key                                                                                |
| `SUPPORT_AI_MODEL`               | Tested tool-capable model, e.g. `openai/gpt-oss-20b`                                                |

Use the actual Aiven host, port and database. Render supplies `PORT`; the `render` Spring profile binds the
server to it on `0.0.0.0`. That profile also enables Redis TLS and limits the SQL pool to five connections.
The image caps Java heap at 256 MB, leaving room for JVM/native memory within the Free container.
PostgreSQL uses CA and hostname verification. Aiven's current Valkey certificates use a public CA trusted
by the standard Java trust store. Credentials belong in Render settings, never in source control.

### Evaluation access and verification

With `EVAL_ENABLED=true`, obtain fresh customer, restaurant and rider tokens from `POST /api/eval/actors`
using the exact contract documented above. Use those Bearer tokens in `/docs` or API requests.
The evaluator hook provisions test actors and must be restricted or disabled after evaluation.

Run a small smoke test from a local checkout before the full simulator:

```bash
export PAYMENT_WEBHOOK_SECRET='whsec_aiopen_r2_test'
python3 scripts/simulate.py --base-url https://tomato-l1vj.onrender.com --orders 4 --riders 2
python3 scripts/simulate.py --base-url https://tomato-l1vj.onrender.com --orders 200 --riders 100
```

The simulator changes data in the target environment. It checks the order/payment/dispatch lifecycle;
also verify SSE events and both support questions against the deployed service. The submission-status section above
records actual cloud results and limitations. Local test results are not cloud benchmarks.

### Free hosting availability

Render Free can sleep after 15 minutes without inbound traffic and take about a minute to wake. Its 750
monthly instance hours are shared across the workspace; January has 744 hours, so keep only this one Free
web service running if it must cover the whole month. Track bandwidth/build usage as well.
An optional external uptime monitor can check `/v3/api-docs` every five minutes and notify you of failures.
Monitoring does not guarantee availability or evaluation throughput. Review Render and Aiven notices through
31 January 2027. The databases here use Aiven's explicitly Free plans, rather than trial-funded paid plans.

References: [Render Free limits](https://render.com/docs/free),
[Render Docker secrets](https://render.com/docs/docker-secrets),
[Aiven Valkey TLS](https://aiven.io/docs/products/valkey/howto/manage-ssl-connectivity).

## Admin provisioning

In a private operator terminal with the same database and signing-key environment, create an admin and obtain its JWT:

```bash
./mvnw spring-boot:run \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none --app.admin-bootstrap.enabled=true"
```

The command prints `ADMIN_ID` and `ADMIN_TOKEN`, then exits. Treat the printed token as a credential. To issue another
token for an existing admin, append `--admin-id=<saved-admin-UUID>` inside the argument string. An existing non-admin
actor cannot be promoted through this command. Omitting the ID creates a new admin.

`ADMIN_BOOTSTRAP_ENABLED` defaults to `false`. The command-line flag enables provisioning for that invocation. The
runner rejects HTTP server mode.

## Existing protected endpoints

| Endpoint                                        | Authorization                                                   |
|-------------------------------------------------|-----------------------------------------------------------------|
| `POST /api/orders`                              | CUSTOMER JWT and Idempotency-Key                                |
| `GET /api/orders/{id}`                          | Customer, order restaurant, assigned rider or admin             |
| `GET /api/orders/{id}/track`                    | Owning customer JWT, server-sent events                         |
| `POST /api/orders/{id}/status`                  | Role, order ownership or rider assignment, and legal transition |
| `POST /api/payments/webhook`                    | Provider HMAC signature and timestamp; no JWT                   |
| `POST /api/riders/{id}/location`                | RIDER JWT matching the path ID                                  |
| `GET /api/riders/{id}/location`                 | The rider itself or an admin                                    |
| `GET /api/riders/{id}/offers`                   | RIDER JWT matching the path ID                                  |
| `POST /api/riders/{id}/offers/{offerId}/accept` | Matching rider, owned live offer and fresh location             |
| `POST /api/support/ask`                         | Owning customer JWT, question and order ID                      |
| `GET /api/auth/me`                              | Any valid actor JWT                                             |
| `GET /api/actors/{actorId}`                     | The actor itself or an admin                                    |

Errors use the same envelope, including validation field details and a request ID:

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Request validation failed",
    "fields": [
      {
        "field": "riders",
        "message": "must be greater than or equal to 0"
      }
    ],
    "request_id": "<UUID>"
  }
}
```

The response also carries `X-Request-Id`.
