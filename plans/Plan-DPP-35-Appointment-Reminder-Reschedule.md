# Plan DPP-35: Appointment reminders for the current start time

## Brief Description

Give a moved lesson a fresh reminder for its new start time. Some of this already landed via DPP-22 (atomic claim, outbox eligibility suppression) and DPP-26 (deferred expiry at start). Remaining gaps: `recordReminderEvent` is not tied to the claimed schedule, the dead legacy reminder query (`findStartingWithinWithNoReminderSent`, CONFIRMED-only, no lower bound) still exists, and a deferred appointment reminder in notification-service is not expired when the appointment is moved again.

## Implementation Strategy

TDD, one vertical slice at a time (test RED, minimal code GREEN), seams = public interfaces named in the ticket plus the notification listener/use-case boundary:

1. Slice A (characterization): `AppointmentUseCasesTest` - reschedule with changed start clears `reminderSentAt`/`reminderEventId`; end-only change preserves them.
2. Slice B: `PanacheAppointmentRepositoryTest` - `claimDueReminders` qualifies CONFIRMED and RESCHEDULED in (now, now+24h] with no reminder, excludes past/CANCELLED/COMPLETED/out-of-window/already-claimed; second claim returns none. Replace the legacy-query test with this.
3. Slice C: schedule-specific bookkeeping. `recordReminderEvent(id, eventId, scheduledStart): Boolean` updates only where `start_at = scheduledStart AND reminder_sent_at IS NOT NULL`; `FindDueReminderAppointmentsUseCase` publishes only when it returns true. Remove dead `findStartingWithinWithNoReminderSent` and `markReminderSent` from the appointment repository interface and implementation.
4. Slice D: deferred moved-again expiry in notification-service. New Flyway V11 adds `notification_log.appointment_id`; `DomainEventListener` passes the payload `appointmentId` into `ProcessDomainEventUseCase`, which stores it on the log entry (including the `beginClaim` insert). On `appointment.rescheduled`, the listener calls `expireDeferredAppointmentReminder(appointmentId, oldStart)`, which sets matching DEFERRED/CLAIMED APPOINTMENT_REMINDER rows for that appointment and scheduled start to EXPIRED. Already-started expiry already exists via `relevantUntil`.
5. Update the appointment sections of `docs/system-design/driving-school-system-design.md` that still describe the legacy query.
6. Run `:appointment-service:test` and `:notification-service:test`, rebuild/recreate the notification-service local image (new migration), collect proof, Codex + Claude reviews, fix valid findings, re-review, open PR.

## Impacted Services

- `appointment-service`: `AppointmentRepository`, `PanacheAppointmentRepository`, `ReminderUseCase`, eligibility unchanged; unit + repository tests.
- `notification-service`: Flyway V11, `NotificationLogJpaEntity`, `NotificationLogEntry`, `NotificationLogMapper`, `PanacheNotificationLogRepository.beginClaim`, `NotificationLogRepository`, `ProcessDomainEventUseCase`, `DomainEventListener`, `DomainEventMapping`; existing callers/tests of `execute` gain a defaulted parameter.
- `docs/system-design/driving-school-system-design.md`: stale legacy reminder snippets.
- No change to `dpp-outbox`, other services, or existing migrations.

## Architecture Justification

The claim and the outbox eligibility check (DPP-22) already make the producer race-safe for unpublished reminders; making `recordReminderEvent` conditional on the claimed start closes the last unconditional write and lets the use case skip publishing a stale envelope instead of relying only on relay suppression. Deferred delivery lives in notification-service (DPP-26), and its log rows carry no appointment identity, so expiry on reschedule needs the appointment id stored on the row; matching on `appointment_id + relevant_until (= scheduled start)` avoids expiring another appointment's reminder that happens to share a start time. Removing the dead legacy query removes the exact buggy selection the ticket describes (`status = CONFIRMED`, no lower bound) so nothing can call it again. Alternatives rejected: dropping the legacy methods without the conditional write (leaves stale-job bookkeeping), and expiring by `relevant_until` alone (collides across appointments).

## Risk Assessment

- `recordReminderEvent` signature change breaks mockk stubs in tests; update them in the same slice.
- Flyway: only add V11, never edit applied migrations. Tests run against the shared local PostgreSQL, so the notification-service image must be rebuilt and the container recreated in the same session.
- Expiring CLAIMED reminder rows races an in-flight send: `withOwnedClaim` requires status CLAIMED, so an expired row's owner outcome update matches 0 rows and nothing is sent after expiry wins the row lock.
- Ordering races are closed by remembering supersessions (V12 `appointment_reminder_supersessions`, keyed by the superseded reminder's event id since V13/V14): on `appointment.rescheduled` the move is recorded (committed before the bulk expiry) with the `reminderEventId` read from the locked appointment row, pending rows for that event expire immediately, and both the event use case and the deferred worker recheck `isAppointmentReminderSuperseded` under the owned claim immediately before calling the provider. Matching is by reminder event id alone, so producer clock skew and replayed moves cannot expire a replacement reminder. A move that superseded no reminder (explicit null from the current producer) and legacy events without the field supersede nothing identifiable and expire nothing, as before DPP-35. `beginClaim` persists `relevant_until`/`appointment_id`/`source_occurred_at` so the under-claim recheck reads them from the stored row. Rows deferred before V11 have a null `appointment_id` and are not expired by a later move; they still expire at their original start, so the residual window is only reminders deferred before this deploy.
- Clock source: `claimDueReminders` uses DB time for the lower bound and app time for the cutoff; left as is (same host locally, unchanged by this ticket's criteria).
- Cancellation of a deferred reminder is the same shape but outside DPP-35's acceptance criteria; noted as a follow-up, not implemented.

## Execution Checklist

- [x] Slice A: reschedule clears/preserves reminder bookkeeping tests (RED then GREEN)
- [x] Slice B: claimDueReminders window/status/repeat-claim repository tests (RED then GREEN)
- [x] Slice C: conditional recordReminderEvent + skip publish on stale + remove legacy query methods
- [x] Slice D: notification-service appointment_id storage + expire deferred on reschedule (RED then GREEN)
- [x] Run :appointment-service:test and :notification-service:test; rebuild notification-service image/container
- [x] Update system-design doc appointment reminder snippets
- [x] Prove-it-works evidence table from acceptance criteria
- [x] Codex review, Claude review; address valid findings; re-review
- [x] Claude re-review 3 cleanups: event-id comment, claim-metadata test returns EXPIRED
- [ ] Open PR against main
