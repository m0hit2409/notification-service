# Multi-tenant Notification Service

A multi-tenant notification service (Spring Boot) supporting email/SMS/push/in-app sends,
tenant-defined templates with variable substitution, scheduled and immediate sends, per-tenant
rate limiting, retries with backoff, and full delivery/audit tracking (see
`Multi-tenant Notification Service.pdf` for the original requirements brief).

## Quick start

```bash
./mvnw clean compile     # build
./mvnw test               # unit + integration tests (56 tests)
./mvnw spring-boot:run    # run on :8080, H2 file DB at ./data/notifications
```

H2 console (dev inspection only): `http://localhost:8080/h2-console`, JDBC URL
`jdbc:h2:file:./data/notifications`, user `sa`, no password.

API docs (Swagger UI, auto-generated from the controllers via springdoc-openapi):
`http://localhost:8080/swagger-ui.html` — raw OpenAPI spec at `http://localhost:8080/v3/api-docs`
(JSON) or `http://localhost:8080/v3/api-docs.yaml` (YAML). The docs pages themselves are public,
but every endpoint they describe still requires HTTP Basic — click **Authorize** in the UI and
use one of the seeded accounts below before trying a request.

A static snapshot of that same spec is checked into the repo as
[`openapi.json`](openapi.json) / [`openapi.yaml`](openapi.yaml), for anyone who wants to import
it into Postman/Insomnia or generate a client without running the app. It's generated, not
hand-written, so it can drift from the live spec if controllers change after a regen — to
refresh it, with the app running:

```bash
curl -s http://localhost:8080/v3/api-docs | python3 -m json.tool > openapi.json
curl -s http://localhost:8080/v3/api-docs.yaml > openapi.yaml
```

**Seeded accounts** (created on first startup by `SeedDataRunner`):

| Role | Username | Password | Tenant |
|---|---|---|---|
| Platform admin | `platformadmin` | `platformadmin123` | — |
| Tenant admin | `acmeadmin` | `acmeadmin123` | "Acme Corp" |

Auth is HTTP Basic. Example:

```bash
curl -u acmeadmin:acmeadmin123 http://localhost:8080/api/v1/templates
```

## What's implemented

- **Multi-channel sends**: email, SMS, push, in-app — via a pluggable `ChannelSender` per
  channel. Channels are **mocked** (no real provider integration — see Assumptions below), with
  deterministic failure markers (`failtransient@...`, `failpermanent@...` anywhere in the
  recipient) plus a configurable random transient-failure rate, so retry/backoff is actually
  exercisable.
- **Tenant-defined templates** with `{{variable}}` substitution, extracted and validated at
  send time.
- **Immediate and scheduled sends**, plus bulk send (one template, many recipients, partial
  success — bad recipients are rejected individually, good ones still go out).
- **Per-tenant, per-channel rate limiting** (token bucket), with a platform-admin-set ceiling
  the tenant's own configuration can't exceed.
- **Retries with exponential backoff + jitter** on transient failures; permanent failures fail
  immediately with no retry; exhausted retries land in `DEAD_LETTER`.
- **Bounded worker pool** (`ThreadPoolTaskExecutor`) dispatching concurrently, fed by a
  DB-backed job queue polled on a fixed interval.
- **Per-tenant fairness**: each poll cycle caps how many jobs it takes per tenant
  (round-robin-by-tenant), so one tenant's backlog can't starve another's.
- **No duplicate delivery on retry**: an atomic CAS claim (`UPDATE ... WHERE id=? AND
  version=?`) guarantees exactly one worker ever processes a given attempt.
- **Full audit trail**: every channel-send attempt (`DeliveryAttempt`) and every status
  transition (`NotificationStatusEvent`) is persisted, in the same transaction as the change
  that caused it.
- **RBAC**: `PLATFORM_ADMIN` (tenants, global rate-limit ceilings) and `TENANT_ADMIN`
  (templates, channel config, sends, reports) — enforced via Spring Security + tenant-scoped
  service methods that never trust a client-supplied tenant id.
- **Delivery tracking**: paginated/filterable notification list, per-notification detail
  (attempt + status-event history), and an aggregate summary report (counts by channel × status).

## Architecture

Single Spring Boot process (the brief excludes distributed systems/microservices). The
dispatch engine is a DB-backed job table polled by an in-JVM scheduler, feeding a bounded thread
pool — the database is simultaneously the job queue, the durability mechanism, and the audit
trail's anchor.

### System architecture

How every layer connects, end to end — request path on the right, background dispatch engine
on the left, both meeting at the database:

```mermaid
flowchart TB
    Client(["API Client (HTTP Basic)"])

    subgraph SEC["Security"]
        Filter["Spring Security<br/>@PreAuthorize per role"]
        Principal["AppUserPrincipal<br/>tenantId + role"]
        Filter --> Principal
    end

    subgraph API["REST Controllers"]
        PlatformAPI["Platform admin APIs<br/>Tenant / Admins / LimitCeiling"]
        TenantAPI["Tenant admin APIs<br/>Template / Channel / RateLimit /<br/>Notification / Reports"]
    end

    subgraph SVC["Service Layer"]
        TenantSvc["TenantService<br/>UserService"]
        TemplateSvc["TemplateService<br/>+ TemplateRenderer"]
        ChannelSvc["ChannelConfigService"]
        RateSvc["RateLimitService"]
        NotifSvc["NotificationService<br/>validators + factory"]
        ReportSvc["DeliveryReportService"]
    end

    DB[("H2 Database")]

    subgraph ENGINE["Dispatch Engine — background, @Scheduled"]
        Poller["NotificationPoller ~500ms<br/>+ JobSelectionStrategy"]
        Limiter["TokenBucketRateLimiter"]
        Pool["ThreadPoolTaskExecutor<br/>(bounded pool)"]
        Worker["DispatchWorker"]
        RetryLogic["BackoffStrategy<br/>+ RetryDecision"]
        Sweeper["StuckJobSweeper"]

        Poller --> Limiter --> Pool --> Worker
        Worker --> RetryLogic
    end

    subgraph CHAN["Mock Channel Senders"]
        Registry["ChannelSenderRegistry"]
        Email["Email"]
        Sms["SMS"]
        Push["Push"]
        InApp["In-App"]
        Registry --> Email & Sms & Push & InApp
    end

    Publisher["ApplicationEventPublisher"]
    Listener["StatusEventAuditListener"]

    Client --> Filter
    Principal --> PlatformAPI & TenantAPI
    API --> SVC

    SVC --> DB
    NotifSvc -->|"send(): INSERT,<br/>status=PENDING"| DB

    DB -->|"selectDueJobs()<br/>fair, round-robin-by-tenant"| Poller
    Limiter -.effective limit.-> RateSvc
    Poller -->|"CAS claim:<br/>UPDATE ... WHERE version=?"| DB

    Worker -.renders via.-> TemplateSvc
    Worker --> Registry
    Worker -->|"DeliveryAttempt +<br/>status update"| DB
    Worker --> Publisher
    Sweeper -->|"recover stalled rows"| DB
    Sweeper --> Publisher

    Publisher --> Listener
    Listener -->|"NotificationStatusEvent<br/>(same transaction)"| DB
```

Read it as two halves meeting in the middle: everything on the right is a normal
request/response path (controller → service → database); everything on the left runs on its
own schedule regardless of HTTP traffic, picking up rows the request path left behind and
working them through to a terminal state, channel send, and audit trail.

### Dispatch loop in detail

```
NotificationPoller (@Scheduled, every 500ms)
  -> JobSelectionStrategy.selectDueJobs()      fair, round-robin-by-tenant query
  -> RateLimiter.tryAcquire()                  per tenant+channel token bucket, checked pre-claim
  -> NotificationRepository.claim()            atomic CAS: UPDATE ... WHERE id=? AND version=?
  -> ThreadPoolTaskExecutor.execute()
       -> DispatchWorker.process()
            -> TemplateRenderer.render()
            -> ChannelSenderRegistry.resolve(channel).send()
            -> DeliveryAttempt persisted
            -> Notification.transitionTo(next)  rich-enum state machine, raises a domain event
            -> StatusEventAuditListener          same-transaction, writes NotificationStatusEvent
```

Full design detail — class diagrams, DB schema, sequence diagrams, API contracts — is in
[`dev-notes/development-plan.md`](dev-notes/development-plan.md), the plan reviewed and approved
before implementation started.

### Design patterns

Every pattern below was verified by reading the actual implementation, not just claimed — file
links go straight to the source.

| Pattern | Interface | Implementations | Used by |
|---|---|---|---|
| Strategy | [`ChannelSender`](src/main/java/com/example/notifications/channel/ChannelSender.java) | `EmailChannelSender`, `SmsChannelSender`, `PushChannelSender`, `InAppChannelSender` | `ChannelSenderRegistry` |
| Strategy | [`BackoffStrategy`](src/main/java/com/example/notifications/dispatch/BackoffStrategy.java) | `ExponentialBackoffWithJitter` | `DispatchWorker` (schedules retries) |
| Strategy | [`JobSelectionStrategy`](src/main/java/com/example/notifications/dispatch/JobSelectionStrategy.java) | `RoundRobinByTenantSelection` | `NotificationPoller` (fair batch selection) |
| Strategy | [`RateLimiter`](src/main/java/com/example/notifications/ratelimit/RateLimiter.java) | `TokenBucketRateLimiter` | `NotificationPoller` (pre-claim throttle check) |
| Strategy | [`TemplateRenderer`](src/main/java/com/example/notifications/template/TemplateRenderer.java) | `SimpleVariableTemplateRenderer` | `DispatchWorker` (`{{variable}}` substitution) |
| Registry (companion to Strategy) | [`ChannelSenderRegistry`](src/main/java/com/example/notifications/channel/ChannelSenderRegistry.java) | — | Spring auto-injects `List<ChannelSender>` into a `Channel → sender` map; `resolve()` throws `UnsupportedChannelException` for unregistered channels |
| Template Method | [`AbstractMockChannelSender`](src/main/java/com/example/notifications/channel/AbstractMockChannelSender.java) | the 4 channel senders above | `send()` is `final` — shared failure-marker + random-failure logic; subclasses only override `simulateLatency()` |
| Chain of Responsibility | [`NotificationValidator`](src/main/java/com/example/notifications/notification/NotificationValidator.java) | `RequiredVariablesPresentValidator` (`@Order(1)`), `RecipientFormatValidator` (`@Order(2)`) | `NotificationService` runs Spring's ordered `List<NotificationValidator>` on every send |
| State (table-driven) | [`NotificationStatus`](src/main/java/com/example/notifications/notification/NotificationStatus.java) | — | central `EnumMap` transition table (`canTransitionTo`) is the single source of truth for legal moves; `Notification.transitionTo()` is the only place status ever changes |
| Observer | `ApplicationEventPublisher` / `@EventListener` | — | **two independent uses**, see below |
| Factory | [`NotificationFactory`](src/main/java/com/example/notifications/notification/NotificationFactory.java) | — | `fromSingleRequest()` / `fromBulkRequest()` centralize idempotency-key generation and defaulting |
| Repository | Spring Data JPA | 9 repositories (`TenantRepository`, `NotificationRepository`, ...) | framework-provided, used throughout |

The two Observer wirings solve different problems, which is why both exist rather than one
generic event bus being stretched to cover both:

1. **Audit trail** — `NotificationStatusChangedEvent`, published by `NotificationService`
   (cancel), `DispatchWorker` (every dispatch attempt), and `StuckJobSweeper` (recovery) →
   consumed by [`StatusEventAuditListener`](src/main/java/com/example/notifications/delivery/StatusEventAuditListener.java)
   — a **synchronous** `@EventListener` so the audit row commits in the same transaction as the
   status change, not `@TransactionalEventListener(AFTER_COMMIT)`.
2. **Rate-limit cache invalidation** — `RateLimitConfigChangedEvent`, published by
   `RateLimitService` whenever a tenant limit or platform ceiling changes → consumed by
   `TokenBucketRateLimiter`'s own `@EventListener` to evict its cached bucket. This exists
   specifically to avoid a circular constructor dependency between the two beans (the limiter
   already depends on the service to resolve limits on a cache miss).

**Deliberately not used, and verified absent from the code:**
- **Decorator** — considered for wrapping `ChannelSender` with rate limiting, rejected: the
  throttle check has to happen *before* a row is claimed, not at send-time, so it's a plain
  `RateLimiter.tryAcquire()` call in `NotificationPoller` instead of a wrapper around the sender.
- **Builder** — considered for `Notification` construction, rejected in favor of Factory: only
  two construction paths exist (single/bulk) with fixed defaulting rules, so a fluent builder
  would add ceremony without earning it.

Full reasoning for every choice above — including these two rejections — is in
[`DECISIONS.md`](DECISIONS.md), which also covers every other architectural choice (concurrency
model, locking strategy, data modeling) with the alternatives that were weighed.

## API overview

All endpoints under `/api/v1`, HTTP Basic auth, JSON. Interactive docs (request/response schemas,
try-it-out) are at `/swagger-ui.html` — see Quick start above.

**Platform admin**: `POST/GET /tenants`, `GET/PATCH /tenants/{id}`,
`POST /tenants/{id}/admins`, `GET/PUT /tenants/{id}/limit-ceiling`.

**Tenant admin** (scoped to the caller's own tenant — never a client-supplied id):
`POST/GET/PUT/DELETE /templates`, `GET/PUT /channels/{channel}`,
`GET/PUT /rate-limits/{channel}`, `POST /notifications` (+ `/bulk`, `/{id}/cancel`),
`GET /notifications` (filter by status/channel/date, paginated), `GET /notifications/{id}`
(detail with attempt + status-event history), `GET /reports/summary`.

## Testing

56 tests, all passing from a clean build (`./mvnw clean test`):

- **Unit** (no Spring context): state-machine transition table (exhaustive legal/illegal
  pairs), template variable substitution, exponential backoff curve, retry decision logic,
  token bucket, channel sender registry.
- **Integration** (`@SpringBootTest` + `MockMvc` + H2): RBAC/tenant isolation, template CRUD,
  send → dispatch → `SENT` (via Awaitility, not fixed sleeps), validation rejections,
  idempotency replay **including a genuine concurrent race** (8 parallel requests with the same
  key → exactly one row), bulk partial-success, disabled-channel guard, cancel +
  illegal-transition `409`, full retry-to-`DEAD_LETTER` cycle, rate-limit ceiling enforcement
  and burst throttling, per-tenant fairness under a noisy backlog, and the summary report.

Each integration test creates its own tenant/admin via the real API rather than relying on
shared seed data or transactional rollback — the dispatch engine runs on background threads
that need to see committed data, so per-test rollback isn't an option.

## Key assumptions

(Full list with reasoning in [`DECISIONS.md`](DECISIONS.md).)

- Channels are mocked, not real provider integrations.
- Only `TENANT_ADMIN` submits sends — no separate machine/API-key principal.
- H2 over SQLite/Postgres — real JDBC locking for the concurrent-dispatch story, zero external
  setup.
- Hibernate `ddl-auto=update`, no migrations — a deliberate, time-boxed simplification.
- Send requires an existing template — no ad-hoc raw content.
- One notification = one channel — no automatic multi-channel fan-out.
- Auth is HTTP Basic with seeded users (the brief excludes OAuth/SSO/MFA).

## Known limitations

- Single-process scope — in-memory rate-limiter state isn't multi-instance-safe.
- `Channel` is a closed enum, not a string-keyed plugin registry (a deliberate
  extensibility/type-safety tradeoff).
- No template version history.
- H2, not a production database.
- At-least-once (not exactly-once) delivery across a worker crash mid-send — a `StuckJobSweeper`
  recovers stalled rows, but a crash at the exact instant a provider call succeeded could in
  rare cases double-send to the channel (never double-write the DB row, which the CAS claim
  prevents).

## AI-assisted development

- [`CLAUDE.md`](CLAUDE.md) — working conventions used throughout the build.
- [`DECISIONS.md`](DECISIONS.md) — every meaningful decision, alternatives considered, and why.
- [`dev-notes/`](dev-notes/) — the approved HLD/LLD plan and other raw development artifacts.
- **Skills used**: `fewer-permission-prompts` (scanned prior session transcripts to build a
  permission allowlist for routine, safe commands during this build).
- The development followed the phased plan in `dev-notes/development-plan.md`: scaffold →
  tenant/RBAC → templates/channels → notification ingestion → dispatch engine → rate
  limits/reports/cancel → tests → docs, with a git commit at each phase boundary and every flow
  manually verified end-to-end (`curl`, and direct H2 queries for timing-sensitive behavior like
  backoff and the stuck-job sweeper) before the automated test suite was written.

## Project structure

```
com.example.notifications
 ├─ tenant        Tenant CRUD (platform admin)
 ├─ user          AppUser/Role, Spring Security principal, tenant-admin creation
 ├─ template      Template CRUD, {{variable}} extraction, TemplateRenderer
 ├─ channel       Channel enum, ChannelConfig, ChannelSender + 4 mock senders + Registry
 ├─ ratelimit     TenantRateLimit/TenantLimitCeiling, TokenBucketRateLimiter
 ├─ notification  Notification (state machine), send/bulk/cancel/list/detail, validators
 ├─ dispatch      NotificationPoller, DispatchWorker, BackoffStrategy, RetryDecision, sweeper
 ├─ delivery      DeliveryAttempt, NotificationStatusEvent, audit listener, summary report
 ├─ config        Security config, bounded executor config, seed data
 └─ common        Global exception handler, shared exceptions, domain events
```
