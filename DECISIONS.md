# Decisions Log

For every meaningful choice made while building this service: what was chosen, what else was
considered, and why. Started during planning, updated as decisions are actually made — not
written retroactively. See `CLAUDE.md` for working conventions and the original plan
(`dev-notes/`) for the full design.

## Infrastructure & Stack

**Database: H2 — over SQLite, PostgreSQL, MySQL**
Alternatives considered: SQLite (zero setup, file-based), PostgreSQL (production-realistic),
MySQL. The brief requires bounded worker pools doing *concurrent* dispatch with per-tenant
fairness "under load" — many threads issuing concurrent UPDATEs to the same `notification`
table. SQLite's single-writer model serializes (or `SQLITE_BUSY`s) concurrent writers even in
WAL mode, which would force defensive retry-on-busy logic that has nothing to do with the actual
problem being demonstrated. H2 gives real JDBC row-level locking semantics within a single JVM —
matching what Postgres would give — without requiring an external service for a grader to start
before they can run the app. Tradeoff accepted: H2 isn't a production DB; would swap for
Postgres in a real deployment.

**No Lombok**
Alternatives: `@Data`/`@RequiredArgsConstructor` etc. Chosen instead: plain getters/setters and
records. A grader reads this code cold, possibly without the Lombok IDE plugin — explicit code
is more reviewable than annotation-generated code they have to trust. Tradeoff accepted: more
boilerplate in entity classes.

**Hibernate `ddl-auto=update`, no Flyway/Liquibase**
Migrations earn their keep when a schema evolves across deployments/environments over time —
that doesn't happen in a single-run 48-hour take-home. Documented here as a "would use
migrations in production" simplification, not presented as the production-grade choice.

**Spring Boot 3.5.15 (latest stable 3.x), not the 4.x line**
Initializr's default was Spring Boot 4.1.0. Deliberately pinned to the latest stable 3.x instead
— a major-version bump carries a higher chance of subtle API drift from well-established Spring
Security/Data JPA idioms within a 48-hour budget where every hour matters; 3.5.x is a fully
supported, current release with no such risk.

**Maven + wrapper, not Gradle**
Low-stakes; chosen for ubiquity in Spring Boot codebases. The wrapper avoids needing a system
install — neither Maven nor Gradle was installed locally, but `start.spring.io` was reachable to
generate the wrapped project.

## Concurrency / Dispatch Architecture

**DB-backed job table + in-JVM scheduler — not Kafka/RabbitMQ/Redis, not a pure in-memory queue**
The brief explicitly excludes "distributed systems or microservices" — an external broker would
be exactly that, plus setup a grader would have to run. A pure in-memory queue would lose all
pending-job state on restart, conflicting directly with "delivery state transitions... should be
persisted with an audit trail": an in-memory queue's contents aren't durable or auditable the
moment the process restarts. The DB table is simultaneously the queue, the durability mechanism,
and the audit trail's anchor point. Tradeoff accepted: polling has inherent latency (~poll
interval) versus a push-based broker — acceptable at this scale.

**Optimistic locking (`@Version` + conditional UPDATE) — not pessimistic `SELECT ... FOR UPDATE` or a distributed lock**
A pessimistic lock held while deciding "should I dispatch this" would serialize the poller
unnecessarily and risk contention under the exact "high volume...concurrently" scenario the
brief calls out. The CAS-style conditional update (`UPDATE ... WHERE id=? AND version=?`) is a
single fast statement: 0 rows affected means another thread already won, no blocking, no
deadlock risk — the standard idempotent-claim pattern for a job-queue table. This is also the
primary mechanism preventing duplicate delivery on retry, not an afterthought bolted on later.

**Rate limit checked *before* claiming a row — not after claiming, not as a `ChannelSender` Decorator**
If the check happened after claiming, a throttled job would still flip to `IN_PROGRESS`, occupy
a worker thread, and need to be un-claimed — extra state churn and a window where a row looks
in-flight when it isn't. Checking first means a throttled tenant's jobs simply stay
`PENDING`/`RETRY_SCHEDULED`, untouched — which is also what makes per-tenant fairness work: a
throttled tenant can't crowd out others by occupying worker slots it can't use. (See the pattern
note below for why Decorator specifically was rejected here.)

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

**Plain `Long tenantId`/`templateId`/etc. columns — not `@ManyToOne` JPA relationships**
Every cross-entity reference (e.g. `AppUser.tenantId`, later `Notification.templateId`) is a
bare foreign-key column, not a managed JPA association. The dispatch path is the highest-traffic,
highest-concurrency code in this service, and `@ManyToOne`/lazy-loading introduces N+1 query
risk and session-affinity gotchas (`LazyInitializationException` across thread boundaries) that
are easy to trip over in a background worker thread. A plain id column plus an explicit
repository lookup when the related entity is actually needed is more verbose but behaves
predictably under concurrency. Tradeoff accepted: Hibernate won't generate FK constraints for
these columns automatically (consistent with the already-accepted "no migrations" tradeoff
above) — referential integrity is enforced in the service layer instead.

**Rate-limit cache invalidation via an event, not a direct method call**
`TokenBucketRateLimiter` caches a resolved `TokenBucket` per (tenant, channel) so "high volume"
dispatch isn't paying a DB round-trip per notification just to check the rate limit. When
`RateLimitService` updates a tenant's limit or a platform ceiling, the cached bucket needs to be
evicted so the new value takes effect. A direct call from `RateLimitService` into
`TokenBucketRateLimiter` would create a circular constructor dependency (the limiter already
depends on the service to resolve limits on a cache miss). Publishing a
`RateLimitConfigChangedEvent` that `TokenBucketRateLimiter` listens for breaks the cycle the same
way the audit-trail Observer does elsewhere — Spring's event bus, not a getter/setter cycle.
Tradeoff accepted: a config change resets that bucket to full capacity rather than smoothly
adjusting it — config changes are rare admin actions, so this is a non-issue in practice.

## Design Pattern Choices

**Strategy — `ChannelSender`, `BackoffStrategy`, `RateLimiter`, `JobSelectionStrategy`, `TemplateRenderer`**
Alternative: a single class per concern with internal `if`/`switch` branching per
channel/algorithm. Each of these five is independently likely to need a second implementation
(new channel, new backoff curve, smarter rate limiter, priority-aware fairness, a
Mustache-backed renderer) — Strategy is the standard answer for "swap the algorithm without
touching the caller," and directly serves extensibility: each is addable via one new class +
Spring component scanning, with zero edits to `DispatchWorker`/`NotificationPoller`.

**Template Method — `AbstractMockChannelSender`**
Alternative: four independent `ChannelSender` implementations, each reimplementing
failure-marker detection and the random-failure-rate logic. That logic is identical across all
four mock senders — duplicating it four times is exactly the case Template Method exists to
avoid; subclasses only supply `channel()` and a cosmetic delay.

**Chain of Responsibility — `NotificationValidator`**
Alternative: one growing `validate()` method in `NotificationService` with sequential `if`
checks. Validation rules for a send request accrete over a project's life (today: template
exists, variables present, channel enabled, recipient format; tomorrow: a per-tenant
daily-volume cap, a denylist...) — each new rule should be one new class, not a new branch in an
already-long method.

**Observer (`ApplicationEventPublisher`) — status-change side effects**
Alternative: `DispatchWorker` calls `auditRepository.save(...)` directly, inline. Decoupling "a
status changed" from "what happens as a result" means today's one listener (the audit trail) and
tomorrow's natural addition (a tenant webhook callback, an internal alert on `DEAD_LETTER`) are
purely additive. Deliberately used a **synchronous** `@EventListener`, not
`@TransactionalEventListener(AFTER_COMMIT)`, for the audit listener specifically — "persisted
with an audit trail" reads as a consistency guarantee, so the audit row must commit atomically
with the status change, not as a best-effort afterthought. `AFTER_COMMIT` async listeners are the
right tool for genuinely optional side effects (a future webhook) — not for this one.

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
worker thread already occupied). Rejected in favor of an explicit `RateLimiter` check in the
poller, before claiming. Recorded here as a real alternative that was weighed, not an oversight.

**Acknowledged non-extensible point: `Channel` is a closed enum, not a string-keyed registry**
Adding a channel still means one new enum constant touched in one place. Trades a little
extensibility for compile-time-checked exhaustive `switch`es on a set of values that changes
rarely and deliberately (a real product decision, not a runtime plug-in scenario).

## Data & API Decisions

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
mode than the API surfacing exactly which rows were rejected while proceeding with the rest — the
conventional pattern for real bulk-ingestion APIs (bulk email/SMS providers all work this way),
and it avoids forcing a full batch resubmission over one typo.

**Per tenant+channel rate-limit granularity — not per-tenant-only**
Channels have very different real-world cost/throughput profiles (SMS is slow/expensive per
message; in-app is cheap and fast) — a single per-tenant number would force one limit to fit all
four channels. Per-tenant+channel (with an optional "ALL channels" fallback row) reflects that
reality and matches how rate limits work in real notification platforms.

**Idempotency-key race is resolved at the DB constraint, not just the existence check**
The "does this key already exist" lookup in `NotificationService.send()` has an inherent
check-then-act race: two truly concurrent requests with the same key can both pass the check
before either commits. Rather than adding a lock to close the window, `send()` catches the
`DataIntegrityViolationException` from the `(tenant_id, idempotency_key)` unique constraint and
re-fetches the row the other request just created — the loser of the race still gets back the
correct, single resource instead of an unhandled 500. The unique constraint is the actual
source of truth for "exactly one row per key"; the upfront lookup is just a fast path that
avoids unnecessary validation work on the common (non-racing) case.

**Idempotency key is optional and client-suppliable; server generates one if omitted**
Supports both calling styles: a client that wants to safely retry its own HTTP call without
double-creating a notification (supplies a key) and one that just wants a one-off send without
thinking about it (server generates a key — uniqueness is still enforced internally, but there's
no meaningful "retry" to dedupe against since the client never repeats the call).

**`NotificationValidator` chain holds only per-recipient rules; tenant/channel checks are upfront guard clauses**
The original sketch put template-exists, tenant-active, channel-enabled, variables-present, and
recipient-format all in one chain. Tenant-active and channel-enabled don't depend on the
recipient at all — for a bulk send, running them per-recipient would mean identical, redundant
DB lookups N times, and worse, a suspended tenant would show up as the *same rejection reason
repeated N times* in the response instead of one clear top-level 403. They're now ordinary guard
clauses in `NotificationService` that abort the whole request/batch once, upfront. The chain
itself holds exactly the rules whose outcome actually varies per recipient (required-variables,
recipient-format) — a better-justified scope for Chain of Responsibility than the original
omnibus version, and it's still where a future per-tenant volume cap or denylist rule would go.

**Recipient format validation is skipped for a recognized failure-injection marker**
SMS recipients must match a phone-number-shaped regex, which can't embed a readable string like
`failtransient`. Rather than weakening the regex for everyone, `RecipientFormatValidator` checks
for the marker first and short-circuits format validation when present — keeping one uniform
failure-injection convention across all four channels instead of a different trick per channel.

**Channels are mocked/simulated, not real provider integrations**
No SendGrid/Twilio/FCM accounts, no API keys to manage, and no external dependency for a grader
to provision. Mock senders support deterministic failure markers (recipient containing
`failtransient`/`failpermanent`) plus a configurable random transient-failure rate, so
retry/backoff logic is actually exercisable in tests and in a live demo.

**Only `TENANT_ADMIN` submits sends — no separate API-key/sender role**
The brief names exactly two roles (platform admin, tenant admin). Adding a third
sender-principal concept would be solving an integration problem (machine-to-machine auth) the
brief never raised, at the cost of a wider RBAC surface than what was asked for.

**Auth is HTTP Basic with seeded users**
The brief explicitly excludes "advanced authentication (OAuth, SSO, MFA)." HTTP Basic plus
`BCryptPasswordEncoder` and method-level `@PreAuthorize` is the simplest mechanism that still
demonstrates real role enforcement, without building token-issuance machinery the brief didn't
ask for.
