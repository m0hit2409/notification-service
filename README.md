# Multi-tenant Notification Service

A multi-tenant notification service (Spring Boot) supporting email/SMS/push/in-app sends,
tenant-defined templates with variable substitution, scheduled and immediate sends, per-tenant
rate limiting, retries with backoff, and full delivery/audit tracking — built as a 48-hour
take-home assignment (see `Multi-tenant Notification Service.pdf`).

## Quick start

```bash
./mvnw clean compile     # build
./mvnw test               # unit + integration tests (56 tests)
./mvnw spring-boot:run    # run on :8080, H2 file DB at ./data/notifications
```

H2 console (dev inspection only): `http://localhost:8080/h2-console`, JDBC URL
`jdbc:h2:file:./data/notifications`, user `sa`, no password.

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

| Pattern | Where | Why |
|---|---|---|
| Strategy | `ChannelSender`, `BackoffStrategy`, `RateLimiter`, `JobSelectionStrategy`, `TemplateRenderer` | swap the algorithm without touching the caller |
| Template Method | `AbstractMockChannelSender` | shared failure-injection logic across all 4 mock senders |
| Chain of Responsibility | `NotificationValidator` | new per-recipient send-time rules are additive |
| Observer | `ApplicationEventPublisher` + `NotificationStatusChangedEvent` | decouples "status changed" from "write the audit row" |
| State | `NotificationStatus` rich enum (`canTransitionTo`) | one place owns legal state transitions |
| Factory | `NotificationFactory` | centralizes defaulting for single vs. bulk creation |
| Repository | Spring Data JPA | — |

Each entry — including where Decorator was considered and rejected for rate limiting, and why
— is explained in depth in [`DECISIONS.md`](DECISIONS.md), which also covers every other
architectural choice (concurrency model, locking strategy, data modeling) with the alternatives
that were weighed.

## API overview

All endpoints under `/api/v1`, HTTP Basic auth, JSON.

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
