# Plan DPP-61: Expire deferred test reminders when the test moves again

**Brief Description:** Mirror the DPP-35 appointment-reminder supersession handling for tests in notification-service, so a quiet-hours deferred `test.reminder.due` is expired or suppressed when the test is rescheduled to a different start after the reminder was deferred. Today notification-service sets `relevantUntil` from the payload `scheduledAt`, so already-started expiry works, but `test.rescheduled` is not handled at all: a deferred reminder for the old start still sends during quiet hours after the test moved (test tomorrow 09:00, reminder deferred at 22:00, test moves to next week, student is still reminded at 07:00 about the 09:00 start that no longer exists).

**Implementation Strategy:** TDD, one vertical slice at a time (test RED, minimal code GREEN), mirroring DPP-35 exactly. Seams (public interfaces only, no internals):

1. `TestUseCasesTest` (test-service use-case seam): `RescheduleTestUseCase` publishes `test.rescheduled` with `supersededReminderEventId` read from the locked test row. Catches: producer field present with the old reminder id, explicit null when no reminder was issued.
2. `DomainEventMappingTest` (mapping seam): `supersededTest` parses `testId`/`oldTime`/`newTime`/`supersededReminderEventId`; returns null for missing field (legacy) and explicit null; the producer publishes the id only when it cleared the reminder, so its presence supersedes even at the same start (a cancelled test reopened at the same start, review finding SP1). Catches: legacy/end-only events expire nothing. Also `testId(...)` extracts the test id from `test.reminder.due` only.
3. `NotificationUseCasesTest` (use-case seam with fake repository): `expireDeferredTestReminder` records the supersession and expires matching rows; `execute` expires a superseded test reminder instead of sending or deferring it; the deferred worker expires a superseded claimed row instead of sending. Catches: ordering races on both send paths.
4. `PanacheNotificationRepositoriesTest` (repository seam, real database): expire matches DEFERRED/CLAIMED `TEST_REMINDER` rows for the test id, superseded start, and superseded reminder event id only; a null superseded event id expires nothing; two supersessions at the same timestamp for different reminders both record and match. Catches: SQL matching and the V15 schema.
5. `NotificationListenerTest` (listener seam): `test.rescheduled` dispatch calls `expireDeferredTestReminder`; a legacy payload without the field calls nothing. Catches: wiring.

Implementation steps inside each slice:

- Slice A (producer): add `"supersededReminderEventId" to existing.reminderEventId` to the `test.rescheduled` payload in `RescheduleTestUseCase`, mirroring `RescheduleAppointmentUseCase`.
- Slice B (storage): Flyway V15 `Add_test_reminder_supersession.sql` adds `notification_log.test_id` (nullable, partial index like V11) and `test_reminder_supersessions (test_id, superseded_start, occurred_at, superseded_reminder_event_id)` with primary key `(test_id, superseded_start, superseded_reminder_event_id)` and `superseded_reminder_event_id NOT NULL` (the V14 end state directly). Add `testId` to `NotificationLogEntry`, `NotificationLogJpaEntity`, `NotificationLogMapper`, and the `beginClaim` insert.
- Slice C (notification logic): `DomainEventMapping.testId` + `supersededTest`; `DomainEventListener` handles `test.rescheduled` before the generic `map` path; `ProcessDomainEventUseCase.execute` gains a defaulted `testId` parameter passed into every `claim`/`logEntry` call, expires superseded test reminders before sending (same position as the appointment check), and rechecks under the owned claim; `supersededReminder(entry)` also checks the test supersession so the deferred worker is covered; new `expireDeferredTestReminder` use case records (REQUIRES_NEW) then bulk-expires.
- Slice D (repository): `expireDeferredTestReminders`, `recordTestReminderSupersession`, `isTestReminderSuperseded` on `NotificationLogRepository` + `PanacheNotificationLogRepository`, keyed by superseded reminder event id alone for the match, exactly like the appointment queries.
- Update `notification-service/PLAN.md` (events list: `test.rescheduled` now expires deferred test reminders) and the system-design snippets if they still describe `test.rescheduled` without the new field.
- Run `:test-service:test` and `:notification-service:test`, spotless per changed module, rebuild/recreate the notification-service local image (new migration), collect proof, Claude reviews, fix valid findings, re-review, open PR.

**Impacted Services:**

- `test-service`: `RescheduleTestUseCase` payload only; `TestUseCasesTest` gains assertions. No repository, API, or schema change.
- `notification-service`: Flyway V15 (new file only), `NotificationLogEntry`, `NotificationLogJpaEntity`, `NotificationLogMapper`, `NotificationLogRepository`, `PanacheNotificationLogRepository` (`beginClaim` insert gains `test_id`), `NotificationUseCases` (`execute`, `supersededReminder`, `expireDeferredTestReminder`), `DomainEventMapping`, `DomainEventListener`; tests `NotificationUseCasesTest` (fake repository gains the three test-supersession methods), `DomainEventMappingTest`, `NotificationListenerTest`, `PanacheNotificationRepositoriesTest`.
- `docs/system-design/driving-school-system-design.md` and `notification-service/PLAN.md`: stale `test.rescheduled` descriptions.
- No change to `dpp-commons`, other services, or existing migrations.

**Architecture Justification:** DPP-35 already solved this exact race for appointments with three mechanisms: storing the owner id on the log row, remembering supersessions keyed by the superseded reminder event id, and rechecking under the owned claim on both send paths. Mirroring it for tests keeps one shape per producer service and reuses the proven ordering argument (record commits in REQUIRES_NEW before the bulk expiry waits on sender-held rows; matching by event id alone makes producer clock skew and replayed moves harmless, and a replacement reminder for the new start has a different event id so it is never expired). Alternatives rejected: generalising appointments and tests into one shared supersession table in this ticket (touches working DPP-35 code for no behaviour gain), expiring by `test_id + relevant_until` alone (collides across reminders for the same test at the same start and cannot distinguish a replacement reminder), and relying on `relevantUntil` expiry (only fires at the old start, which is exactly the wrong reminder the student receives).

**Risk Assessment:**

- Flyway: only add V15, never edit applied migrations. Tests run against the shared local PostgreSQL, so the notification-service image must be rebuilt and its container recreated in the same session.
- Rows deferred before V15 have a null `test_id` and are not expired by a later move; they still expire at their original start via `relevantUntil`, so the residual window is only reminders deferred before this deploy (same residual as DPP-35/V11).
- Expiring CLAIMED rows races an in-flight send: `withOwnedClaim` requires status CLAIMED under a row lock, so an expired row's owner outcome update matches 0 rows and nothing is sent after expiry wins the lock; the under-claim recheck covers the move landing while the sender holds the lock.
- `recordTestReminderSupersession` uses the same REQUIRES_NEW pattern as appointments so a send-time recheck can see the move before the bulk expiry blocks on a sender-held row. The bulk expiry runs in the listener-facing transaction after the record commits.
- The timestamp parameters (`scheduledStart`, `supersededAt`, `reminderOccurredAt`) stay on the repository signatures to mirror the appointment seam, even though matching is by event id; the fake repository in tests must implement the new methods or the test compile breaks.
- Cancellation of a deferred test reminder (`test.cancelled`) is the same shape but outside this ticket's acceptance criteria; noted as a follow-up, not implemented (same exclusion DPP-35 made for appointments).
- `execute` signature gains a defaulted `testId` parameter after `appointmentId`; existing callers and tests keep compiling.

**Execution Checklist:**

- [x] Fetch ticket DPP-61, move to In Progress, create worktree from `origin/main`, confirm seams above
- [x] Slice A: producer publishes `supersededReminderEventId` (RED then GREEN)
- [x] Slice B: V15 migration + `test_id` storage on log rows and claim insert
- [x] Slice C: mapping + listener + use-case supersession handling (RED then GREEN)
- [x] Slice D: repository supersession queries (RED then GREEN)
- [x] Run `:test-service:test` and `:notification-service:test`; spotless; rebuild notification-service image/container
- [x] Update system-design doc and notification-service PLAN.md snippets
- [x] Prove-it-works evidence table from acceptance criteria (170 notification + 53 test-service tests, 0 failures; V15 verified in flyway_schema_history; container recreated and started clean)
- [x] Claude reviews round 1 (SP/CR/SE/ST, High): SP1 + CR1 fixed; ST1-ST4, SE1-SE2 rejected with rationale for the PR (mirror of DPP-35, inherited seams)
- [x] Claude review; address valid findings; re-review until Approve (round 1 High SP/CR/SE/ST: SP1+CR1 fixed, ST/SE optionals rejected as deliberate DPP-35 mirror; round 2 re-review Approve with SP2/ST6/ST7 nits fixed; round 3 final re-review: all axes no findings)
- [x] Push branch and open PR against `main` (#54)
