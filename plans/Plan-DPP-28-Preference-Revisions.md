# Plan: DPP-28 Apply preference updates only when their revision advances

## Brief Description

`notification-service` caches notification preferences from `preference.updated` events and applies them in arrival order, so a replayed old enable can undo a newer opt-out. Add a per-key revision to the producer (`notification-preference-service`) and the consumer cache (`notification-service`). The producer advances the revision atomically with each explicit write and puts the stored revision and state in the event. The consumer applies an event only when its revision is higher than the cached one.

## Implementation Strategy

Producer (`notification-preference-service`):
- Flyway `V1.1.0`: `ALTER TABLE notification_preferences ADD COLUMN revision BIGINT NOT NULL DEFAULT 1`. Existing rows start at revision 1; the revision of a row is the number of explicit writes plus the seed.
- `NotificationPreference` gets `revision: Long = 0` (0 means "not yet stored"). The repository `upsert` becomes one native `INSERT ... ON CONFLICT (user_id, event_type, channel) DO UPDATE SET ..., revision = notification_preferences.revision + 1 RETURNING ...`. The row lock taken by the conflict path serialises concurrent writers, so revisions are distinct and increasing, and the returned row is exactly the state this write stored.
- New repository `setEnabled` does the same for the toggle and keeps stored quiet hours inside the SQL (no read-modify-write), replacing the stale `findOne` + `upsert` in `TogglePreferenceUseCase`.
- Events are built from the returned row: payload gains `revision`. Quiet hours are not added (DPP-26 / DPP-47 own that and are out of scope).
- `insertIfAbsent` (registration seeding) is unchanged: it inserts revision 1, never overwrites, and publishes nothing, as today.
- Authoritative bootstrap without cross-service DB access: new `PublishPreferenceSnapshotUseCase` publishes one `preference.updated` event per existing row carrying its stored revision and state, triggered by an ADMIN-only `POST /api/v1/preferences/snapshot`, called directly on the service port 8085 (the path is not routed by the gateway). A returned count only proves submission; cache synchronisation is proved by the explicit verification queries. It is idempotent because the consumer ignores equal revisions, and safe against concurrent writes because a stale snapshot has a lower revision.

Consumer (`notification-service`):
- Flyway `V3.0.0` (V1/V2 already exist in this service): `ALTER TABLE preference_cache ADD COLUMN revision BIGINT NOT NULL DEFAULT 0`. All existing cache rows (including opt-outs) become revision 0 and stay in effect.
- `PreferenceUpdatedPayload.revision` defaults to 0, so legacy events deserialise as revision 0.
- `PreferenceCacheRepository.upsert` becomes a single `INSERT ... ON CONFLICT DO UPDATE ... WHERE EXCLUDED.revision > cache.revision OR (EXCLUDED.revision = 0 AND cache.revision = 0)` and returns whether it applied. Revisioned entries are never overwritten by legacy events; legacy events keep today's arrival-order behaviour only for keys that have never seen a revision, so legacy events are not lost before the bootstrap inside the maintenance cutover. Duplicate and older revisions are no-ops; concurrent deliveries resolve in SQL to the highest revision.

Rollout (documented in `local/`): a maintenance cutover, not a rolling deploy. Pause preference mutations and all event producers, drain the queues, deploy both services, bootstrap with the snapshot, verify exact keys/revisions/state by checksum, then resume. Coordinated rollback and roll-forward-after-rollback (monotonic revision bump, never a column reset) are defined there. Database compatibility (additive columns) is distinguished from runtime compatibility (mixed old/new versions are unsafe).

## Follow-up Review Fixes (after first review, commit 08e5f0e)

1. P1 events escaping before commit: `RabbitMqEventPublisher` (producer infrastructure) now buffers events in the JTA transaction and sends them only in an after-completion callback when the transaction committed. Rolled-back and commit-time-failed transactions emit nothing, so revisions that never committed are never observed. Core and application layers stay pure. Post-commit send failure is non-durable and stays a DPP-9 concern (a later write has a higher revision, and the snapshot repairs the cache; no revision collision is possible). Tests use the real use-case beans and real JTA: multi-item rollback, commit-time failure, event-after-commit, then a committed opt-out reusing the rolled-back revision, replayed through the consumer's conditional statement.
2. P1 rollout: replace the rolling-deploy instructions with a maintenance cutover, coordinated rollback and replay rules; add regression tests for the legacy/rollout contract (legacy event before bootstrap, snapshot at an unchanged revision is ignored, monotonic bump repairs it, column defaults for pre-migration rows).
3. Low: fix the snapshot HTTP test pre-snapshot wait (2 events, assert count); remove unused `NotificationPreferenceMapper.toEntity`; correct plan facts (consumer migration V3.0.0, snapshot is service-direct port 8085).

## Follow-up Review Fixes, round 2 (after commit 179952d)

1. High: the publisher dispatched directly whenever the status was not ACTIVE, which leaked from MARKED_ROLLBACK, ROLLING_BACK and ROLLEDBACK transactions. Now: NO_TRANSACTION sends directly, ACTIVE buffers until commit, every other state drops the event with a log line. New real JTA/broker tests mark the transaction rollback-only before the use case runs and before a direct publisher call, and prove no message and no committed row; the four earlier tests stay. The new tests are shown failing against the 179952d publisher and passing with the fix.
2. High: runbook deadlock. `notification-preference-service` is the only consumer of `preferences.q.user-events`, so it stays running (mutations blocked) while the upstream producers (user, course, appointment, test, payment) are stopped and the registration queue drains; `notification-service` is the only consumer of the `notif.q.*` queues and stays running until those drain. The pre-cutover drain (old delivery still active) is separated from the paused interval that starts only when both old services are stopped and every queue is verified empty. Mechanism for no processing against unbootstrapped state: all upstream producers stay stopped, the domain queues are re-checked empty immediately before the new `notification-service` starts, the new `notification-preference-service` publishes the snapshot first so the new consumer's first and only work is the snapshot; if any domain queue is non-empty at that point the procedure aborts and rolls back. Same structure for rollback.
3. Medium: rollback verification. A final authoritative snapshot is run while both new services are healthy and paused, before the stop, so seeded keys without cache events do not cause a false mismatch; the full count/checksum comparison is then valid. The roll-forward bump stays monotonic.
4. Medium: operator-only snapshot access. `local/docker-compose.maintenance.yml` re-binds the direct service ports to 127.0.0.1; the runbook requires an operator-only host, quiesced publisher ports, the ADMIN token fetched before `user-service` stops (15 minute TTL, checked before use, safe renewal by a brief gateway-blocked `user-service` start), and PowerShell functions instead of string shorthands. Commands were executed against the running local broker and database.
5. Low: stale plan wording and checklist corrected (V3.0.0, ADMIN endpoint accepted).

## Follow-up Review Fixes, round 3 (after commit b832ce5; runbook and plan only, no runtime change)

Product code is cleared; these are documentation corrections found by the parent and the Antigravity review.

1. Fail-open verification: `Invoke-Psql` now uses `ON_ERROR_STOP` and throws on a non-zero native exit code; `Get-StateDigest` requires exactly one `count hash` result with a non-zero count; digest comparison goes through `Assert-SameDigest`. Validated with a missing database, a failing query, an empty table and a valid live comparison.
2. Packaging: `local/Dockerfile.service` copies `build/quarkus-app`, so the runbook builds both fast-jars (`quarkusBuild -x test`) for the intended release before the window. Rollback never checks out an old revision: the images running before the cutover are tagged `pre-dpp28` by image ID and restored with `--no-build`, and the new images are tagged `dpp28` so roll-forward is deliberate. The maintenance overlay stays in place because no checkout is needed.
3. user-service runs `dpp-outbox` every 2 seconds, so it can publish without an HTTP request. The runbook drains the identity outbox (pending, unsuppressed rows) while user-service still runs, before stopping it, and token renewal applies the domain-queue gate again.
4. Port check restricted to the compose project's containers (not Traefik 8088); native docker commands fail closed; bounded readiness waits check the port and the expected Flyway version.
5. Status distinction (see Verification status below): only individual helper commands, the overlay and the packaging were exercised; the full cutover and rollback were never run.

## Verification status of the runbook

- Exercised individually against the live local broker and database: the helpers, the digest comparison, the overlay (`docker compose config`), the Flyway version query.
- Not exercised: stopping/starting services, building and retagging images, the snapshot call against a running service, the full cutover, the full rollback and roll-forward. These remain unverified.

## Impacted Services

- `notification-preference-service`: migration, entity, mapper, model, repository, use cases, new snapshot use case and ADMIN endpoint, event payload, tests.
- `notification-service`: migration, entity, model, repository, `UpdatePreferenceCacheUseCase`, listener payload, tests.
- `docs/system-design/driving-school-system-design.md` (event contract and rollout), `local/preference-revision-rollout.md` and `local/docker-compose.maintenance.yml` (loopback-only port binding for the window).
- Not touched: `dpp-commons`, `dpp-outbox`, other services, DPP-9 outbox adoption, quiet hours.

## Architecture Justification

- A conditional upsert in the database is the only approach that is correct under concurrency without optimistic-lock retry loops or application locks; it needs no new dependency.
- A per-key revision (not a global sequence or timestamp) matches the cache key and is monotonic by construction from the row lock; timestamps could tie or skew across instances.
- Bootstrap through the producer's own authoritative data respects database-per-service; the alternative of reading the producer DB from the consumer is forbidden. A trigger endpoint was chosen over a startup hook because the direct emitter is not guaranteed ready at startup, and the endpoint is explicit and repeatable. The parent accepted the ADMIN endpoint as the bootstrap mechanism.
- Legacy-as-revision-0 keeps one rule for both formats and preserves existing opt-outs.

## Risk Assessment

- Events are now sent only after commit (superseding the first-draft risk of events escaping before commit). A post-commit send failure is non-durable; a later write has a higher revision and the snapshot repairs the cache. Durable delivery stays DPP-9.
- Race: a snapshot event with revision r that is delayed behind a write r+1 is ignored (correct). A legacy event arriving after bootstrap is ignored (correct); before bootstrap it applies as today.
- `quiet hours` not revisioned until DPP-26/47 ship; revision still advances when only quiet hours change.
- Native SQL bypasses the persistence context; callers must not hold a stale entity for the same key in the same transaction.
- Snapshot endpoint publishes every row in one request; acceptable for a driving school scale, repeatable on failure.
- ADMIN role must be present in the JWT `groups` claim (user-service issues it).

## Execution Checklist

Round 3 (docs only):
- [x] Runbook helpers fail closed; helper validation run and saved
- [x] Packaging, image retag, rollback-by-image, outbox drain, port check, readiness waits in the runbook
- [x] System design wording matches; verification status stated honestly
- [x] Commit

Round 2:
- [x] Publisher: dispatch only on NO_TRANSACTION, buffer on ACTIVE, drop otherwise
- [x] Rollback-only real JTA/broker tests; run against 179952d publisher (fail) then fixed (pass)
- [x] Rewrite runbook (queue ownership, drain vs pause, rollback, snapshot-before-stop, token, operator-only ports, PowerShell functions) and run its commands against the local stack
- [x] `local/docker-compose.maintenance.yml` loopback ports, validated with `docker compose config`
- [x] System design text matches the runbook
- [x] Uncached suites, spotless/build, diff check; save evidence
- [x] Commit

Follow-up:
- [x] After-commit event dispatch in producer `RabbitMqEventPublisher`
- [x] Real JTA tests: multi-item rollback, commit-time failure, no event before commit, committed update after rollback and consumer replay
- [x] Consumer legacy/rollout regression tests
- [x] Rewrite `local/preference-revision-rollout.md` (cutover, verification, rollback, roll-forward) and system design text
- [x] Fix snapshot HTTP test wait; remove `toEntity`
- [x] Targeted tests, uncached suites, spotless/build, diff check; save results
- [x] Commit

Original:

- [x] Start infra (`docker compose -f local/docker-compose.infrastructure.yml up -d`)
- [x] Producer: migration V1.1.0, entity/model/mapper revision
- [x] Producer: atomic `upsert` and `setEnabled` with RETURNING in `PanacheNotificationPreferenceRepository`
- [x] Producer: use cases publish stored revision/state; toggle uses `setEnabled`
- [x] Producer: snapshot use case and ADMIN endpoint
- [x] Producer tests: use case, repository (concurrent distinct revisions), snapshot, resource
- [x] Consumer: migration V3.0.0, entity/model, conditional upsert, use case, listener payload
- [x] Consumer tests: out-of-order, duplicate, concurrent, legacy-event safety, bootstrap of existing opt-out
- [x] Docs: system design update and `local/` rollout script/instructions
- [x] Run `cleanTest` + `test` for both services, spotless, build, `git diff --check`; save evidence
- [x] Commit; report branch, SHA, worktree, session ID
