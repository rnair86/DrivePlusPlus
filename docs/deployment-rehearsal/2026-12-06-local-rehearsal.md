# Local deployment rehearsal, 2026-12-06

Base: merged main `f12401f`, plus the listener fix on branch `t3/local-deployment-rehearsal`.

## Verdict

The local deployment works end to end with the fix: seven services ready, event consumers processing, cutover, rollback and roll-forward verified on disposable data. Without the fix no consumer can process a message.

The old release used for the passing run is a **patched baseline** (`15f53d3` plus the same decoding change), not the original pre-DPP-28 build. Rolling back to the original build still starts, but none of its consumers work.

## Fixed: consumers could not decode messages

- Symptom: every typed `@Incoming` method received `io.vertx.core.buffer.impl.BufferImpl`, threw `ClassCastException`, and the message was rejected and lost (no dead-letter queue).
- Cause: in `smallrye-reactive-messaging-rabbitmq` 4.36.0 the incoming payload is always the raw `Buffer`. Its `JsonValueMessageConverter` converts only for `application/json` messages and a `String`, `JsonObject` or `JsonArray` parameter.
- Fix: the eight listener methods take `JsonObject` and `mapTo` their envelope. Producers, topology and envelope classes are unchanged.
- Predates DPP-28 (`c6c4691`). Unit tests called the listeners directly, so they never crossed the broker.
- Tests: broker tests publish with each service's own `DomainEventPublisher` (and, for user events, the outbox relay's raw wire format) into disposable queues and assert the stored result. They failed before the fix ([evidence](evidence/30-broker-tests-red.txt)).
- `JsonObject` holds decimals as doubles, exact only up to about 15 significant digits. `courses.price` and `invoices.amount` are `NUMERIC(10,2)`, and the invoice test uses `99999999.99`. A wider money type would need a different decoding.
- `notification-service` maps no class or enrollment event. One test observes that such an event is acknowledged and stores nothing; another uses a mapped type to show the class-events method decodes and dispatches.
- Not repaired by the fix: messages rejected earlier. The original local data had no users, so nothing was lost there.

Test results: preference 43, notification 41, payment 23 tests, no failures or skips, run uncached. `spotlessCheck quarkusBuild` passed.

## Broker test isolation

Each broker test creates its own database schema, exchange and queues, and removes them afterwards. Measured on disposable volumes that already held rows ([evidence](evidence/50-test-isolation.txt)):

- Two uncached runs left every schema, table, row, queue and exchange unchanged.
- A failing assertion, an application that cannot boot, a `start()` that throws halfway and a failing cleanup step left nothing behind.
- A failing cleanup step is logged but does not fail the build.
- A killed test JVM skips cleanup and leaves `dpp_test_*` objects.
- Older Quarkus tests in these services still use the `public` schema and the real queue names. The full suites left data unchanged in the measured run, but they are not isolated.

The helper and rehearsal scripts require PowerShell 7; Windows PowerShell 5.1 refuses them ([evidence](evidence/55-powershell-prerequisite.txt)), although `-File` there still exits 0. Readiness was rechecked under PowerShell 7 ([evidence](evidence/60-restore-and-readiness.txt)).

## Also found and fixed (local operations files)

| Problem | Fix | Verified |
|---|---|---|
| Old images crash-looped after migration: Flyway `Detected applied migration not resolved locally` ([evidence](evidence/17-rollback-startup.txt)) | `local/docker-compose.rollback.yml` sets `quarkus.flyway.ignore-future-migrations` | old images ready and processing |
| `Wait-ServiceReady` passed on a bare TCP connect, before Quarkus listened | waits for `/q/health/ready` | cutover steps 6 and 9 |
| A retry of "Before the window" overwrote the `pre-dpp28` rollback tags | step 3 refuses an existing tag | guard tripped on repeat |

## Repeat run with the fix

Scripts in `local/rehearsal/`, on disposable volumes `dpp_rehearsal3_*`.

| Check | Result |
|---|---|
| Registration on old release | 16 default preferences, 3 welcome notifications sent |
| Opted-out vs other student | `SUPPRESSED_BY_PREFERENCE` vs `SENT` |
| One opt-out event purged on purpose | in source, missing from cache until bootstrap |
| Cutover steps 1 to 11 | 17 rows, source and cache digests equal including revisions |
| Legacy event replay (no revision, opposite value) | routed, cache unchanged |
| Repeated snapshot | digests still equal |
| After resume | new registration seeds 7 rows; enrollment creates a 249.99 invoice; re-enable reaches the cache |
| Another student's preferences, registering a student | 403 |
| Rollback | digests equal (24 rows) before and after image restore; opt-out made on the old release reached the cache |
| Roll-forward with revision bump | digests equal including revisions; all five opt-outs kept |
| Appointment and test events | appointment notified to both parties; test notification suppressed by the opt-out made on the old release |
| Consumer failures in application logs | 0 |

Evidence: [phase 1](evidence/40-fixed-phase1.txt), [cutover](evidence/41-fixed-phase2.txt), [rollback and roll-forward](evidence/42-fixed-phase3.txt), [appointment and test](evidence/43-appointment-test-events.txt).

## Image IDs (notification / preference)

| Tag | IDs | What |
|---|---|---|
| `old-release` | `792ef2d35eeb` / `325d3ccb84c1` | original `15f53d3`, consumers broken |
| `old-patched` | `05d559de2229` / `04b7f7916c50` | `15f53d3` plus decoding fix; `pre-dpp28` in the passing run |
| `dpp28-unfixed` | `b6510736b1ab` / `3c95ec572f01` | merged main, consumers broken |
| `dpp28`, `latest` | `201b2f267358` / `32841efc2566` | with fix; running now |

`payment-service` `latest` (`6faacd5d99db`) includes the fix.

## Earlier run without the fix

Seven services deployed on the existing volumes; identity migrated 1.1.0 to 1.2.0 (`suppressed_at`) through normal Flyway. Registration seeded nothing, the cache stayed empty and enrollment created no invoice. The original `old-release` images were rolled back to and forward from with the Flyway overlay.

## Fixed: queued messages were lost on broker recreation

- Cause: the compose file set no hostname, so RabbitMQ used a new `rabbit@<container id>` data directory for every container. The original volume holds nine of them. This predates the branch; the rehearsal recreated the broker several times, and the first inventory had shown no queued messages.
- Fix: `hostname: ${RABBITMQ_HOSTNAME:-dpp-rabbitmq}`.
- Proved on a disposable broker (own project, container, port and volumes), with a persistent message published to a durable queue and confirmed ([evidence](evidence/70-broker-identity.txt)):
  - old compose file: after recreation the queue does not exist;
  - fresh volume with the fix: same node name, and the same message survives two recreations;
  - old volume, default hostname: nothing is recovered, and the old directory stays;
  - old volume, `RABBITMQ_HOSTNAME` set to the old hostname: the old message is back and survives two recreations.
- Not applied to the running broker. Its next infrastructure `up` from this branch moves it to a new node unless [node identity](../../local/rabbitmq/node-identity.md) is followed first. All its queues were empty.
- Not proved: a RabbitMQ version upgrade on a kept identity, or more than one message and queue.

## Remaining limits

- `payment-service` can log `SRMSG00019` once at startup (`PaymentReminderJob` runs before the emitter is wired). Seen twice, predates this change, not fixed.
- A failed message is still discarded: there is no dead-letter queue.
- When a brand-new RabbitMQ volume is initialising, `docker exec rabbitmqctl` runs as root and can create a root-owned Erlang cookie that stops the broker. Wait for `Server startup complete` in the log first. The rehearsal scripts' queue wait does not.
- A fresh checkout has no `privateKey.pem` (gitignored), so login returns 500 until it is provided as `user-service/README.md` describes.
- Delivery uses the logging stubs; no real provider was contacted.

## Environment left behind

- Running on the original volumes `local_pgdata` and `local_rabbitmq_data`: PostgreSQL, RabbitMQ, Traefik, seven services with the fix, no bootstrap admin ([evidence](evidence/44-restore-normal.txt)).
- Original data unchanged: sorted data-only dumps hash the same before and after ([evidence](evidence/45-existing-data-after.txt)).
- `dpp_postgres` and `dpp_rabbitmq` were recreated several times to switch volumes.
- Kept: volumes `dpp_rehearsal_*`, `dpp_rehearsal2_*`, `dpp_rehearsal3_*`; the image tags above; the worktree `.t3/worktrees/DrivePlusPlus/dpp-old` (detached at `15f53d3`, with the baseline patch uncommitted).

| What | URL |
|---|---|
| Gateway | http://localhost:8000 |
| Traefik dashboard | http://localhost:8088/dashboard/ |
| Services (user, course, appointment, test, payment, preference, notification) | http://localhost:8080 to 8086 |
| RabbitMQ management | http://localhost:15672 |
