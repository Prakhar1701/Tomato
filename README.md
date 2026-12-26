# Tomato Live

Spring Boot backend for order dispatch and live tracking, built incrementally against the assignment contract.

## Current implementation

- Java 25, Spring Boot 4.2.1, Maven, PostgreSQL and Flyway.
- Customer, restaurant, rider and admin actor identities.
- JWT issuance and verification, role checks and actor ownership checks.
- Request validation and consistent JSON errors.
- Flag-controlled evaluator actor provisioning, with rider capacity and initial coordinates persisted.
- Operator-only admin provisioning command.
- Customer order creation with PostgreSQL-enforced idempotency.
- Order retrieval scoped to the customer, restaurant or admin role.
- Legal order transitions, role-specific cancellation and durable READY dispatch jobs.
- Signed payment webhooks with timestamp checks, durable event deduplication and amount validation.
- Rider location ingestion, Redis GEO radius searches and 60-second offline detection.
- OpenAPI JSON at `/v3/api-docs` and Swagger UI through `/docs`.

The asynchronous dispatch worker, customer tracking and AI support are subsequent milestones.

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
state. `GET /api/orders/{id}` returns the current stored state. The order starts at `PLACED`; payment
confirmation is implemented below; the dispatch worker is a subsequent checkpoint.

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
| Rider                          | `403` until assignment support is implemented     |
| Missing or invalid JWT         | `401`                                             |

Customer and restaurant access is enforced in the database query, using both order ID and the caller's ownership ID. The
caller ID and role come from the validated JWT. Query parameters cannot change that identity or role. The service also
checks the supplied identity and role against the security context before querying.

A missing order and an order outside the permitted scope both return `NOT_FOUND` with the message `Order not found`.
This policy avoids confirming another customer's or restaurant's order exists. An invalid UUID returns `400`.

The GET response reports current state; a repeated POST continues to replay its original creation response. Internal
idempotency keys and request fingerprints are excluded from the GET response. Assigned-rider reads will be introduced
with dispatch in M4.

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

The M6 webhook writes payment confirmation after verifying its signature and amount. M4 will write assignments through
safe offer acceptance. New orders remain unpaid until the signed webhook succeeds; acceptance returns `PAYMENT_REQUIRED`
before that confirmation. Unassigned riders cannot perform delivery actions. Integration fixtures set these
prerequisites only in test code. The existing GET rider policy will be extended when assigned-rider reads are introduced
in M4.

`status_changed_at` records actual transitions and is preserved on no-op retries. The assigned rider association is
retained for delivery history; future capacity accounting must count active work rather than every historical
assignment.

### Durable dispatch handoff

A new transition to READY stores one row in `dispatch_jobs` in the same PostgreSQL transaction as the order change.
`DispatchQueue.enqueue` requires an existing transaction. A queue write failure rolls back the order update, timestamp
and job together. The order ID is the queue row's primary key, preventing duplicate READY jobs.

This is the queue producer; the M4 worker will consume pending rows with `processed_at IS NULL`. The partial pending-job
index supports that scan. No rider matching runs in the HTTP request.

An order may be cancelled after its READY job is stored. A pending job does not prove that an order is still
dispatchable: the worker must lock/recheck order state before making offers and skip cancelled orders. M4 will also add
cancellation handling for active offers and capacity reservations.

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
creates the durable dispatch job consumed in M4.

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
fresh ping is at least 60 seconds old. Customers will use order-scoped tracking in M5 rather than this rider endpoint.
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
The result contains online riders; M4 must check and reserve capacity in PostgreSQL before offering/assigning work.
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

| Endpoint                         | Authorization                                                   |
|----------------------------------|-----------------------------------------------------------------|
| `POST /api/orders`               | CUSTOMER JWT and Idempotency-Key                                |
| `GET /api/orders/{id}`           | Owning customer, order restaurant or admin                      |
| `POST /api/orders/{id}/status`   | Role, order ownership or rider assignment, and legal transition |
| `POST /api/payments/webhook`     | Provider HMAC signature and timestamp; no JWT                   |
| `POST /api/riders/{id}/location` | RIDER JWT matching the path ID                                  |
| `GET /api/riders/{id}/location`  | The rider itself or an admin                                    |
| `GET /api/auth/me`               | Any valid actor JWT                                             |
| `GET /api/actors/{actorId}`      | The actor itself or an admin                                    |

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
