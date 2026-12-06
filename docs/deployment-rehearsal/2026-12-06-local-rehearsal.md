# Local deployment rehearsal, 2026-12-06 (merged main `f12401f`)

## Verdict

The platform deploys but does not work: all seven services start and answer HTTP, and no event consumer can process a message. Do not treat DPP-28, or any event-driven feature, as deployed.

## Blockers

### 1. Every consumer fails to deserialize (open, runtime defect, not changed)

Each typed `@Incoming` method receives `io.vertx.core.buffer.impl.BufferImpl` and throws `ClassCastException`. The message is rejected. No dead-letter queue is configured, so it is lost.

| Listener | Observed live | Effect |
|---|---|---|
| preference `UserRegisteredListener` | old release | registration seeds no preferences |
| notification `DomainEventListener` (user, class) | old and new | no notification sent or logged |
| notification `DomainEventListener` (appointment, test, payment) | not triggered, same signature | same |
| notification `PreferenceUpdatedListener` | old and new | preference cache stays empty |
| payment `EnrollmentCreatedListener` | new | enrollment creates no invoice |

- Published messages carry `content_type=application/json`. The repository has no `MessageConverter`, and Quarkus requires a `JsonObject` parameter plus `mapTo` for custom classes.
- Not introduced by DPP-28: the signatures date to `c6c4691`. Unit tests call the listeners directly, so they never cross the broker.
- Proposed fix (needs approval): change the eight listener methods to take `JsonObject`, and add one broker-backed test per service. After the fix, a snapshot repairs the preference cache. Rows never seeded and invoices never created are not repaired by it.

### 2. Rollback by image failed at startup (fixed in local files)

Both pre-DPP-28 images crash-looped: `FlywayValidateException: Detected applied migration not resolved locally` (1.1.0 for preferences, 3.0.0 for notification). `quarkus.flyway.ignore-future-migrations` defaults to false. `local/docker-compose.rollback.yml` sets it for those two services; with it both old images became ready.

### 3. Readiness helper passed before the service was up (fixed)

`Wait-ServiceReady` treated a TCP connect as ready, but Docker accepts connections before Quarkus listens. Cutover step 6 failed with `Expected Flyway 1.1.0 ... found '1.0.0'`. It now waits for HTTP 200 from `/q/health/ready`.

### 4. A retry overwrote the rollback target (fixed)

Re-running "Before the window" after a failed cutover tagged the new images as `pre-dpp28`. This happened during the rehearsal; the tags were restored from `old-release`. Runbook step 3 now refuses to overwrite an existing tag.

### Smaller items

- A fresh checkout has no `privateKey.pem` (gitignored), so login returns 500. It was copied from the primary checkout, as `user-service/README.md` describes. The key is baked into the local user-service image.
- Once, `payment-service` logged `SRMSG00019` at startup (`PaymentReminderJob` ran before the emitter was wired). Not reproduced.

## What was run

| Step | Command | Result |
|---|---|---|
| Build | `.\gradlew.bat quarkusBuild -x test`, `docker compose -f local/docker-compose.services.yml build` | success, seven images |
| Deploy on existing volumes | `docker compose ... up -d` (services, gateway) | seven `/q/health/ready` 200; identity migrated 1.1.0 to 1.2.0 (`suppressed_at`) |
| Gateway negatives | unauthenticated GETs, unknown login, snapshot | 401, 422, 404 (not routed) |
| Old release | `local/rehearsal/phase1-old-release.ps1` | admin login and three registrations succeeded; stopped waiting for seeded preferences (blocker 1) |
| Cutover | `local/rehearsal/phase2-cutover.ps1` | first run stopped at step 6 (blocker 3); second run completed 1 to 9, step 10 failed: source 1 row, cache 0 |
| Rollback, roll-forward | `local/rehearsal/phase3-rollback-rollforward.ps1` (second run: `from-rollback-4`) | see below |

Authenticated gateway writes that succeeded: admin and student login, student and instructor registration, preference updates, course, batch and enrollment creation.

Phase scripts need `REHEARSAL_PASSWORD`, `REHEARSAL_STATE` (a directory outside the repository) and, for phase 1, `REHEARSAL_RABBIT_AUTH`. Phases 1 to 3 run on disposable volumes through `local/rehearsal/docker-compose.isolated.yml`.

## Rollback and roll-forward results

| Stage | notification / preference image | Source opt-outs (revision) | Cache rows | Comparison |
|---|---|---|---|---|
| New release | `b6510736b1ab` / `3c95ec572f01` | 3 (r1) | 0 | failed |
| Rolled back | `792ef2d35eeb` / `325d3ccb84c1` | 3 (r1) | 0 | failed |
| Opt-out added on old release | same | 4 (r1) | 0 | not run |
| Rolled forward, revisions advanced | `b6510736b1ab` / `3c95ec572f01` | 4 (r2) | 0 | failed (snapshot published 4) |

The first cutover run built the new images as `f35f3b72bc93` / `83fcc282ea67`; the second rebuilt the same commit as the IDs above. The old images were built from `15f53d3`.

## Not verified

- Cache equals source, at any stage.
- Opt-out retention in the cache across replay or bootstrap, and the legacy-event replay.
- Any notification delivery or log entry (senders are logging stubs; no real provider was contacted).
- Invoice and payment calls, preference re-enable, and authenticated authorization negatives (one user acting on another).
- Resume after cutover or rollback (step 11) as written.

## Environment left behind

- Running on the original volumes `local_pgdata` and `local_rabbitmq_data`: PostgreSQL, RabbitMQ, Traefik and all seven services (new release), no bootstrap admin configured.
- Original data unchanged: a sorted data-only dump of all seven databases hashes the same before and after (identity, course, appointment, test, payment 0 rows; preferences 21; notification 11). Schema changes: Flyway migrations only.
- Restarts: `dpp_postgres` and `dpp_rabbitmq` were recreated twice (to the disposable volumes and back); application containers were recreated several times.
- Kept for inspection: volumes `dpp_rehearsal_pgdata` and `dpp_rehearsal_rabbitmq_data`, image tags `old-release`, `pre-dpp28`, `dpp28`, and the detached worktree `.t3/worktrees/DrivePlusPlus/dpp-old`.

| What | URL |
|---|---|
| Gateway | http://localhost:8000 |
| Traefik dashboard | http://localhost:8088/dashboard/ |
| Services (user, course, appointment, test, payment, preference, notification) | http://localhost:8080 to 8086 |
| RabbitMQ management | http://localhost:15672 |
