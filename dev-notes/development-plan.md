# Multi-tenant Notification Service — Development Plan

## Context

Spring Boot project: multi-channel sends (email/SMS/push/in-app), tenant-defined
templates with variable substitution, scheduled + immediate sends, per-tenant rate limiting,
retries with backoff, delivery tracking/audit trail, bounded-worker-pool concurrency with
per-tenant fairness, dedup on retry. Scoping is intentionally on us — breadth/depth and the
AI-assisted workflow both matter (README, CLAUDE.md, skills used, raw dev files are expected
deliverables). The design must favor **extensibility** (new channels/retry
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

Diagrams rendered with [Mermaid](https://mermaid.js.org/) — GitHub renders these natively in
the file preview; most editors with a Mermaid plugin do too.

## B.1 Class Diagrams

One diagram per package, matching the package layout above. Stereotypes: `<<interface>>`,
`<<enumeration>>`, `<<record>>` (Java record — immutable value type), `<<abstract>>`.

### tenant

```mermaid
classDiagram
    class Tenant {
        Long id
        String name
        TenantStatus status
        Instant createdAt
        Instant updatedAt
    }
    class TenantStatus {
        <<enumeration>>
        ACTIVE
        SUSPENDED
    }
    class TenantLimitCeiling {
        Long id
        Long tenantId
        Channel channel
        int capacity
        double refillPerSecond
    }
    Tenant --> TenantStatus
```

### user

```mermaid
classDiagram
    class AppUser {
        Long id
        String username
        String passwordHash
        Role role
        Long tenantId
        Instant createdAt
    }
    class Role {
        <<enumeration>>
        PLATFORM_ADMIN
        TENANT_ADMIN
    }
    class AuthenticatedUser {
        Long userId
        Long tenantId
        Role role
        +requireTenantId() Long
    }
    AppUser --> Role
    AuthenticatedUser --> Role
```

### template

```mermaid
classDiagram
    class Template {
        Long id
        Long tenantId
        String name
        Channel channel
        String subject
        String body
        boolean active
        Instant createdAt
        Instant updatedAt
        +extractVariableNames() Set~String~
    }
    class TemplateRenderer {
        <<interface>>
        +render(Template, Map) RenderedContent
    }
    class RenderedContent {
        <<record>>
        String subject
        String body
    }
    class SimpleVariableTemplateRenderer {
        +render(Template, Map) RenderedContent
    }
    class MissingVariableException {
        Set~String~ missing
    }
    TemplateRenderer <|.. SimpleVariableTemplateRenderer
    SimpleVariableTemplateRenderer ..> RenderedContent : returns
    SimpleVariableTemplateRenderer ..> MissingVariableException : throws
```

### channel

```mermaid
classDiagram
    class Channel {
        <<enumeration>>
        EMAIL
        SMS
        PUSH
        IN_APP
    }
    class ChannelConfig {
        Long id
        Long tenantId
        Channel channel
        boolean enabled
        String settingsJson
        Instant createdAt
        Instant updatedAt
    }
    class ChannelSender {
        <<interface>>
        +channel() Channel
        +send(SendContext) SendOutcome
    }
    class SendContext {
        <<record>>
        String recipient
        String renderedSubject
        String renderedBody
    }
    class SendOutcome {
        <<record>>
        boolean success
        FailureType failureType
        String errorMessage
    }
    class FailureType {
        <<enumeration>>
        NONE
        TRANSIENT
        PERMANENT
    }
    class AbstractMockChannelSender {
        <<abstract>>
        #simulate(SendContext) SendOutcome
    }
    class EmailChannelSender {
        +channel() Channel
    }
    class SmsChannelSender {
        +channel() Channel
    }
    class PushChannelSender {
        +channel() Channel
    }
    class InAppChannelSender {
        +channel() Channel
    }
    class ChannelSenderRegistry {
        Map~Channel, ChannelSender~ byChannel
        +resolve(Channel) ChannelSender
    }
    class UnsupportedChannelException

    ChannelSender <|.. AbstractMockChannelSender
    AbstractMockChannelSender <|-- EmailChannelSender
    AbstractMockChannelSender <|-- SmsChannelSender
    AbstractMockChannelSender <|-- PushChannelSender
    AbstractMockChannelSender <|-- InAppChannelSender
    ChannelSenderRegistry ..> ChannelSender : resolves
    ChannelSenderRegistry ..> UnsupportedChannelException : throws
    SendOutcome --> FailureType
```

### ratelimit

```mermaid
classDiagram
    class TenantRateLimit {
        Long id
        Long tenantId
        Channel channel
        int capacity
        double refillPerSecond
    }
    class TenantChannelKey {
        <<record>>
        Long tenantId
        Channel channel
    }
    class RateLimiter {
        <<interface>>
        +tryAcquire(TenantChannelKey) boolean
    }
    class TokenBucket {
        double capacity
        double refillPerSecond
        double tokens
        Instant lastRefill
        +tryConsume(int) boolean
    }
    class TokenBucketRateLimiter {
        Map~TenantChannelKey, TokenBucket~ buckets
    }
    class RateLimitService {
        +getEffectiveLimit(Long, Channel) TenantRateLimit
        +setTenantLimit(Long, Channel, int, double)
        +setCeiling(Long, Channel, int, double) TenantLimitCeiling
    }
    RateLimiter <|.. TokenBucketRateLimiter
    TokenBucketRateLimiter --> TokenBucket
    TokenBucketRateLimiter ..> TenantChannelKey
    RateLimitService ..> TenantRateLimit
```

### notification

```mermaid
classDiagram
    class NotificationStatus {
        <<enumeration>>
        PENDING
        IN_PROGRESS
        RETRY_SCHEDULED
        SENT
        FAILED
        DEAD_LETTER
        CANCELLED
        +canTransitionTo(NotificationStatus) boolean
    }
    class Notification {
        Long id
        Long tenantId
        Long templateId
        Channel channel
        String recipient
        Map~String, String~ variables
        String idempotencyKey
        String batchId
        Instant scheduledAt
        NotificationStatus status
        int attemptCount
        int maxAttempts
        Instant nextAttemptAt
        long version
        Instant createdAt
        Instant updatedAt
        +transitionTo(NotificationStatus, String)
        +isDue(Instant) boolean
    }
    class SendNotificationRequest {
        <<record>>
        Long templateId
        String recipient
        Map~String, String~ variables
        Instant scheduledAt
        String idempotencyKey
    }
    class BulkSendRequest {
        <<record>>
        Long templateId
        List~BulkRecipient~ recipients
    }
    class BulkRecipient {
        <<record>>
        String recipient
        Map~String, String~ variables
    }
    class NotificationValidator {
        <<interface>>
        +validate(NotificationValidationContext)
    }
    class NotificationValidationContext {
        <<record>>
        Tenant tenant
        Template template
        String recipient
        Map~String, String~ variables
    }
    class TemplateExistsValidator
    class RequiredVariablesPresentValidator
    class ChannelEnabledValidator
    class RecipientFormatValidator
    class NotificationFactory {
        +fromSingleRequest(SendNotificationRequest, Tenant, Template) Notification
        +fromBulkRequest(BulkSendRequest, Tenant, Template) List~Notification~
    }
    class NotificationService {
        +send(SendNotificationRequest, AuthenticatedUser) Notification
        +sendBulk(BulkSendRequest, AuthenticatedUser) BulkSendResult
        +cancel(Long, AuthenticatedUser) Notification
        +list(NotificationFilter, Pageable, AuthenticatedUser) Page~Notification~
        +getDetail(Long, AuthenticatedUser) NotificationDetail
    }

    Notification --> NotificationStatus
    NotificationValidator <|.. TemplateExistsValidator
    NotificationValidator <|.. RequiredVariablesPresentValidator
    NotificationValidator <|.. ChannelEnabledValidator
    NotificationValidator <|.. RecipientFormatValidator
    NotificationService ..> NotificationFactory : uses
    NotificationService ..> NotificationValidator : runs chain
    NotificationFactory ..> Notification : creates
```

### dispatch

```mermaid
classDiagram
    class JobSelectionStrategy {
        <<interface>>
        +selectDueJobs(Instant, int) List~Notification~
    }
    class RoundRobinByTenantSelection {
        +selectDueJobs(Instant, int) List~Notification~
    }
    class BackoffStrategy {
        <<interface>>
        +nextDelay(int) Duration
    }
    class ExponentialBackoffWithJitter {
        Duration base
        double factor
        Duration cap
        +nextDelay(int) Duration
    }
    class RetryDecision {
        +nextStatus(Notification, SendOutcome) NotificationStatus
    }
    class NotificationPoller {
        +poll()
    }
    class DispatchWorker {
        +process(Long)
    }
    class StuckJobSweeper {
        +sweep()
    }
    class DispatchExecutorConfig {
        +dispatchExecutor() ThreadPoolTaskExecutor
    }

    JobSelectionStrategy <|.. RoundRobinByTenantSelection
    BackoffStrategy <|.. ExponentialBackoffWithJitter
    NotificationPoller ..> JobSelectionStrategy : selects jobs
    NotificationPoller ..> DispatchWorker : submits to executor
    DispatchWorker ..> RetryDecision : decides next status
    DispatchWorker ..> BackoffStrategy : schedules retry
```

### delivery

```mermaid
classDiagram
    class DeliveryAttempt {
        Long id
        Long notificationId
        int attemptNumber
        AttemptStatus status
        String errorMessage
        Instant startedAt
        Instant completedAt
    }
    class AttemptStatus {
        <<enumeration>>
        SUCCESS
        TRANSIENT_FAILURE
        PERMANENT_FAILURE
    }
    class NotificationStatusEvent {
        Long id
        Long notificationId
        NotificationStatus fromStatus
        NotificationStatus toStatus
        Instant occurredAt
        String reason
    }
    class NotificationStatusChangedEvent {
        <<record>>
        Long notificationId
        NotificationStatus from
        NotificationStatus to
        String reason
    }
    class StatusEventAuditListener {
        +onStatusChanged(NotificationStatusChangedEvent)
    }
    class DeliveryReportService {
        +query(ReportFilter, Pageable, Long) Page~Notification~
        +summarize(ReportFilter, Long) ReportSummary
    }
    class ReportSummary {
        <<record>>
        Map~Channel, Map~NotificationStatus, Long~~ countsByChannelAndStatus
    }

    DeliveryAttempt --> AttemptStatus
    NotificationStatusEvent --> NotificationStatus
    StatusEventAuditListener ..> NotificationStatusChangedEvent : listens for
    StatusEventAuditListener ..> NotificationStatusEvent : writes
    DeliveryReportService ..> ReportSummary : builds
```

### common

```mermaid
classDiagram
    class GlobalExceptionHandler
    class ApiError {
        <<record>>
        String code
        String message
        List~FieldError~ fieldErrors
        Instant timestamp
    }
    GlobalExceptionHandler ..> ApiError : returns
```

## B.2 Database Schema

Entity-relationship overview, followed by the exact DDL.

```mermaid
erDiagram
    TENANT ||--o{ APP_USER : has
    TENANT ||--o{ TENANT_LIMIT_CEILING : has
    TENANT ||--o{ TEMPLATE : owns
    TENANT ||--o{ CHANNEL_CONFIG : configures
    TENANT ||--o{ TENANT_RATE_LIMIT : configures
    TENANT ||--o{ NOTIFICATION : sends
    TEMPLATE ||--o{ NOTIFICATION : renders
    NOTIFICATION ||--o{ DELIVERY_ATTEMPT : has
    NOTIFICATION ||--o{ NOTIFICATION_STATUS_EVENT : has

    TENANT {
        bigint id PK
        varchar name
        varchar status
        timestamp created_at
        timestamp updated_at
    }
    TENANT_LIMIT_CEILING {
        bigint id PK
        bigint tenant_id FK
        varchar channel "nullable = ALL channels"
        int capacity
        double refill_per_second
    }
    APP_USER {
        bigint id PK
        varchar username
        varchar password_hash
        varchar role
        bigint tenant_id FK "nullable for PLATFORM_ADMIN"
        timestamp created_at
    }
    TEMPLATE {
        bigint id PK
        bigint tenant_id FK
        varchar name
        varchar channel
        varchar subject
        text body
        boolean is_active
        timestamp created_at
        timestamp updated_at
    }
    CHANNEL_CONFIG {
        bigint id PK
        bigint tenant_id FK
        varchar channel
        boolean enabled
        text settings_json
        timestamp created_at
        timestamp updated_at
    }
    TENANT_RATE_LIMIT {
        bigint id PK
        bigint tenant_id FK
        varchar channel "nullable = ALL"
        int capacity
        double refill_per_second
    }
    NOTIFICATION {
        bigint id PK
        bigint tenant_id FK
        bigint template_id FK
        varchar channel
        varchar recipient
        text variables_json
        varchar idempotency_key
        varchar batch_id
        timestamp scheduled_at
        varchar status
        int attempt_count
        int max_attempts
        timestamp next_attempt_at
        bigint version
        timestamp created_at
        timestamp updated_at
    }
    DELIVERY_ATTEMPT {
        bigint id PK
        bigint notification_id FK
        int attempt_number
        varchar status
        varchar error_message
        timestamp started_at
        timestamp completed_at
    }
    NOTIFICATION_STATUS_EVENT {
        bigint id PK
        bigint notification_id FK
        varchar from_status
        varchar to_status
        timestamp occurred_at
        varchar reason
    }
```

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

```mermaid
stateDiagram-v2
    [*] --> PENDING

    PENDING --> IN_PROGRESS : claimed by poller
    PENDING --> CANCELLED : cancel

    IN_PROGRESS --> SENT : success
    IN_PROGRESS --> FAILED : permanent failure
    IN_PROGRESS --> RETRY_SCHEDULED : transient failure, attempts remain
    IN_PROGRESS --> DEAD_LETTER : transient failure, attempts exhausted

    RETRY_SCHEDULED --> IN_PROGRESS : next due time reached
    RETRY_SCHEDULED --> CANCELLED : cancel

    SENT --> [*]
    FAILED --> [*]
    DEAD_LETTER --> [*]
    CANCELLED --> [*]
```

> Note: `DEAD_LETTER` is reached directly from `IN_PROGRESS`, not via `RETRY_SCHEDULED` — the
> "attempts exhausted" check happens at the moment a transient failure occurs, while still
> `IN_PROGRESS`. (An earlier ASCII sketch of this diagram drew the edge through
> `RETRY_SCHEDULED`, which would imply scheduling a retry that's never actually taken — fixed
> here since a state diagram is exactly where that kind of ambiguity becomes a real bug.)

`NotificationStatus.canTransitionTo` encodes exactly this graph; `Notification.transitionTo`
throws `IllegalStateTransitionException` (→ HTTP 409) on any edge not in the graph — e.g.
cancelling something already `SENT`.

## B.4 Sequence Diagrams

**Single send** — `POST /notifications`

```mermaid
sequenceDiagram
    actor TenantAdmin
    participant Controller
    participant NotificationService
    participant TemplateRepository
    participant Validators as NotificationValidator(s)
    participant NotificationFactory
    participant NotificationRepository

    TenantAdmin->>Controller: POST /notifications
    Controller->>NotificationService: send(req, principal)
    NotificationService->>TemplateRepository: findByIdAndTenantId(...)
    TemplateRepository-->>NotificationService: Template

    NotificationService->>Validators: validate(context)
    Note right of Validators: template-exists, variables-present,<br/>channel-enabled, recipient-format
    alt validation fails
        Validators-->>Controller: throws -> 400
    end

    NotificationService->>NotificationRepository: findByTenantIdAndIdempotencyKey(...)
    alt already exists
        NotificationRepository-->>NotificationService: existing Notification
        NotificationService-->>Controller: return existing (no duplicate)
    else new
        NotificationService->>NotificationFactory: fromSingleRequest(req, template)
        NotificationFactory-->>NotificationService: Notification(status=PENDING)
        NotificationService->>NotificationRepository: save(notification)
        NotificationRepository-->>NotificationService: saved
        NotificationService-->>Controller: 201 Created
    end
```

**Bulk send** — `POST /notifications/bulk`

```mermaid
sequenceDiagram
    actor TenantAdmin
    participant Controller
    participant NotificationService
    participant Validators as NotificationValidator(s)
    participant NotificationFactory
    participant NotificationRepository

    TenantAdmin->>Controller: POST /notifications/bulk
    Controller->>NotificationService: sendBulk(req, principal)
    NotificationService->>NotificationService: validate template once

    loop each recipient
        NotificationService->>Validators: validate(context)
        alt valid
            Validators-->>NotificationService: ok -> accepted
        else invalid
            Validators-->>NotificationService: throws -> rejected (+ reason)
        end
    end

    NotificationService->>NotificationFactory: fromBulkRequest(template, batchId, accepted)
    NotificationFactory-->>NotificationService: List~Notification~ (shared batchId)
    NotificationService->>NotificationRepository: saveAll(...)
    NotificationRepository-->>NotificationService: saved
    NotificationService-->>Controller: 201 { batchId, accepted, rejected }
```

**Dispatch cycle** — `NotificationPoller.poll()` every ~500ms

```mermaid
sequenceDiagram
    participant Poller as NotificationPoller
    participant JobSelection as JobSelectionStrategy
    participant RateLimiter
    participant NotificationRepository
    participant Executor as ThreadPoolTaskExecutor
    participant Worker as DispatchWorker
    participant Sender as ChannelSender
    participant Notification
    participant Publisher as ApplicationEventPublisher
    participant AuditListener as StatusEventAuditListener

    loop every ~500ms
        Poller->>JobSelection: selectDueJobs(now, batchSize)
        JobSelection-->>Poller: fair, round-robin-by-tenant candidates

        loop each candidate
            Poller->>RateLimiter: tryAcquire(tenantId, channel)
            alt denied
                RateLimiter-->>Poller: false (stays due, retried next cycle)
            else allowed
                Poller->>NotificationRepository: claim(id, version) [CAS UPDATE]
                alt lost race
                    NotificationRepository-->>Poller: 0 rows updated, skip
                else claimed
                    Poller->>Executor: submit(process(id))
                    Executor->>Worker: process(id)
                    Worker->>Sender: send(context)
                    Sender-->>Worker: SendOutcome
                    Worker->>NotificationRepository: save(DeliveryAttempt)
                    Worker->>Notification: transitionTo(next, reason)
                    Notification-->>Worker: pendingEvent
                    Worker->>Publisher: publishEvent(event)
                    Publisher->>AuditListener: onStatusChanged(event)
                    Note right of AuditListener: same transaction - status,<br/>attempt, and audit row commit atomically
                    AuditListener->>NotificationRepository: save(NotificationStatusEvent)
                end
            end
        end
    end
```

**Cancel** — `POST /notifications/{id}/cancel`

```mermaid
sequenceDiagram
    actor TenantAdmin
    participant Controller
    participant NotificationService
    participant NotificationRepository
    participant Notification
    participant Publisher as ApplicationEventPublisher

    TenantAdmin->>Controller: POST /notifications/{id}/cancel
    Controller->>NotificationService: cancel(id, principal)
    NotificationService->>NotificationRepository: findByIdAndTenantId(id, tenantId)
    NotificationRepository-->>NotificationService: Notification
    NotificationService->>Notification: transitionTo(CANCELLED, reason)
    alt illegal transition (already terminal)
        Notification-->>Controller: throws IllegalStateTransitionException -> 409
    else legal
        Notification-->>NotificationService: pendingEvent
        NotificationService->>NotificationRepository: save(notification)
        NotificationService->>Publisher: publishEvent(event)
        NotificationService-->>Controller: 200 OK
    end
```

**Rate-limit config update** — `PUT /rate-limits/{channel}`

```mermaid
sequenceDiagram
    actor TenantAdmin
    participant Controller
    participant RateLimitService
    participant CeilingRepo as TenantLimitCeilingRepository
    participant RateLimitRepo as TenantRateLimitRepository

    TenantAdmin->>Controller: PUT /rate-limits/{channel}
    Controller->>RateLimitService: setTenantLimit(tenantId, channel, capacity, refill)
    RateLimitService->>CeilingRepo: findByTenantIdAndChannel(tenantId, channel-or-ALL)
    CeilingRepo-->>RateLimitService: ceiling
    alt exceeds ceiling
        RateLimitService-->>Controller: throws -> 400
    else within ceiling
        RateLimitService->>RateLimitRepo: save(TenantRateLimit)
        RateLimitRepo-->>RateLimitService: saved
        RateLimitService-->>Controller: 200 OK
    end
```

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
matching what Postgres would give — without requiring an external service for a reviewer to start
before they can run the app. Tradeoff accepted: H2 isn't a production DB; documented in README
as a "would swap for Postgres in production" limitation.

**No Lombok**
Alternatives: `@Data`/`@RequiredArgsConstructor` etc. Chosen instead: plain getters/setters and
records. A human reviewer reads this code cold, possibly without the Lombok IDE plugin — explicit
code is more reviewable than annotation-generated code they have to trust. Tradeoff accepted:
more boilerplate in entity classes.

**Hibernate `ddl-auto=update`, no Flyway/Liquibase**
Migrations earn their keep when a schema evolves across deployments/environments over time —
that doesn't happen in a single-run build like this. Explicitly documented as a "would use
migrations in production" simplification, not presented as the production-grade choice.

**Maven + wrapper, not Gradle**
Low-stakes; chosen for ubiquity in Spring Boot codebases. The wrapper avoids needing a system
install — confirmed neither Maven nor Gradle is installed locally, but `start.spring.io` is
reachable to generate the wrapped project.

## C.2 Concurrency / Dispatch Architecture

**DB-backed job table + in-JVM scheduler — not Kafka/RabbitMQ/Redis, not a pure in-memory queue**
The brief explicitly excludes "distributed systems or microservices" — an external broker would
be exactly that, plus setup the reviewer would have to run. A pure in-memory queue would lose all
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
