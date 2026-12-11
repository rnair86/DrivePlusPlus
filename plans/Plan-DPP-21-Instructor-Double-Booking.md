# Plan DPP-21 Prevent Instructor Double-Booking

## Brief Description
Enforce the no-overlap rule for an instructor in PostgreSQL so concurrent booking and rescheduling cannot both commit overlapping non-cancelled appointments. A conflicting API request gets 409, leaves no row change and no event. Adjacent lessons, other instructors and cancelled rows stay allowed.

## Implementation Strategy
- Prerequisite report first (local appointment DB, 2026-12-10): 0 appointments, 0 invalid intervals (`end_at <= start_at`), 0 overlapping non-cancelled pairs. `btree_gist` was not installed; the `appointment` role owns the database and installed it (trusted extension), verified by `\dx`.
- New Flyway migration `V1.0.1__Prevent_instructor_double_booking.sql` (V1.0.0 already applied everywhere, never edit it):
  1. `CREATE EXTENSION IF NOT EXISTS btree_gist`.
  2. DO block prerequisite check: counts overlapping non-cancelled pairs and invalid intervals; raises an exception naming both counts if either is non-zero. Adds nothing and rewrites nothing when blocked.
  3. `CHECK (end_at > start_at)` named `appointments_valid_interval` so an empty range (`'[)'` with start >= end) cannot slip past the exclusion constraint.
  4. Exclusion constraint `appointments_no_instructor_overlap`: `EXCLUDE USING gist (instructor_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&) WHERE (status <> 'CANCELLED')`.
- `PanacheAppointmentRepository.save` flushes (`getEntityManager().flush()`) before returning, so a violation surfaces inside the use-case transaction, before `eventPublisher.publish` runs. It translates only named-constraint violations: exclusion -> `SlotConflictException` (409), valid-interval check -> `ValidationException` (400). Other constraint violations rethrow untouched.
- TDD (Matt Pocock `tdd` skill, installed locally): vertical slices, one test -> minimal code -> repeat. Seams pre-agreed by DPP-21 acceptance criteria: (a) repository against real PostgreSQL for direct persistence, (b) HTTP booking/rescheduling for concurrent requests, events and 409s. Expected values are independent literals, never recomputed from the code under test.
- After implementation: rebuild local appointment image and recreate container (Flyway applies V1.0.1 to the shared DB), per AGENTS.md.

## Impacted Services
- appointment-service only: new Flyway migration, `PanacheAppointmentRepository`, tests in `PanacheAppointmentRepositoryTest`, `AppointmentResourceTest`, `AppointmentUseCasesTest` (only if a slice needs it).
- Local PostgreSQL `appointment` database: extension + constraint via migration. Broker contracts unchanged.

## Architecture Justification
- Exclusion constraint over a trigger or `SERIALIZABLE` retry: the constraint is enforced by PostgreSQL for every writer (API, future services, raw SQL), and the partial predicate preserves "cancelled frees the slot" exactly as the existing `overlapsExisting` check does. API writers additionally take a per-instructor `pg_advisory_xact_lock` inside `overlapsExisting`: without it, two concurrent speculative insertions into the exclusion constraint can deadlock (40P01, observed live) instead of one cleanly raising 23P01, turning the loser into a 500. The constraint stays the backstop for lock-free writers, and a residual 40P01 from the flush is translated to the same 409.
- Flush-then-publish in the repository over moving publish after commit: smallest change that guarantees a losing request publishes nothing; the publisher stays synchronous as today (outbox for appointment-service is a separate ticket).
- Named-constraint translation first, SQLState only as a bounded fallback (23P01 when Hibernate reports no constraint name, 23514 only when the interval really is invalid, 40P01 for exclusion-insert deadlocks): named violations of other constraints rethrow untouched, at the cost of those documented fallbacks.
- Reporting DO block in the migration over a pre-flight script only: deployment fails loudly with named counts on any database that has bad rows, instead of a raw constraint error, and proves nothing was rewritten.

## Risk Assessment
- Hibernate may wrap the flush failure (`PersistenceException` / `ConstraintViolationException`); translation must unwrap causes and match constraint name or SQLState 23P01/23514 against our names only.
- A failed flush leaves the persistence context unusable; the use-case transaction must roll back without further repository/EventPublisher work. Tests assert no event for the loser.
- `merge` path (reschedule) must flush too, not only `persist`.
- Disposable-schema tests share one database: `CREATE EXTENSION IF NOT EXISTS` is database-wide and idempotent across schemas.
- Existing production data with overlaps would block migration by design; resolution is a manual data fix before deploy, never auto-rewrite.

## Execution Checklist
- [x] DPP-21 to In Progress; worktree `.worktrees/DPP-21-double-booking` on `fix/DPP-21-instructor-double-booking`
- [x] Prerequisite report on local DB: overlaps, invalid intervals, btree_gist install rights
- [x] Slice 1 (tracer): repository test - second overlapping save rejected; adjacent and cancelled reuse allowed. Red log, then migration + flush/translate. Green.
- [x] Slice 2: concurrent HTTP bookings - one 201, one 409, one row, one event. Red, then fix if needed. Green.
- [x] Slice 3: reschedule into a slot taken concurrently - 409, original time retained, no rescheduled event. Green.
- [x] Migration prerequisite proof: scratch schema with seeded overlap + invalid interval -> migration refuses and reports; rows unchanged.
- [x] Full `:appointment-service:test` green; rebuild local image, recreate container, verify constraint live.
- [x] Codex review + Claude review (one adversarial); fix valid findings, re-run proofs.
- [ ] Proof branch `proof/DPP-21`, PR in work-issue format, Jira comment. Done only on merge.


