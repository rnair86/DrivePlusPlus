# Plan: Preserve saved preferences when seeding registration defaults

## Brief Description

Registration seeding currently reuses preference upsert. A replayed or late `user.*.registered` event writes the enabled email default back over a saved row and clears quiet hours. Seeding will insert a row only when that user, event type, and channel are absent. Explicit preference updates keep the current upsert.

## Implementation Strategy

1. Add `insertIfAbsent` on `NotificationPreferenceRepository`. It returns true when a row was inserted and false when the composite primary key already exists.
2. Implement it in `PanacheNotificationPreferenceRepository` as one PostgreSQL statement: `INSERT INTO notification_preferences (...) VALUES (...) ON CONFLICT (user_id, event_type, channel) DO NOTHING`. Run it with `getEntityManager().createNativeQuery` so it joins the current transaction. Map enums to their names and bind quiet hours as `LocalTime`, including null.
3. Change `SeedDefaultPreferencesUseCase` to call `insertIfAbsent` for the same student and instructor email defaults it writes today. Do not publish events from seeding. Leave `UpsertPreferencesUseCase` and `TogglePreferenceUseCase` on `upsert`.
4. Leave `UserRegisteredListener` as the routing entry. It still forwards every student or instructor registration, including replays. Preservation happens in the seed use case, not by dropping the message.
5. The in-memory repository used by use case tests implements `insertIfAbsent` with `putIfAbsent`, so a second seed cannot replace a saved row.
6. Tests:
   - Use case: first student and instructor seeds still create the role defaults. A second seed after an opt-out keeps that row, its quiet hours, and the row count. A seed that arrives after one saved row fills only the missing defaults.
   - Listener: a replayed registration forwards to seed again. A database test drives `onMessage` for the first registration, a late registration, and a replay.
   - Repository: `insertIfAbsent` inserts once and leaves an existing opt-out untouched. The concurrency test flushes an explicit opt-out and leaves that transaction open. Seeding starts on another thread and must show up as waiting on that transaction in `pg_locks` / `pg_stat_activity` before the opt-out commits. After commit, the opt-out and quiet hours remain, with one row per student default and no duplicates. The test deletes that user id afterwards. It fails if seeding calls `upsert` again.

## Impacted Services

- `notification-preference-service` only.
- Repository port: `core/repository/NotificationPreferenceRepository.kt`.
- Use case: `application/usecase/PreferenceUseCases.kt` (`SeedDefaultPreferencesUseCase` only).
- Adapter: `infrastructure/repository/PanacheNotificationPreferenceRepository.kt`.
- Listener behavior stays the same. Tests under `infrastructure/messaging/UserRegisteredListenerTest.kt` cover it.
- Table `notification_preferences` in the `preferences` database. No migration. The existing primary key `(user_id, event_type, channel)` is the conflict target.
- No change to other services, build files, or dependencies.

## Architecture Justification

The bug is the seed path sharing a read-modify-write upsert with explicit edits. A dedicated insert ignores conflicts in the database, so a committed opt-out cannot be restored to the default even if the registration event is late, duplicated, or running on another thread. Keeping upsert for explicit edits avoids mixing this fix with DPP-27, which is about making the explicit first write itself atomic. One SQL statement is enough. An exists-check before insert would repeat the lost update.

## Risk Assessment

- Same-transaction flush order: production seeding and explicit saves commit in different transactions (the listener transaction versus the API transaction). Repository tests flush before a same-transaction conflict check. The concurrency test flushes the opt-out, leaves the transaction open until the seed backend is blocked on it, then commits.
- Reading through the persistence context after a native insert can return a stale entity. Tests clear the session or read in a new transaction.
- `ON CONFLICT DO NOTHING` does not make the explicit upsert atomic. Two first writes can still make the explicit insert fail or overwrite a seed row. That race stays in DPP-27. This ticket only requires that seeding never overwrites a committed explicit row.
- A non-student role still receives the instructor default list. That existing branch is unchanged.
- Integration tests use the local `preferences` database and roll back. The concurrency test commits under a random user id, then deletes those rows in a `finally` block. It does not touch other services' databases.
- Reverting seed to `upsert` must fail the concurrency test. Verify that once, then restore the insert.

## Execution Checklist

- [x] Fetch `origin` and create `fix/DPP-7-preserve-preferences-on-seeding` from `origin/main`. Merge base equals `origin/main`.
- [x] Start local Postgres and RabbitMQ without removing volumes.
- [x] Write this plan before production edits.
- [x] Add failing use case tests for replay and late registration.
- [x] Run those tests and confirm they fail while seeding still upserts.
- [x] Add `insertIfAbsent` to the repository port, the Panache adapter, and the in-memory test double.
- [x] Point `SeedDefaultPreferencesUseCase` at `insertIfAbsent` without changing explicit upsert.
- [x] Extend the listener tests for replay, late registration, and first-time defaults.
- [x] Add repository tests for insert-if-absent and for concurrent seeding after a committed explicit write.
- [x] Temporarily point seeding back at `upsert`, confirm the concurrency test fails, then restore `insertIfAbsent`.
- [x] Run spotless apply, the notification-preference-service tests, and spotless check. Require 0 failures and 0 skipped.
- [x] Commit locally. Do not push, open a PR, or update Jira.
- [x] Rework the concurrency test so seeding blocks on the still-open opt-out transaction, then delete that user id.
- [x] Return `insertIfAbsent`'s `doReturningWork` directly. The JDBC lambda is a Kotlin function type so its connection parameter is inferred. A bare lambda does not compile: Kotlin copies inaccessible Checker Framework annotations from Hibernate's `ReturningWork`.
- [x] Switch seeding back to `upsert`, confirm the reworked test fails, then restore `insertIfAbsent`.
- [x] Run spotless and the notification-preference-service tests again, then commit the review fixes locally.
