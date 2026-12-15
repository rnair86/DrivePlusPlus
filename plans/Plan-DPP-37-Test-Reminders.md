# Plan DPP-37: Send test reminders for the current start time

## Brief Description

Reset reminder eligibility when a test's start changes and send a fresh reminder for the updated start inside the existing 24-hour window. Steps 1-2 of the ticket (claim selection, reschedule reset) already landed via DPP-24 on `main`. The remaining gap is step 3: `PanacheTestScheduleRepository.recordReminderEvent` writes `reminder_event_id` unconditionally by id, so a stale reminder job can point a test at an event queued for an old start, and `FindDueReminderTestsUseCase` publishes unconditionally. Bind the bookkeeping write to the claimed schedule, mirroring the appointment-service fix from DPP-35.

## Implementation Strategy

TDD, vertical slices, seams are the public interfaces named in the ticket:

1. Characterization exists: `PanacheTestScheduleRepositoryTest.claimingRemindersTakesUpcomingScheduledAndRescheduledTestsWithoutAReminder` and `TestUseCasesTest` reschedule-reset cases already prove steps 1-2. No change unless a slice breaks them.
2. Slice A (RED -> GREEN): repository test `recordingAReminderEventForAStaleScheduleLeavesTheTestUntouched` in `PanacheTestScheduleRepositoryTest` - `recordReminderEvent(id, staleEventId, storedStart.plusSeconds(3600))` returns false and leaves `reminderEventId` null; with the stored start it returns true and stores the event id; a test with no claimed reminder (`reminderSentAt` null) is not marked.
3. Slice B (RED -> GREEN): `ReminderUseCaseTest` - when `recordReminderEvent` returns false, nothing is published; when true, the existing happy-path test passes with the new three-argument call.
4. Implement: `TestScheduleRepository.recordReminderEvent(id, eventId, scheduledStart): Boolean` updates only where `scheduled_at = scheduledStart AND reminder_sent_at IS NOT NULL` (native update, then clear the persistence context, exactly as `PanacheAppointmentRepository`). `FindDueReminderTestsUseCase` publishes only when it returns true. Payload already carries `testId` and `scheduledAt`, which `TestReminderEligibility` checks at relay time, so deferred queued reminders for a moved or already-started test stay suppressed.

## Impacted Services

- `test-service`: `TestScheduleRepository` (interface), `PanacheTestScheduleRepository`, `ReminderUseCase`; unit test `ReminderUseCaseTest`, repository test `PanacheTestScheduleRepositoryTest`.
- No Flyway migration, no API change, no other service. `TestUseCases.kt` needs no change (reset-on-move already landed and is tested).

## Architecture Justification

The atomic claim (`FOR UPDATE SKIP LOCKED`, `reminder_sent_at` set in the claim transaction) and the relay-time eligibility check already make the producer race-safe for unpublished reminders; making `recordReminderEvent` conditional on the claimed start closes the last unconditional write and lets the use case skip publishing a stale envelope instead of relying only on relay suppression. This mirrors `PanacheAppointmentRepository.recordReminderEvent` from DPP-35, so both services share one shape. Alternatives rejected: relying on the claim transaction's row locks alone (the repository contract still allows a caller holding an old schedule snapshot to overwrite the current reminder pointer), and checking the start in the use case before writing (a read-then-write race; the conditional update is one statement).

## Risk Assessment

- Signature change breaks mockk stubs and the repository test call site; update them in the same slice.
- DB timestamps carry microsecond precision: compare against the stored start read back from the repository, not the in-memory `Instant.now()` value (same trap DPP-35 documented).
- Native update bypasses the persistence context; clear it after the update so later reads in the same transaction reload the row, as the appointment repository does.
- Clock source: `claimDueReminders` uses DB time for the lower bound and app time for the cutoff; unchanged, out of ticket scope.
- Deferred reminders in notification-service (quiet hours, DPP-26) expire at the payload `scheduledAt`; a test moved after that reminder was published can still notify for the old start during quiet hours. That mirrors the pre-DPP-35 appointment gap and is outside this ticket's target files; note it as a follow-up if reviewers raise it.

## Execution Checklist

- [x] Fetch ticket DPP-37, move to In Progress, create worktree from `origin/main`
- [x] Slice A: stale-schedule `recordReminderEvent` repository test (RED then GREEN)
- [x] Slice B: use-case publishes nothing when the schedule binding fails (RED then GREEN)
- [x] Conditional `recordReminderEvent` + publish-only-on-success implementation
- [x] Run `:test-service:test` and spotless; collect prove-it-works evidence (53 tests, 0 failures; spotlessCheck passes)
- [x] Codex + Claude reviews; address valid findings; re-review until Approve (Claude SP/CS/ST Approve; Codex CLI blocked by CreateProcess access-denied in this environment, CS axis ran via Claude CLI)
- [x] Push branch and open PR against `main`
