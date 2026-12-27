# Tomato: food delivery backend
Java 21, Spring Boot 4, Hibernate, MySQL 8, Redis 7, Razorpay SDK. One deployable.

## Run
Needs JDK 21, Maven 3.9+, Docker.

    docker compose up -d                 # MySQL + Redis
    EVAL_ENABLED=true mvn spring-boot:run
    # API docs: http://localhost:8080/docs

Everything in Docker instead: `docker compose --profile app up --build`

    mvn test                             # needs only Redis; uses in-memory H2
    python3 scripts/simulate.py          # 200 orders, 100 riders (needs EVAL_ENABLED=true)

To run tests on MySQL, use an empty throwaway database (tables are dropped):
`TEST_DB_URL=jdbc:mysql://localhost:3306/tomato TEST_DB_USER=tomato TEST_DB_PASSWORD=tomato mvn test`

Windows PowerShell: set variables first, e.g. `$env:EVAL_ENABLED="true"`.

## Environment variables
| Name | Default | Use |
|---|---|---|
| DB_URL, DB_USER, DB_PASSWORD | local, tomato, tomato | MySQL |
| REDIS_HOST, REDIS_PORT | localhost, 6379 | Redis |
| JWT_SECRET | dev value | **Set your own (32+ chars) when deploying** |
| WEBHOOK_SECRET | whsec_aiopen_r2_test | Payment webhook signature |
| EVAL_ENABLED | false | Enables POST /api/eval/actors (anyone can call it) |
| ADMIN_EMAIL, ADMIN_PASSWORD | none | Creates the admin at startup |
| RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET | none | Creates real Razorpay (test mode) orders |
| ANTHROPIC_API_KEY, ANTHROPIC_MODEL | none, claude-haiku-5-5 | LLM support answers |

## Flow
1. Register/login (or eval actors) to get a JWT. Send `Authorization: Bearer <token>`.
2. Customer: `POST /api/orders` with `Idempotency-Key` -> PLACED.
3. Payment provider: signed `POST /api/payments/webhook` -> paid.
4. Restaurant: `POST /api/orders/{id}/status` ACCEPTED, then READY.
5. READY puts the order id on a Redis queue. The worker offers it to the nearest free rider.
6. Rider: `GET /api/riders/{id}/offers`, then accept within 30 s, else the next rider is offered.
7. Rider: PICKED_UP, then DELIVERED. Riders ping `/location` every 5 s.
8. Customer watches `GET /api/orders/{id}/track` (SSE).

Order body:

    {"restaurant_id": 2, "items": [{"name": "Dosa", "qty": 2, "price": 120}], "location": {"lat": 12.97, "lng": 77.59}}

`total` may be sent instead of `items`; `location` is optional (defaults to the customer's address).
Prices come from the client because there is no menu module.

SSE event `update`: `{"order_id":1,"status":"READY","rider_id":5,"rider_location":{"lat":..,"lng":..},"eta_seconds":420}`

    curl -N -H "Authorization: Bearer $TOKEN" localhost:8080/api/orders/1/track

## Architecture

    Client -> Controllers -> Services -> MySQL (orders, offers, users: source of truth)
                  |                  \-> Redis (rider positions, dispatch queue, rate limit)
                  \-> TrackingService --SSE--> customer
    DispatchWorker (background) <- Redis queue  -> DispatchService -> offers

* **No double assignment:** dispatch and accept lock the order row, then the rider row (`SELECT ... FOR UPDATE`),
  with READ COMMITTED isolation. Open offers count toward capacity.
* **No lost orders:** every second the worker re-queues READY orders that have no rider and no open offer.
* **Offline riders:** no ping for 60 s removes them from Redis.
* **Cancel rules:** customer while PLACED; restaurant while PLACED/ACCEPTED; admin any time before PICKED_UP.
* **Payment:** ACCEPTED is refused until the webhook marks the order paid. Signatures older than 5 minutes are refused.
* **AI support:** the model reads orders only through the `get_order` tool, which checks ownership. Without a key,
  a rule-based answer is used. `GET /api/support/delays` (admin) lists late orders with a reason.
* **Errors:** always `{"error":{"code":"...","message":"..."}}`.

## Files
| File | Purpose |
|---|---|
| pom.xml | Dependencies and build |
| docker-compose.yml, Dockerfile, .gitignore | Local services, deploy image, ignored files |
| scripts/simulate.py | Load simulator |
| resources/application.yml | All settings |
| TomatoApplication | Start point, OpenAPI setup |
| **common/** ApiException | Error with HTTP status and code |
| ErrorHandler | Turns every error into one JSON format |
| Geo | Lat/lng and distance |
| RateLimiter | Limits login, register and AI calls per IP |
| **auth/** User, UserRepository, Role | Users table and roles |
| AuthUser | The logged-in caller and permission checks |
| AuthController | Register, login, create admin |
| JwtService | Create and read tokens |
| SecurityConfig | Which URLs need login, JWT filter |
| **order/** Order, OrderRepository | Orders table and queries |
| OrderStatus | State machine: legal moves and who can make them |
| OrderService | Create (idempotent), read, change status |
| OrderController | Order and tracking endpoints |
| **rider/** RiderLocations | Positions in Redis GEO, offline cleanup |
| RiderController | Location, offers, accept |
| **dispatch/** Offer, OfferRepository | Offers table and queries |
| DispatchQueue | Redis list used as the queue |
| DispatchWorker | Background consumer, offer expiry, retry |
| DispatchService | Picks a rider, handles accept, race safety |
| **tracking/** TrackingService | SSE subscribers and ETA |
| **payment/** PaymentController | Webhook signature and parsing |
| PaymentService | Marks paid exactly once |
| RazorpayGateway | Razorpay SDK: create order, verify HMAC |
| WebhookEvent, WebhookEventRepository | Handled event ids |
| **support/** SupportController | Ask and delay report endpoints |
| SupportService | Tool-calling LLM with fallback |
| DelayReason | Rules that classify delays |
| **eval/** EvalController | Test hook for the graders |
| **test/** TestSupport | Starts the app and HTTP helpers |
| ApiTest | Auth, idempotency, states, payment, dispatch, SSE, support |
| DispatchRaceTest | Parallel creation, dispatch and accept |

## Limits
* Batching: a rider with capacity 2 can hold 2 orders, but there is no route optimisation. No surge-aware assignment.
* ETA uses straight-line distance at 18 km/h plus 15 minutes preparation; no maps or traffic.
* The webhook follows the mock-provider format in the brief, not Razorpay's own webhook format.
* SSE subscribers are kept in memory; with several instances updates arrive by the 3 s heartbeat.
* `ddl-auto: update` creates tables. Use Flyway before real production.
