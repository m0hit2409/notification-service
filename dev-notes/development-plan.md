# Multi-tenant Notification Service — Development Plan

## Context

48-hour Spring Boot take-home: multi-channel sends (email/SMS/push/in-app), tenant-defined
templates with variable substitution, scheduled + immediate sends, per-tenant rate limiting,
retries with backoff, delivery tracking/audit trail, bounded-worker-pool concurrency with
per-tenant fairness, dedup on retry. Scoping is intentionally on us — breadth/depth and the
AI-assisted workflow are both graded (README, CLAUDE.md, skills used, raw dev files are required
submission artifacts). The design must favor **extensibility** (new channels/retry
policies/rate-limit algorithms/fairness policies/validation rules addable without touching
existing code) with **deliberately named design patterns**.

Locked decisions (not to be re-litigated): mocked channels; only `TENANT_ADMIN` sends; DB-backed
job table polled in-JVM → bounded `ThreadPoolTaskExecutor`, no external broker; H2 database;
per tenant+channel token-bucket rate limits with a platform-set ceiling; bulk send supported;
hand-rolled `{{variable}}` template substitution; mock senders support deterministic +
probabilistic failure injection; delivery reports = list + summary; HTTP Basic auth with seeded
users. Environment: Java 26/Temurin 25 installed, no system Maven, `start.spring.io` reachable →
scaffold via Initializr + Maven wrapper, target Java 21 language level.

---

# Part A — High-Level Design

## Tech Stack

Spring Boot 3.x, Java 21, Maven + wrapper, Spring Web, Spring Data JPA, H2, Spring Security
(HTTP Basic + method security), Jakarta Validation, Spring Scheduling. No Lombok — plain
getters/setters and records, reviewable without IDE plugins. Hibernate `ddl-auto=update` from
entity annotations (no Flyway — time-boxed tradeoff, documented in README). JUnit 5 + Mockito +
AssertJ + Awaitility.

## Design Patterns & Extensibility

| Concern | Pattern | Extension point |
|---|---|---|
| New delivery channel | **Strategy** (`ChannelSender`) + **Registry** | Implement interface, `@Component` — auto-discovered, zero changes elsewhere |
| Shared mock-sender failure-injection logic | **Template Method** (`AbstractMockChannelSender`) | Subclass supplies `channel()` + cosmetic delay; shared `simulate()` skeleton stays untouched |
| New backoff scheme | **Strategy** (`BackoffStrategy`) | New impl, rewire the `@Bean` |
| New rate-limit algorithm | **Strategy** (`RateLimiter`) | New impl (token bucket is default) |
| Changing how fairness picks the next batch | **Strategy** (`JobSelectionStrategy`) | New impl (round-robin-by-tenant is default) |
| New validation rule on send | **Chain of Responsibility** (`NotificationValidator`, Spring `List<...>` in `@Order`) | New `@Component`, no change to `NotificationService` |
| Reacting to a status change | **Observer** (`ApplicationEventPublisher` + `NotificationStatusChangedEvent`) | New `@EventListener`, no change to `DispatchWorker` |
| Building jobs from single vs. bulk requests | **Factory** (`NotificationFactory`) | Centralizes defaulting so both call sites stay thin |
| Guarding illegal state transitions | **State** (rich `NotificationStatus` enum, `canTransitionTo`) | New status = one enum constant + its transition set |
| Data access | **Repository** (Spring Data JPA) | framework-provided |

**Deliberately not used:** Decorator around `ChannelSender` for rate limiting — the throttle has
to happen *before* a row is claimed/submitted (else a throttled job still occupies a worker
thread and an `IN_PROGRESS` row), so it lives in the poller against `RateLimiter` directly, not
wrapped around the sender.

**Acknowledged non-extensible point:** `Channel` is a closed enum, not a string-keyed registry —
adding a channel still means one new enum constant. Trades a little extensibility for
compile-time-checked exhaustive `switch`es on a set of values that changes rarely and
deliberately. Called out as a considered tradeoff.

## Package Layout

```
com.example.notifications
 ├─ config        SecurityConfig, DispatchExecutorConfig, SeedDataRunner
 ├─ tenant        Tenant, TenantLimitCeiling, controllers/services/repos
 ├─ user          AppUser, Role, UserDetailsServiceImpl, AuthenticatedUser
 ├─ template      Template, TemplateRenderer (+default impl), controllers/services/repos
 ├─ channel       ChannelConfig, ChannelSender, ChannelSenderRegistry, AbstractMockChannelSender + 4 mocks
 ├─ ratelimit     TenantRateLimit, RateLimiter (+TokenBucket impl), RateLimitService
 ├─ notification  Notification, NotificationStatus, NotificationValidator(s), NotificationFactory, controllers/services/repos
 ├─ dispatch      NotificationPoller, JobSelectionStrategy (+round-robin impl), DispatchWorker, BackoffStrategy (+exponential impl), RetryDecision, StuckJobSweeper
 ├─ delivery      DeliveryAttempt, NotificationStatusEvent, StatusEventAuditListener, report controller/service
 └─ common        GlobalExceptionHandler, ApiError, domain exceptions, NotificationStatusChangedEvent
```

## Build Phases (commit checkpoints)

0. Scaffold (Initializr: Web, Data JPA, H2, Security, Validation), package layout,
   `application.yml`, start `DECISIONS.md` (see Part C) as a living document updated whenever a
   real decision is made during the build, not written retroactively.
1. Tenant, AppUser/Role, security config, seed data, global exception handler.
2. Template + `TemplateRenderer`, ChannelConfig, `ChannelSender`/`ChannelSenderRegistry` + 4 mocks.
3. Notification ingestion: `NotificationFactory`, validator chain, single + bulk send APIs, idempotency.
4. Dispatch engine (protected phase — trim later phases first if time runs short): executor
   config, `JobSelectionStrategy`, `RateLimiter`, `DispatchWorker`, `BackoffStrategy`,
   `RetryDecision`, `StatusEventAuditListener`, `StuckJobSweeper`.
5. Rate-limit config APIs, delivery list/detail/summary reports, cancel endpoint.
6. Test hardening across all flows.
7. README.md, CLAUDE.md/AGENTS.md, finalize `DECISIONS.md`, retain raw dev files in-repo.

## Testing Strategy

- **Unit**: `TemplateRenderer`, `BackoffStrategy` impl, `TokenBucket`, `JobSelectionStrategy`
  query logic, `NotificationStatus.canTransitionTo` (every legal/illegal pair),
  `ChannelSenderRegistry` (unresolved channel throws), validator chain ordering.
- **Integration** (`@SpringBootTest` + `MockMvc`, H2): RBAC/tenant-isolation; template CRUD;
  end-to-end send → dispatch → `SENT` (Awaitility); retry flow (2 transient failures then
  success → 3 `DeliveryAttempt` rows + increasing backoff gaps); permanent failure → `FAILED` no
  retry; exhausted retries → `DEAD_LETTER`; idempotency-key replay → single row; rate-limit
  throttling; concurrent-dispatch safety (no overlapping `IN_PROGRESS` attempts); audit row
  count parity with status-change count.

## Known Limitations (→ README)

Single-process scope; in-memory rate-limiter/fairness state not multi-instance-safe; `Channel`
closed-enum tradeoff; no template version history; H2 not a production DB; at-least-once (not
exactly-once) delivery across a worker crash mid-send; HTTP Basic with seeded users only.

## Verification

- `./mvnw test` — full suite green.
- `./mvnw spring-boot:run`, then `curl` the golden path: seed login → create template → send →
  poll status until `SENT` → check attempt/report endpoints.
- Manual: forced transient-failure recipient marker → retry/backoff timestamps → `DEAD_LETTER`;
  bulk send across two tenants → eyeball fairness; rate-limit burst → throttled dispatch timing.

---

# Part B — Low-Level Design (LLD)

## B.1 Class Diagram

```java
// ── tenant ──────────────────────────────────────────────────────────────
class Tenant { Long id; String name; TenantStatus status; Instant createdAt, updatedAt; }
enum TenantStatus { ACTIVE, SUSPENDED }
class TenantLimitCeiling { Long id; Long tenantId; Channel channel /*null=ALL*/; int capacity; double refillPerSecond; }

// ── user ────────────────────────────────────────────────────────────────
class AppUser { Long id; String username; String passwordHash; Role role; Long tenantId /*null for PLATFORM_ADMIN*/; Instant createdAt; }
enum Role { PLATFORM_ADMIN, TENANT_ADMIN }
class AuthenticatedUser { Long userId; Long tenantId; Role role; Long requireTenantId(); }

// ── template ────────────────────────────────────────────────────────────
class Template {
  Long id; Long tenantId; String name; Channel channel; String subject /*nullable*/; String body;
  boolean active; Instant createdAt, updatedAt;
  Set<String> extractVariableNames();           // scans subject+body for {{x}}
}
interface TemplateRenderer { RenderedContent render(Template t, Map<String,String> vars); }
record RenderedContent(String subject, String body) {}
class SimpleVariableTemplateRenderer implements TemplateRenderer { /* regex {{x}} substitution */ }
class MissingVariableException extends RuntimeException { Set<String> missing; }

// ── channel ─────────────────────────────────────────────────────────────
enum Channel { EMAIL, SMS, PUSH, IN_APP }
class ChannelConfig { Long id; Long tenantId; Channel channel; boolean enabled; String settingsJson; Instant createdAt, updatedAt; }
interface ChannelSender { Channel channel(); SendOutcome send(SendContext ctx); }
record SendContext(String recipient, String renderedSubject, String renderedBody) {}
record SendOutcome(boolean success, FailureType failureType, String errorMessage) {}
enum FailureType { NONE, TRANSIENT, PERMANENT }
abstract class AbstractMockChannelSender implements ChannelSender {
  // Template Method: shared failure-marker + random-failure-rate logic
  protected SendOutcome simulate(SendContext ctx) { /* "failtransient"/"failpermanent" markers + configured random rate */ }
}
class EmailChannelSender extends AbstractMockChannelSender { Channel channel() { return EMAIL; } }
class SmsChannelSender   extends AbstractMockChannelSender { Channel channel() { return SMS; } }
class PushChannelSender  extends AbstractMockChannelSender { Channel channel() { return PUSH; } }
class InAppChannelSender extends AbstractMockChannelSender { Channel channel() { return IN_APP; } }
class ChannelSenderRegistry { Map<Channel,ChannelSender> byChannel; ChannelSender resolve(Channel c); }
class UnsupportedChannelException extends RuntimeException {}

// ── ratelimit ───────────────────────────────────────────────────────────
class TenantRateLimit { Long id; Long tenantId; Channel channel /*null=ALL*/; int capacity; double refillPerSecond; }
record TenantChannelKey(Long tenantId, Channel channel) {}
interface RateLimiter { boolean tryAcquire(TenantChannelKey key); }
class TokenBucket { double capacity, refillPerSecond, tokens; Instant lastRefill; synchronized boolean tryConsume(int n); }
class TokenBucketRateLimiter implements RateLimiter { ConcurrentHashMap<TenantChannelKey,TokenBucket> buckets; }
class RateLimitService {
  TenantRateLimit getEffectiveLimit(Long tenantId, Channel channel);
  void setTenantLimit(Long tenantId, Channel channel, int capacity, double refill); // validates <= ceiling
  TenantLimitCeiling setCeiling(Long tenantId, Channel channel, int capacity, double refill); // platform admin
}

// ── notification ────────────────────────────────────────────────────────
enum NotificationStatus {
  PENDING, IN_PROGRESS, RETRY_SCHEDULED, SENT, FAILED, DEAD_LETTER, CANCELLED;
  boolean canTransitionTo(NotificationStatus next);
}
class Notification {
  Long id; Long tenantId; Long templateId; Channel channel; String recipient;
  Map<String,String> variables; String idempotencyKey; String batchId /*nullable*/;
  Instant scheduledAt /*nullable*/; NotificationStatus status; int attemptCount; int maxAttempts;
  Instant nextAttemptAt; long version; Instant createdAt, updatedAt;
  void transitionTo(NotificationStatus next, String reason);  // throws IllegalStateTransitionException
  boolean isDue(Instant now);
}
record SendNotificationRequest(Long templateId, String recipient, Map<String,String> variables, Instant scheduledAt, String idempotencyKey) {}
record BulkSendRequest(Long templateId, List<BulkRecipient> recipients) {}
record BulkRecipient(String recipient, Map<String,String> variables) {}
interface NotificationValidator { void validate(NotificationValidationContext ctx); }
record NotificationValidationContext(Tenant tenant, Template template, String recipient, Map<String,String> variables) {}
class TemplateExistsValidator implements NotificationValidator {}
class RequiredVariablesPresentValidator implements NotificationValidator {}
class ChannelEnabledValidator implements NotificationValidator {}
class RecipientFormatValidator implements NotificationValidator {}
class NotificationFactory {
  Notification fromSingleRequest(SendNotificationRequest req, Tenant t, Template tmpl);
  List<Notification> fromBulkRequest(BulkSendRequest req, Tenant t, Template tmpl);
}
class NotificationService {
  Notification send(SendNotificationRequest req, AuthenticatedUser principal);
  BulkSendResult sendBulk(BulkSendRequest req, AuthenticatedUser principal);
  Notification cancel(Long id, AuthenticatedUser principal);
  Page<Notification> list(NotificationFilter filter, Pageable pageable, AuthenticatedUser principal);
  NotificationDetail getDetail(Long id, AuthenticatedUser principal);
}

// ── dispatch ────────────────────────────────────────────────────────────
interface JobSelectionStrategy { List<Notification> selectDueJobs(Instant now, int batchSize); }
class RoundRobinByTenantSelection implements JobSelectionStrategy { /* ROW_NUMBER() OVER (PARTITION BY tenant_id ...) */ }
interface BackoffStrategy { Duration nextDelay(int attemptNumber); }
class ExponentialBackoffWithJitter implements BackoffStrategy { Duration base; double factor; Duration cap; }
class RetryDecision { NotificationStatus nextStatus(Notification n, SendOutcome outcome); }
class NotificationPoller { @Scheduled void poll(); }
class DispatchWorker { @Transactional void process(Long notificationId); }
class StuckJobSweeper { @Scheduled void sweep(); /* IN_PROGRESS past timeout -> RETRY_SCHEDULED */ }
class DispatchExecutorConfig { @Bean ThreadPoolTaskExecutor dispatchExecutor(); }

// ── delivery ────────────────────────────────────────────────────────────
class DeliveryAttempt { Long id; Long notificationId; int attemptNumber; AttemptStatus status; String errorMessage; Instant startedAt, completedAt; }
enum AttemptStatus { SUCCESS, TRANSIENT_FAILURE, PERMANENT_FAILURE }
class NotificationStatusEvent { Long id; Long notificationId; NotificationStatus fromStatus, toStatus; Instant occurredAt; String reason; }
class NotificationStatusChangedEvent { Long notificationId; NotificationStatus from, to; String reason; } // Spring ApplicationEvent
class StatusEventAuditListener { @EventListener void onStatusChanged(NotificationStatusChangedEvent e); }
class DeliveryReportService {
  Page<Notification> query(ReportFilter filter, Pageable pageable, Long tenantId);
  ReportSummary summarize(ReportFilter filter, Long tenantId);
}
record ReportSummary(Map<Channel, Map<NotificationStatus, Long>> countsByChannelAndStatus) {}

// ── common ──────────────────────────────────────────────────────────────
class GlobalExceptionHandler {} // @RestControllerAdvice
record ApiError(String code, String message, List<FieldError> fieldErrors, Instant timestamp) {}
```

## B.2 Database Schema (DDL)

```sql
CREATE TABLE tenant (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  name VARCHAR(255) NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL
);

CREATE TABLE tenant_limit_ceiling (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL REFERENCES tenant(id),
  channel VARCHAR(20),                      -- NULL = applies to all channels
  capacity INT NOT NULL, refill_per_second DOUBLE NOT NULL,
  UNIQUE (tenant_id, channel)
);

CREATE TABLE app_user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(100) NOT NULL UNIQUE,
  password_hash VARCHAR(255) NOT NULL,
  role VARCHAR(20) NOT NULL,
  tenant_id BIGINT REFERENCES tenant(id),   -- NULL for PLATFORM_ADMIN
  created_at TIMESTAMP NOT NULL
);

CREATE TABLE template (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL REFERENCES tenant(id),
  name VARCHAR(255) NOT NULL, channel VARCHAR(20) NOT NULL,
  subject VARCHAR(500), body TEXT NOT NULL,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL,
  UNIQUE (tenant_id, name)
);

CREATE TABLE channel_config (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL REFERENCES tenant(id),
  channel VARCHAR(20) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE,
  settings_json TEXT, created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL,
  UNIQUE (tenant_id, channel)
);

CREATE TABLE tenant_rate_limit (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL REFERENCES tenant(id),
  channel VARCHAR(20),                      -- NULL = ALL
  capacity INT NOT NULL, refill_per_second DOUBLE NOT NULL,
  UNIQUE (tenant_id, channel)
);

CREATE TABLE notification (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL REFERENCES tenant(id),
  template_id BIGINT NOT NULL REFERENCES template(id),
  channel VARCHAR(20) NOT NULL, recipient VARCHAR(500) NOT NULL,
  variables_json TEXT, idempotency_key VARCHAR(100) NOT NULL, batch_id VARCHAR(100),
  scheduled_at TIMESTAMP, status VARCHAR(20) NOT NULL,
  attempt_count INT NOT NULL DEFAULT 0, max_attempts INT NOT NULL DEFAULT 5,
  next_attempt_at TIMESTAMP, version BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL,
  UNIQUE (tenant_id, idempotency_key)
);
CREATE INDEX idx_notification_dispatch ON notification (status, next_attempt_at, tenant_id, created_at);

CREATE TABLE delivery_attempt (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  notification_id BIGINT NOT NULL REFERENCES notification(id),
  attempt_number INT NOT NULL, status VARCHAR(30) NOT NULL,
  error_message VARCHAR(1000), started_at TIMESTAMP NOT NULL, completed_at TIMESTAMP,
  UNIQUE (notification_id, attempt_number)
);

CREATE TABLE notification_status_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  notification_id BIGINT NOT NULL REFERENCES notification(id),
  from_status VARCHAR(20), to_status VARCHAR(20) NOT NULL,
  occurred_at TIMESTAMP NOT NULL, reason VARCHAR(1000)
);
CREATE INDEX idx_status_event_notification ON notification_status_event (notification_id, occurred_at);
```

## B.3 State Diagram — `NotificationStatus`

```
 PENDING ──cancel──▶ CANCELLED (terminal)
   │ claimed by poller
   ▼
 IN_PROGRESS ──success──▶ SENT (terminal)
   │        ──permanent failure──▶ FAILED (terminal)
   │ transient failure, attempts remain
   ▼
 RETRY_SCHEDULED ──cancel──▶ CANCELLED (terminal)
   │ next due time reached → back to IN_PROGRESS
   │ attempts exhausted
   ▼
 DEAD_LETTER (terminal)
```

`NotificationStatus.canTransitionTo` encodes exactly this graph; `Notification.transitionTo`
throws `IllegalStateTransitionException` (→ HTTP 409) on any edge not in the graph — e.g.
cancelling something already `SENT`.

## B.4 Sequence Diagrams

**Single send** — `POST /notifications`
1. Controller → `NotificationService.send(req, principal)`
2. Service → `TemplateRepository.findByIdAndTenantId(...)` → `Template`
3. Service → run `NotificationValidator` chain (template-exists, required-variables-present,
   channel-enabled, recipient-format) — throws on first failure → 400
4. Service → idempotency check: existing `(tenantId, idempotencyKey)` row? → return it instead
   of creating a duplicate
5. Service → `NotificationFactory.fromSingleRequest(...)` → `Notification(status=PENDING)`
6. Service → `NotificationRepository.save(...)` → Controller → 201

**Bulk send** — `POST /notifications/bulk`
1. Controller → `NotificationService.sendBulk(req, principal)`
2. Service validates the template once; per recipient, runs the format validator individually —
   bad rows are rejected, good rows proceed (partial success, not all-or-nothing)
3. Service → `NotificationFactory.fromBulkRequest(...)` → `List<Notification>` sharing one
   `batchId` → `saveAll(...)`
4. Controller → 201 with `{ batchId, accepted: [...], rejected: [...] }`

**Dispatch cycle** — `NotificationPoller.poll()` every ~500ms
1. `JobSelectionStrategy.selectDueJobs(now, batchSize)` → fair, round-robin-by-tenant candidate
   list
2. Per candidate: `RateLimiter.tryAcquire(tenantId, channel)` → if denied, skip (stays
   due, retried next cycle — a throttled tenant never blocks others)
3. Atomic claim: `UPDATE notification SET status='IN_PROGRESS', version=version+1 WHERE id=? AND
   version=?` → 0 rows updated means another thread/cycle already claimed it → skip
4. Claimed → `executor.submit(() -> DispatchWorker.process(id))`
5. `DispatchWorker.process` (new transaction): render template → resolve `ChannelSender` via
   registry → `send(...)` → save `DeliveryAttempt` → `RetryDecision.nextStatus(...)` →
   `notification.transitionTo(next, reason)` → if `RETRY_SCHEDULED`, set `nextAttemptAt = now +
   BackoffStrategy.nextDelay(attemptCount)` → save → `publishEvent(...)` →
   `StatusEventAuditListener` (same transaction, synchronous `@EventListener`) writes the
   `NotificationStatusEvent` row. Commit lands status + attempt + audit row atomically.

**Cancel** — `POST /notifications/{id}/cancel`: load → assert tenant ownership →
`transitionTo(CANCELLED, ...)` (409 if not `PENDING`/`RETRY_SCHEDULED`) → save → publish → 200.

**Rate-limit config update** — `PUT /rate-limits/{channel}`: load `TenantLimitCeiling` for
`(tenantId, channel-or-ALL)` → reject (400) if requested `capacity`/`refillPerSecond` exceeds the
ceiling → save `TenantRateLimit` → 200.

## B.5 API Contracts

**`POST /api/v1/notifications`**
```json
// Request
{ "templateId": 123, "recipient": "user@example.com",
  "variables": { "firstName": "Asha", "orderId": "ORD-991" },
  "scheduledAt": "2026-06-23T10:00:00Z",   // optional, omitted = immediate
  "idempotencyKey": "client-key-001" }      // optional
// 201 Response
{ "id": 4521, "tenantId": 7, "templateId": 123, "channel": "EMAIL",
  "recipient": "user@example.com", "status": "PENDING",
  "scheduledAt": "2026-06-23T10:00:00Z", "attemptCount": 0, "maxAttempts": 5,
  "createdAt": "2026-06-22T11:00:00Z" }
```
Errors: 400 (validation/unknown template/missing variables), 403 (channel disabled), 404
(template not found).

**`POST /api/v1/notifications/bulk`**
```json
// Request
{ "templateId": 123,
  "recipients": [ { "recipient": "a@example.com", "variables": {"firstName":"A"} },
                  { "recipient": "bad-address",   "variables": {} } ] }
// 201 Response
{ "batchId": "batch-9f2e",
  "accepted": [ { "recipient": "a@example.com", "notificationId": 4522 } ],
  "rejected": [ { "recipient": "bad-address", "reason": "invalid email format" } ] }
```

**`GET /api/v1/notifications?status=SENT&channel=EMAIL&from=...&to=...&page=0&size=20`** →
paginated `NotificationSummary[]`.

**`GET /api/v1/notifications/{id}`**
```json
{ "id": 4521, "status": "DEAD_LETTER", "attemptCount": 5, ...,
  "attempts": [ { "attemptNumber": 1, "status": "TRANSIENT_FAILURE",
                   "errorMessage": "simulated timeout", "startedAt": "...", "completedAt": "..." } ],
  "statusEvents": [ { "fromStatus": "PENDING", "toStatus": "IN_PROGRESS", "occurredAt": "..." } ] }
```

**`GET /api/v1/reports/summary?from=...&to=...`**
```json
{ "EMAIL": { "SENT": 120, "FAILED": 3, "DEAD_LETTER": 1 }, "SMS": { "SENT": 45 } }
```

**`PUT /api/v1/rate-limits/{channel}`** → `{ "capacity": 50, "refillPerSecond": 5.0 }` → 200, or
400 if it exceeds the tenant's ceiling.

**`PUT /api/v1/tenants/{id}/limit-ceiling`** (platform admin) → `{ "channel": "EMAIL",
"capacity": 200, "refillPerSecond": 20.0 }` (channel omitted = applies to ALL) → 200.

**`POST /api/v1/tenants/{id}/admins`** (platform admin) → `{ "username": "acme-admin",
"password": "..." }` → 201 `AppUserResponse` (no password hash in response).

**`POST /api/v1/templates`** → `{ "name": "order-confirmation", "channel": "EMAIL",
"subject": "Order {{orderId}} confirmed", "body": "Hi {{firstName}}, your order {{orderId}} is
confirmed." }` → 201, response includes extracted variable names `["orderId","firstName"]`.

---

# Part C — Decisions Log (→ `DECISIONS.md`)

A standalone file, started in Phase 0 and updated as each decision is actually made (not
written retroactively at the end). For every entry: what was chosen, what else was considered,
and why — so the reasoning is auditable on its own, separate from the design itself.

## C.1 Infrastructure & Stack

**Database: H2 — over SQLite, PostgreSQL, MySQL**
Alternatives considered: SQLite (zero setup, file-based), PostgreSQL (production-realistic),
MySQL. The brief requires bounded worker pools doing *concurrent* dispatch with per-tenant
fairness "under load" — many threads issuing concurrent UPDATEs to the same `notification`
table. SQLite's single-writer model serializes (or `SQLITE_BUSY`s) concurrent writers even in
WAL mode, which would force defensive retry-on-busy logic that has nothing to do with the actual
problem being demonstrated. H2 gives real JDBC row-level locking semantics within a single JVM —
matching what Postgres would give — without requiring an external service for a grader to start
before they can run the app. Tradeoff accepted: H2 isn't a production DB; documented in README
as a "would swap for Postgres in production" limitation.

**No Lombok**
Alternatives: `@Data`/`@RequiredArgsConstructor` etc. Chosen instead: plain getters/setters and
records. A human grader reads this code cold, possibly without the Lombok IDE plugin — explicit
code is more reviewable than annotation-generated code they have to trust. Tradeoff accepted:
more boilerplate in entity classes.

**Hibernate `ddl-auto=update`, no Flyway/Liquibase**
Migrations earn their keep when a schema evolves across deployments/environments over time —
that doesn't happen in a single-run 48-hour take-home. Explicitly documented as a "would use
migrations in production" simplification, not presented as the production-grade choice.

**Maven + wrapper, not Gradle**
Low-stakes; chosen for ubiquity in Spring Boot codebases. The wrapper avoids needing a system
install — confirmed neither Maven nor Gradle is installed locally, but `start.spring.io` is
reachable to generate the wrapped project.

## C.2 Concurrency / Dispatch Architecture

**DB-backed job table + in-JVM scheduler — not Kafka/RabbitMQ/Redis, not a pure in-memory queue**
The brief explicitly excludes "distributed systems or microservices" — an external broker would
be exactly that, plus setup the grader would have to run. A pure in-memory queue would lose all
pending-job state on restart, which conflicts directly with "delivery state transitions...
should be persisted with an audit trail": an in-memory queue's contents aren't durable or
auditable the moment the process restarts. The DB table is simultaneously the queue, the
durability mechanism, and the audit trail's anchor point. Tradeoff accepted: polling has
inherent latency (~poll interval) versus a push-based broker — acceptable at this scale.

**Optimistic locking (`@Version` + conditional UPDATE) — not pessimistic `SELECT ... FOR UPDATE` or a distributed lock**
A pessimistic lock held while deciding "should I dispatch this" would serialize the poller
unnecessarily and risk contention under the exact "high volume...concurrently" scenario the
brief calls out. The CAS-style conditional update (`UPDATE ... WHERE id=? AND version=?`) is a
single fast statement: 0 rows affected means another thread already won, no blocking, no
deadlock risk — the standard idempotent-claim pattern for a job-queue table. This is also the
primary mechanism preventing duplicate delivery on retry, not an afterthought bolted on later.

**Rate limit checked *before* claiming a row — not after claiming, not as a `ChannelSender` Decorator**
If the check happened after claiming, a throttled job would still flip to `IN_PROGRESS`,
occupy a worker thread, and need to be un-claimed — extra state churn and a window where a row
looks in-flight when it isn't. Checking first means a throttled tenant's jobs simply stay
`PENDING`/`RETRY_SCHEDULED`, untouched — which is also what makes per-tenant fairness work: a
throttled tenant can't crowd out others by occupying worker slots it can't use. (See C.3 for why
Decorator specifically was rejected here.)

**Round-robin-by-tenant fairness — not strict FIFO, not full weighted fair queuing**
Strict FIFO directly fails "enforce per-tenant fairness... under load": a tenant with a
10,000-row bulk send would monopolize every poll cycle ahead of a tenant with one urgent
notification. Full weighted fair queuing (per-tenant priority tiers) is real, but solves a
problem — differentiated tenant tiers — the brief never asked for; added complexity without a
stated requirement to justify it. Capping each tenant at `maxPerTenantPerCycle` rows per cycle
(via `ROW_NUMBER() OVER (PARTITION BY tenant_id ...)`) is the simplest mechanism that
demonstrably prevents starvation and is easy to verify in a test. Tradeoff accepted: no tenant
priority tiers — noted as a future extension, and `JobSelectionStrategy` exists specifically so
that swap wouldn't touch the poller.

**Exponential backoff with jitter — not fixed-delay or linear backoff**
Fixed/linear retry intervals across many concurrently-failing notifications re-collide on the
same schedule (thundering herd); jitter spreads that further. This is also the most literally
named requirement in the brief ("retries with backoff"), so it's worth implementing the
defensible version, not the simplest one.

**At-least-once delivery (`StuckJobSweeper`) — not exactly-once via a transactional outbox**
True exactly-once across a process crash mid-send is a genuinely hard distributed-systems
problem (outbox pattern, idempotent receivers on the provider side) that the brief's own
"out of scope: distributed systems" framing suggests isn't the point of this exercise.
At-least-once with a bounded, *documented* re-send window is the honest, pragmatic choice over
silently claiming a stronger guarantee than what's actually implemented.

## C.3 Design Pattern Choices

**Strategy — `ChannelSender`, `BackoffStrategy`, `RateLimiter`, `JobSelectionStrategy`, `TemplateRenderer`**
Alternative: a single class per concern with internal `if`/`switch` branching per
channel/algorithm. Each of these five is independently likely to need a second implementation
(new channel, new backoff curve, smarter rate limiter, priority-aware fairness, a
Mustache-backed renderer) — Strategy is the standard answer for "swap the algorithm without
touching the caller," and directly satisfies the extensibility requirement: each is addable via
one new class + Spring component scanning, with zero edits to `DispatchWorker`/`NotificationPoller`.

**Template Method — `AbstractMockChannelSender`**
Alternative: four independent `ChannelSender` implementations, each reimplementing
failure-marker detection and the random-failure-rate logic. That logic is identical across all
four mock senders — duplicating it four times is exactly the case Template Method exists to
avoid; subclasses only supply `channel()` and a cosmetic delay.

**Chain of Responsibility — `NotificationValidator`**
Alternative: one growing `validate()` method in `NotificationService` with sequential `if`
checks. Validation rules for a send request are exactly the kind of thing that accretes over a
project's life (today: template exists, variables present, channel enabled, recipient format;
tomorrow: a per-tenant daily-volume cap, a denylist...) — each new rule should be one new class,
not a new branch in an already-long method.

**Observer (`ApplicationEventPublisher`) — status-change side effects**
Alternative: `DispatchWorker` calls `auditRepository.save(...)` directly, inline. Decoupling "a
status changed" from "what happens as a result" means today's one listener (the audit trail)
and tomorrow's natural addition (a tenant webhook callback, an internal alert on `DEAD_LETTER`)
are purely additive. Deliberately used a **synchronous** `@EventListener`, not
`@TransactionalEventListener(AFTER_COMMIT)`, for the audit listener specifically — "persisted
with an audit trail" reads as a consistency guarantee, so the audit row must commit atomically
with the status change, not as a best-effort afterthought. `AFTER_COMMIT` async listeners are
the right tool for genuinely optional side effects (a future webhook) — not for this one.

**State (rich `NotificationStatus` enum, `canTransitionTo`) — over scattered ad hoc checks**
Alternative: a bare `status` field set directly wherever convenient, with inconsistent (or
missing) validity checks at each call site. If transition legality were checked independently in
`NotificationService`, `DispatchWorker`, and the cancel endpoint, a bug in any one of them could
produce an invalid transition with no central enforcement. Centralizing it in the entity (a rich
domain model) makes illegal transitions a single-point-of-truth concern — directly serving
"delivery state transitions... persisted with an audit trail."

**Factory (`NotificationFactory`) — over a Builder**
A Builder earns its keep when callers set an arbitrary subset of many optional fields in varying
combinations. Here there are exactly two known construction paths (single, bulk) with fixed
defaulting rules (generated idempotency key if omitted, default `maxAttempts`, shared `batchId`
for bulk rows) — a Factory with two clearly-named methods is just as readable without fluent-API
ceremony.

**Decorator — considered and rejected, specifically for rate limiting**
`RateLimitedChannelSender` wrapping a delegate is the "obvious" pattern-matching answer for
adding a cross-cutting concern to an existing interface — but it operates at the wrong pipeline
stage for this requirement (it would run at send-time, after a row is already claimed and a
worker thread already occupied, see C.2). Rejected in favor of an explicit `RateLimiter` check
in the poller, before claiming. Recorded here as a real alternative that was weighed, not an
oversight.

## C.4 Data & API Decisions

**Send API requires an existing template — no ad-hoc raw content**
The brief's content mechanism is explicitly "tenant-defined templates with variable
substitution." Supporting raw, template-less content too would dilute the "templates as the
governed unit of content" model that channel-enabled checks, variable validation, and rendering
all key off of — solving a problem the brief didn't ask for.

**One `Notification` = one channel — no automatic multi-channel fan-out per event**
The brief doesn't ask for "send this via email AND SMS from one call." A tenant wanting both
submits two requests against two channel-bound templates. Automatic fan-out would need its own
partial-failure/consistency story for a feature that isn't actually requested.

**Bulk send uses partial-success semantics — not all-or-nothing**
At "high volume," one malformed row failing an entire 10,000-recipient batch is a worse failure
mode than the API surfacing exactly which rows were rejected while proceeding with the rest —
the conventional pattern for real bulk-ingestion APIs (bulk email/SMS providers all work this
way), and it avoids forcing a full batch resubmission over one typo.

**Per tenant+channel rate-limit granularity — not per-tenant-only**
Channels have very different real-world cost/throughput profiles (SMS is slow/expensive per
message; in-app is cheap and fast) — a single per-tenant number would force one limit to fit all
four channels. Per-tenant+channel (with an optional "ALL channels" fallback row) reflects that
reality and matches how rate limits work in real notification platforms.

**Idempotency key is optional and client-suppliable; server generates one if omitted**
Supports both calling styles: a client that wants to safely retry its own HTTP call without
double-creating a notification (supplies a key) and one that just wants a one-off send without
thinking about it (server generates a key — uniqueness is still enforced internally, but there's
no meaningful "retry" to dedupe against since the client never repeats the call).
