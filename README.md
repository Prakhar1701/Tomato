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
- OpenAPI JSON at `/v3/api-docs` and Swagger UI through `/docs`.

Order status transitions, payments, live location ingestion, asynchronous dispatch, tracking and AI
support are subsequent milestones.

## Local setup

Requirements: JDK 25, Docker with Compose, and OpenSSL for generating a development signing key. Run the commands from
the repository root.

Generate a development key once in your terminal:

```bash
export JWT_SECRET_BASE64="$(openssl rand -base64 32)"
```

Reuse the same signing key when provisioning tokens and running the API. Generating another key invalidates previously
issued tokens. Supply the key through environment configuration; do not commit it.

Start PostgreSQL and run the tests:

```bash
docker compose up -d --wait postgres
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
one, and latitude and longitude must be valid geographic coordinates. Initial rider coordinates are seed data; live ping
ingestion is a later milestone.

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
processing, status transitions and dispatch are subsequent checkpoints.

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

| Endpoint                    | Authorization                              |
|-----------------------------|--------------------------------------------|
| `POST /api/orders`          | CUSTOMER JWT and Idempotency-Key           |
| `GET /api/orders/{id}`      | Owning customer, order restaurant or admin |
| `GET /api/auth/me`          | Any valid actor JWT                        |
| `GET /api/actors/{actorId}` | The actor itself or an admin               |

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
