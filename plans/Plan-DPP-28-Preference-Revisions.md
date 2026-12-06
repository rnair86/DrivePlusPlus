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
- Authoritative bootstrap without cross-service DB access: new `PublishPreferenceSnapshotUseCase` publishes one `preference.updated` event per existing row carrying its stored revision and state, triggered by an ADMIN-only `POST /api/v1/preferences/snapshot`. It is idempotent because the consumer ignores equal revisions, and safe against concurrent writes because a stale snapshot has a lower revision.

Consumer (`notification-service`):
- Flyway `V1.1.0`: `ALTER TABLE preference_cache ADD COLUMN revision BIGINT NOT NULL DEFAULT 0`. All existing cache rows (including opt-outs) become revision 0 and stay in effect.
- `PreferenceUpdatedPayload.revision` defaults to 0, so legacy events deserialise as revision 0.
- `PreferenceCacheRepository.upsert` becomes a single `INSERT ... ON CONFLICT DO UPDATE ... WHERE EXCLUDED.revision > cache.revision OR (EXCLUDED.revision = 0 AND cache.revision = 0)` and returns whether it applied. Revisioned entries are never overwritten by legacy events; legacy events keep today's arrival-order behaviour only for keys that have never seen a revision, so a rolling deployment does not lose them. Duplicate and older revisions are no-ops; concurrent deliveries resolve in SQL to the highest revision.

Rollout order (documented in `local/` and the system design): 1) deploy `notification-service` (migration + revision-aware consumer), 2) deploy `notification-preference-service`, 3) call the snapshot endpoint once as ADMIN to bootstrap the cache from authoritative records, 4) only then can DPP-9 enable outbox retries/backoff.

## Impacted Services

- `notification-preference-service`: migration, entity, mapper, model, repository, use cases, new snapshot use case and ADMIN endpoint, event payload, tests.
- `notification-service`: migration, entity, model, repository, `UpdatePreferenceCacheUseCase`, listener payload, tests.
- `docs/system-design/driving-school-system-design.md` (event contract and rollout), `local/` rollout script.
- Not touched: `dpp-commons`, `dpp-outbox`, other services, DPP-9 outbox adoption, quiet hours.

## Architecture Justification

- A conditional upsert in the database is the only approach that is correct under concurrency without optimistic-lock retry loops or application locks; it needs no new dependency.
- A per-key revision (not a global sequence or timestamp) matches the cache key and is monotonic by construction from the row lock; timestamps could tie or skew across instances.
- Bootstrap through the producer's own authoritative data respects database-per-service; the alternative of reading the producer DB from the consumer is forbidden. A trigger endpoint was chosen over a startup hook because the direct emitter is not guaranteed ready at startup, and the endpoint is explicit and repeatable. This is an unresolved rollout decision and is flagged for the parent.
- Legacy-as-revision-0 keeps one rule for both formats and preserves existing opt-outs.

## Risk Assessment

- Events are still published through the direct RabbitMQ emitter inside the transaction (before commit). Events matching each committed write is guaranteed only for the content of the event (built from the stored row); delivery atomicity with commit is DPP-9 and stays out of scope. A rolled-back write can still emit an event with a revision that never commits; the next committed write reuses that number with different state. Documented as a residual risk resolved by DPP-9.
- Race: a snapshot event with revision r that is delayed behind a write r+1 is ignored (correct). A legacy event arriving after bootstrap is ignored (correct); before bootstrap it applies as today.
- `quiet hours` not revisioned until DPP-26/47 ship; revision still advances when only quiet hours change.
- Native SQL bypasses the persistence context; callers must not hold a stale entity for the same key in the same transaction.
- Snapshot endpoint publishes every row in one request; acceptable for a driving school scale, repeatable on failure.
- ADMIN role must be present in the JWT `groups` claim (user-service issues it).

## Execution Checklist

- [x] Start infra (`docker compose -f local/docker-compose.infrastructure.yml up -d`)
- [x] Producer: migration V1.1.0, entity/model/mapper revision
- [x] Producer: atomic `upsert` and `setEnabled` with RETURNING in `PanacheNotificationPreferenceRepository`
- [x] Producer: use cases publish stored revision/state; toggle uses `setEnabled`
- [x] Producer: snapshot use case and ADMIN endpoint
- [x] Producer tests: use case, repository (concurrent distinct revisions), snapshot, resource
- [x] Consumer: migration V1.1.0, entity/model, conditional upsert, use case, listener payload
- [x] Consumer tests: out-of-order, duplicate, concurrent, legacy-event safety, bootstrap of existing opt-out
- [x] Docs: system design update and `local/` rollout script/instructions
- [x] Run `cleanTest` + `test` for both services, spotless, build, `git diff --check`; save evidence
- [x] Commit; report branch, SHA, worktree, session ID
