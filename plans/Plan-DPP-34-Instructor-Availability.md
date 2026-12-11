# Plan DPP-34 Require Instructor Availability

## Brief Description
Booking and rescheduling must reject intervals that are not fully covered by the instructor's recorded availability, evaluated in the configured school time zone. No availability recorded means unavailable. Zero/inverted booking and availability intervals are rejected. Existing appointments stay visible; rollout requires recording instructors' hours first.

## Implementation Strategy
- New required config `school.time-zone=${SCHOOL_TIME_ZONE}` (no default: startup fails fast until deployment supplies an IANA zone; invalid zone also fails startup via a CDI producer). `%test.school.time-zone=America/New_York`; local compose gets `SCHOOL_TIME_ZONE: ${SCHOOL_TIME_ZONE:-America/New_York}` on appointment-service.
- Shared evaluation helper used by Book and Reschedule use cases, in order: (1) validate `endAt > startAt` else `InvalidAppointmentIntervalException` (existing, 422); (2) availability: convert to school zone, split at local midnights, each day-segment must fit the union of that weekday's slots (adjacent slots merge = continuous; segment ending at midnight counts as 24:00) else new `InstructorUnavailableException` (409, names instructor and interval); (3) existing overlap check; (4) save + publish unchanged.
- Coverage semantics are local wall-clock (DST handled by `ZoneId` conversion): spring-forward local times that do not exist compare as wall times, fall-back repeated hour fits its slot. Tests pin both transitions in America/New_York plus boundaries (start at slot start, end at slot end, one minute past), gaps, adjacent-slot union, cross-midnight, no-availability, and invalid intervals for book/reschedule/define.
- `DefineAvailabilityUseCase` rejects `end <= start` with new `InvalidAvailabilityIntervalException` (422) before saving.
- Constructors: Book/Reschedule gain `AvailabilityRepository` + `ZoneId` (producer-injected). Existing unit tests updated to stub covering availability; HTTP security tests seed full-Monday availability in their create helpers (distinct instructor per test, disposable schema).

## Impacted Services
- appointment-service: AppointmentUseCases, AvailabilityUseCases, Exceptions, new school-zone producer, application.properties; tests AppointmentUseCasesTest, AvailabilityUseCasesTest, AppointmentSecurityHttpTest (helpers), AppointmentResourceTest/AvailabilityResourceTest only if construction changes ripple.
- local/docker-compose.services.yml: SCHOOL_TIME_ZONE env for appointment-service. No DB migration (availability table already exists; DPP-21 interval CHECK still backstops).
- Rollout (documented in PR + Jira): set SCHOOL_TIME_ZONE and record every instructor's hours before enabling bookings; existing appointments remain listed/booked history untouched.

## Architecture Justification
- Evaluation in the application layer behind the existing AvailabilityRepository port: one shared helper for book and reschedule, unit-testable without HTTP or DB, same seam as the existing use-case tests. Booking enforcement in PostgreSQL (like DPP-21's constraint) is not possible for recurring weekly availability without a trigger replicating tz/DST rules in SQL.
- Wall-clock coverage per local day (split at midnight) over elapsed-time arithmetic: availability slots are entered as local times, so "09:00-12:00 Monday" must mean 09:00 in the school zone every week including DST weeks; instant-based comparison would shift by an hour after each transition.
- Required config with no default over a silent UTC/system default: a wrong zone silently accepts/rejects wrong lessons, which is worse than a loud startup failure at deploy time.
- 409 for unavailable (like slot conflict) over 422: the interval is well-formed but conflicts with the instructor's schedule; invalid interval stays 422.

## Risk Assessment
- Breaking change by design: instructors without recorded hours can no longer be booked (ticket requirement). Local seeded data / HTTP tests must define availability first.
- Constructor changes ripple to every direct instantiation in tests (mockk resource tests mock the use cases themselves and are unaffected).
- DST edge semantics (nonexistent local times on spring-forward) follow wall-clock comparison; documented and pinned by tests rather than instant arithmetic.
- Cross-midnight/multi-day intervals are handled by midnight splitting; a single slot can never cross midnight since endTime is a LocalTime after startTime.
- Missing SCHOOL_TIME_ZONE crashes the local container until env is set (compose supplies a local default; compose must be recreated after this change).

## Execution Checklist
- [x] DPP-34 to In Progress; worktree `.worktrees/DPP-34-availability` on `fix/DPP-34-instructor-availability`
- [x] Read ticket, use cases, availability port/model, existing tests, config; confirm no existing school-zone config
- [x] Slice 1 (tracer): book rejects valid interval with no availability (unit, red log), then helper + config producer minimal green
- [x] Slice 2: book accepts fully covered interval at boundaries; rejects outside/gap; adjacent-slot union; cross-midnight
- [x] Slice 3: reschedule same rules (no-availability and outside-coverage rejection, nothing saved/published)
- [x] Slice 4: invalid booking interval rejected (book + reschedule); invalid availability interval rejected on define
- [x] Slice 5: DST spring-forward and fall-back cases in America/New_York; timezone-not-UTC case
- [x] HTTP seam: security tests seed availability; admin and student bookings enforced (409, no event) — extend AppointmentSecurityHttpTest
- [x] Full `:appointment-service:test` green; rebuild local image, recreate container with SCHOOL_TIME_ZONE
- [x] Codex review + Claude review (one adversarial); fix valid findings, re-run proofs
- [ ] Proof branch `proof/DPP-34`, PR in work-issue format, Jira comment. Done only on merge.

