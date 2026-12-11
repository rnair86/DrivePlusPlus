# Plan DPP-20 Appointment Roles and Ownership

## Brief Description

Enforce role and ownership checks in the appointment-service REST API (Jira DPP-20, task DPP-032). Students view, book, reschedule, and cancel only their own appointments. Instructors view and complete assigned lessons and change only their own availability. Administrators manage all appointments and availability. Availability reads stay open to signed-in callers. Denied calls change no data and publish no events; unauthenticated calls receive 401.

## Implementation Strategy

Follow the DPP-13/DPP-18 pattern: authorization in the REST adapter with paired `@RolesAllowed` and explicit in-method checks; core/application stay framework-free. Ownership by ID needs the stored record, so add a small `GetAppointmentUseCase` used by the resource before mutations (the scheduled reminder job keeps calling use cases directly, with no caller).

Access matrix (subject compared raw to `UUID.toString()`, rejecting uppercase/short/non-JWT forms):

- `POST /appointments` (book): ADMIN any student; STUDENT self only; INSTRUCTOR denied. Platform: `@RolesAllowed("ADMIN", "STUDENT")`.
- `GET /appointments` (list): ADMIN as filtered. STUDENT scoped to self — a `studentId` filter different from the subject is 403, an omitted filter is forced to the subject. INSTRUCTOR scoped to self similarly via `instructorId`. Roleless/non-JWT callers are 403. Platform: `@RolesAllowed("ADMIN", "STUDENT", "INSTRUCTOR")`, scoping enforced in-method.
- `PUT /{id}` reschedule and `DELETE /{id}` cancel: ADMIN, or the owning STUDENT. INSTRUCTOR denied (the ticket grants instructors view/complete/availability only). Load first: missing appointment is 404 for ADMIN and 403 for non-admins so students cannot probe existence.
- `POST /{id}/complete`: ADMIN or the assigned INSTRUCTOR (subject equals stored `instructorId`). Students denied even for their own appointment. Same missing-id handling.
- `POST /availability`: ADMIN any instructor; INSTRUCTOR own only; STUDENT denied. `@RolesAllowed("ADMIN", "INSTRUCTOR")`.
- `GET /availability`: open to signed-in callers for booking (no role annotation, as with course catalog reads after DPP-18 review).

Assumption to surface in review: a token carrying both STUDENT and INSTRUCTOR is treated as instructor for list scoping but still denied booking (registrations issue exactly one role; behavior is fail-closed for self-service booking).

Tests first: extend `AppointmentResourceTest` and `AvailabilityResourceTest` with an identity helper (default administrator) and rejection matrices asserting zero use-case calls; run them against resources with only the identity constructor added and capture the red log. Then implement. Add `GetAppointmentUseCase` unit coverage. Add `AppointmentSecurityHttpTest` (disposable schema + disposable exchange so direct-publisher events never reach the shared topology) proving 401/403/success and unchanged rows.

## Impacted Services

- `appointment-service` REST: `AppointmentResource`, `AvailabilityResource`, their unit tests, new HTTP security test + disposable test resource + JWT test key helper.
- `appointment-service` application: new `GetAppointmentUseCase` + unit coverage.
- No database/Flyway/messaging/other-service changes. Reminder job unchanged.

## Architecture Justification

Same as DPP-18: checks at the web adapter keep security types out of core/application, and loading the appointment through a read use case keeps repositories out of the resource. In-method checks duplicate `@RolesAllowed` so plain unit tests prove denial with zero use-case calls; the framework annotation enforces the same rule over HTTP.

## Risk Assessment

- List scoping: omitting filters must scope to the caller, never widen to all rows; a mismatched explicit filter is 403 rather than silently rescoped, matching DPP-18 enrollment reads.
- Existence disclosure on by-ID mutations: non-admins get 403 for missing and foreign appointments alike (admins keep 404).
- Complete on a missing appointment previously no-oped with 204; loading first makes admin receive 404 — a deliberate, noted behavior change.
- Instructor reschedule/cancel denial is the literal reading of the ticket's capability list; flagged for reviewers.
- HTTP tests must not leak direct-publisher events to the shared broker: disposable schema plus disposable exchange (the DPP-18 lesson).
- Dual-role tokens: fail-closed for booking, instructor-scoped for lists (see assumption above).

## Execution Checklist

- [x] Add failing authorization cases to `AppointmentResourceTest` and `AvailabilityResourceTest`; capture red log under `proof/DPP-20/`. (6 new tests failed pre-checks, existing tests passed.)
- [x] Add `GetAppointmentUseCase` with unit coverage.
- [x] Enforce the access matrix in `AppointmentResource` and `AvailabilityResource`.
- [x] Add `AppointmentSecurityHttpTest` HTTP coverage (401/403/success/unchanged rows, disposable schema+exchange).
- [x] Run `:appointment-service:test`, capture green log.
- [x] Reviews with Codex and Claude via delegation; address findings; re-run proofs touched by fixes. (Claude: final-state mutation guard, canonical list subjects, dual-role + published-event assertions. Codex: canonical subjects and HTTP denial assertions; both already covered by the Claude fix round except the other-instructor count, added after.)
- [x] Open PR with evidence table; ticket already In Progress with progress comments.
