# CLAUDE.md

Guidance for Claude Code (and any other AI assistant) working in this repository.

## What this is

A multi-tenant notification service (Spring Boot) — multi-channel sends (email/SMS/push/in-app),
tenant-defined templates with variable substitution, scheduled + immediate sends, per-tenant rate
limiting, retries with backoff, delivery tracking/audit trail, bounded-worker-pool concurrent
dispatch with per-tenant fairness, dedup on retry. See `Multi-tenant Notification Service.pdf`
for the original requirements brief.

Full design is in `DECISIONS.md` (what was chosen and why, including design-pattern rationale)
and the original planning document referenced in `dev-notes/` (raw planning transcript/plan
file, kept per the project's "include all raw files used during development" guideline).
Read `DECISIONS.md` before changing an existing architectural choice — if you disagree with one,
say so and update the log, don't silently diverge from it.

## Build & run

```
./mvnw clean compile     # build
./mvnw test               # unit + integration tests
./mvnw spring-boot:run    # run locally on :8080 (H2 file DB at ./data/notifications)
```

H2 console (dev only): `http://localhost:8080/h2-console`, JDBC URL
`jdbc:h2:file:./data/notifications`, user `sa`, no password.

Seeded accounts (see `SeedDataRunner`): a platform admin and a demo tenant admin — credentials
in `README.md`.

## Conventions

- **No Lombok.** Plain getters/setters on entities, Java `record`s for DTOs/value objects. Code
  should be readable without an IDE plugin.
- **No Flyway/Liquibase.** Hibernate `ddl-auto=update` from entity annotations — a deliberate,
  time-boxed simplification (see `DECISIONS.md`), not an oversight. Don't "fix" this by adding
  migrations unless asked.
- **Tenant scoping always comes from the authenticated principal**, never from a client-supplied
  path/body tenant id. Any new tenant-scoped endpoint must resolve `tenantId` via
  `AppUserPrincipal.requireTenantId()`, not a request parameter — this is the IDOR/tenant-spoofing
  defense.
- **Status transitions only happen through `Notification.transitionTo(...)`.** Don't set
  `Notification.status` directly anywhere else — the rich-enum state machine
  (`NotificationStatus.canTransitionTo`) is the single point of truth, by design.
- **New channel / backoff strategy / rate limiter / fairness policy / validation rule** must be
  addable with **zero edits to `DispatchWorker`, `NotificationPoller`, or `NotificationService`** —
  the dispatch core never learns about variants. If a change requires touching those classes to add
  a variant, something is wrong with the abstraction — stop and reconsider rather than pushing
  through. How a variant is *selected* depends on injection style (see `DECISIONS.md` →
  "Two extension shapes"): the `List`-injected strategies (`ChannelSender`, `NotificationValidator`)
  are genuinely *add a class and you're done*; the single-bean strategies (`BackoffStrategy`,
  `RateLimiter`, `JobSelectionStrategy`, `TemplateRenderer`) are *swap the active bean* — a second
  `@Component` of the same type needs `@Primary`/`@Qualifier` or it won't start.
- Package layout is by feature/domain (`tenant`, `template`, `channel`, `notification`,
  `dispatch`, `delivery`, `ratelimit`, `user`, `common`), not by technical layer.

## Testing

- Unit tests for pure logic (renderers, backoff, token bucket, state-transition table, fairness
  query logic) — no Spring context.
- Integration tests (`@SpringBootTest` + `MockMvc`, H2, `test` profile) for REST flows, RBAC/
  tenant isolation, and end-to-end dispatch (poll → send → status), using Awaitility to wait on
  the background scheduler rather than sleeping fixed durations.
- Every new core flow needs a test before being considered done — this is an explicit
  requirement, not a nice-to-have.

## Working agreement for this repo

- Commit at meaningful checkpoints (end of each build phase, not one giant commit) — multiple
  commits are expected.
- Update `DECISIONS.md` at the time a decision is made, not retroactively.
- Don't reach for distributed-systems tooling (Kafka/RabbitMQ/Redis/multi-service splits) — the
  brief explicitly excludes this; the dispatch engine is intentionally a DB-backed queue + bounded
  in-JVM thread pool.
