# DPP-21 evidence

Ticket: DPP-21 Prevent instructor double-booking in PostgreSQL
Branch: fix/DPP-21-instructor-double-booking (head 27574bb at proof time)

## Prerequisites report (local appointment DB, before migration)

- appointments rows: 0; invalid intervals (end_at <= start_at): 0; overlapping non-cancelled pairs: 0.
- btree_gist not installed initially; appointment role owns the database and installed it (trusted extension), verified with \dx.

## Evidence table

| Criterion | Proof | Result |
| --- | --- | --- |
| Concurrent writes cannot store overlapping non-cancelled appointments for same instructor; conflicting API request gets 409 | PanacheAppointmentRepositoryTest.savingAnOverlappingAppointmentForTheSameInstructorIsRejected (direct persistence); overlappingSaveBlockedByAnOpenTransactionFailsWithSlotConflictWhenItCommits (second tx waits on first, then SlotConflict); AppointmentSecurityHttpTest.concurrentBookingsForTheSameInstructorLetOnlyOneWin ([201,409], 1 row, 1 event); concurrentReschedulesToTheSameSlotLetOnlyOneWin ([200,409], loser row byte-identical, 1 event) | Pass (green-full-suite-final2.log) |
| Adjacent, different-instructor and cancelled-time reuse remain possible | AppointmentSecurityHttpTest.adjacentOtherInstructorAndCancelledSlotBookingsAreAllowed; existing repository overlap test still passes | Pass |
| Migration reports blocking prerequisites; never silently rewrites | migration-prerequisite-refusal.log: seeded scratch schema (1 overlap pair, 1 invalid interval, 1 cancelled excluded) -> "DPP-21 prerequisites blocked: 1 invalid interval(s) [id...], 1 overlapping pair(s) [pair...]"; 4 rows intact, no new constraint | Pass |
| Losing request leaves no change or event | Concurrent HTTP tests assert row counts, unchanged loser row (full a::text comparison) and published-event delta == 1 with settle polling | Pass |
| Invalid interval rejected | PanacheAppointmentRepositoryTest.savingWithEndNotAfterStartIsRejected -> InvalidAppointmentIntervalException (422) | Pass |
| Status update back under constraint translated | PanacheAppointmentRepositoryTest.completingACancelledAppointmentWhoseSlotWasReusedIsRejectedAsSlotConflict | Pass |
| Full suite | .\gradlew.bat :appointment-service:test after final migration text | BUILD SUCCESSFUL (green-full-suite-final2.log) |
| Local image rebuilt with final migration | quarkusBuild + docker compose up -d --build appointment-service; container listening, flyway_schema_history 1.0.1 applied, btree_gist in public | Pass |

## Red phases

- red-slice1-repository.log: tracer test failed before migration/translation (overlapping save succeeded).
- green-slice2 log first run exposed live deadlock: concurrent inserts -> 40P01 deadlock_detected -> HTTP 500. Fixed with per-instructor advisory lock in overlapsExisting plus 40P01 backstop translation.
- One pre-existing repository test (saveUpdatesAnExistingAppointment) moved only start_at, leaving end before start; fixture fixed to move end_at too (the new CHECK correctly rejected the invalid row).

## Reviews

- Codex (read-only, git diff origin/main...HEAD): P1 extension schema visibility -> fixed (SCHEMA public, public.gist_uuid_ops, misplaced-extension prerequisite error). Test weaknesses (lock-bypassing two-tx test, full-row loser check, migration proof) -> fixed.
- Claude (adversarial): all 4 criteria held for book/reschedule. Findings fixed: extension teardown cascade risk, undocumented advisory lock (+plan correction, 40P01 mapping), updateStatus translation, settled event-count assertions, ACCESS EXCLUSIVE migration lock (lock-upgrade deadlock), two-tx wait proof via pg_stat_activity, loser/409 association. Rejected/deferred, with reasons in PR: no deterministic 40P01-producing test (branch is a backstop; producing it reliably is flaky), final-state checks inside transactions belong to DPP-36.
- Delta re-reviews: Claude re-review verified fixes (its findings above are the round-2 set). Codex delta via inline diff verified lock/DO-block/opclass/two-tx/updateStatus/interval pieces; its remaining items were the extension-schema guard and loser association (both fixed in 27574bb) plus two accepted residuals (40P01-by-SQLSTATE tradeoff, async event-count timing) recorded in the PR.
