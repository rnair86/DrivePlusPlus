# DPP-34 evidence

Ticket: DPP-34 Require instructor availability for booking and rescheduling
Branch: fix/DPP-34-instructor-availability (head a035120 at proof time)

## Evidence table

| Criterion | Proof | Result |
| --- | --- | --- |
| Fully covered interval accepted; outside/gap rejected | AppointmentUseCasesTest: bookingFittingExactlyInsideAvailabilityIsAccepted (exact slot boundaries), bookingStartingBeforeAvailabilityIsRejected, bookingCrossingAGapInAvailabilityIsRejected, bookingSpanningAdjacentSlotsIsAccepted | Pass |
| No availability -> rejected for book and reschedule, no data/event change | rejectsBookingWhenInstructorHasNoAvailabilityRecorded; rescheduleRejectsWhenInstructorHasNoAvailabilityRecorded (verify save/publish x0); HTTP bookingWithoutRecordedAvailabilityReturns409AndPublishingStartsOnceRecorded (admin + student 409, 0 rows, delta 0; after recording availability 201, delta 1; reschedule to uncovered Tuesday 409 for admin and student, start+end unchanged) | Pass |
| Zero/inverted booking and availability intervals rejected | zeroLengthAndInvertedBookingsAreRejectedBeforeAnyLookup (no repo lookup/save/publish); rescheduleRejectsInvertedInterval; AvailabilityUseCasesTest.rejectsZeroLengthAndInvertedAvailabilityIntervals | Pass |
| Boundaries and DST in school zone | springForwardBookingUsesSchoolWallClock (slots meeting at jump accepted; slot only to 02:00 rejects post-jump part; lesson ending at jump accepted); fallBackBookingUsesSchoolWallClock (repeated hour: both-ends-inside accepted when covered, 01:00-to-01:00 with no availability rejected, first-pass-only coverage rejected) | Pass |
| Cross-midnight | bookingCrossingLocalMidnightNeedsCoverageOnBothDays (accepted with Mon+Tue slots; rejected without Tuesday); HTTP slotEndingAtDayEndCoversBookingUntilLocalMidnight (PG TIME 24:00 round-trip) | Pass |
| Config fails fast | invalid-timezone-startup.log: SCHOOL_TIME_ZONE=Mars/Base -> "Failed to start application ... ZoneRulesException: Unknown time-zone ID: Mars/Base"; valid zone health 200 before and after | Pass |
| Full suite | .\gradlew.bat :appointment-service:test (61 tests) after final fixes | BUILD SUCCESSFUL (green-full-suite-final2.log) |
| Local image | quarkusBuild + compose rebuild; container health 200 | Pass |

## Red phases

- red-slice1-no-availability.log: tracer failed before implementation (booking proceeded instead of InstructorUnavailableException).
- Review round reproduced two defects by test: fall-back repeated-hour bypass (fixed by transition splitting; regression tests added) and PG TIME 24:00 read-back (slotEndingAtDayEnd test first failed with 409, fixed by midnight convention).

## Rollout requirement

Set SCHOOL_TIME_ZONE (IANA name, required, no default) and record every instructor's weekly hours before accepting bookings. Instructors with no recorded availability reject all bookings. Existing appointments remain visible and untouched.

## Reviews

- Codex: P1 fall-back bypass and P1 spring-forward false gap -> fixed by splitting coverage segments at zone-offset transitions as well as local midnights. Delta (inline diff): verified; remaining last-second slot-end nit fixed (only persisted midnight read-back means until-midnight).
- Claude (adversarial): falsified no-availability criterion (repeated hour) and config fail-fast for invalid zone -> both fixed (transition splitting + non-advancing segment guard; eager @Startup zone producer, verified live). Unconfirmed PG MAX round-trip -> reproduced as failing HTTP test, fixed. Delta re-review: all five prior findings fixed; its nits (exotic-zone loop guard, midnight define tests) fixed; create/read endTime display difference noted as residual (booking logic treats both forms the same).
- Accepted residuals (PR body): availability TOCTOU has no delete API to race with today; if slot deletion is added later, lock availability reads in the booking transaction.
