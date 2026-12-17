# Plan DPP-45: Move appointment-service framework wiring into adapters

**Brief Description:** Remove Quarkus and Jakarta imports from appointment-service core and application code. Construct the use cases from CDI outside the application layer, and move transaction boundaries for appointment mutations, availability changes, and scheduled reminders onto adapters so booking, reschedule, cancel, complete, availability, and outbox reminder checks keep their current behavior.

## Implementation Strategy

Follow the course-service shape from DPP-44. Transactional operations get an application port and a plain use-case class. An `@ApplicationScoped` adapter in `infrastructure/adapter` implements the port, holds `@Transactional` (default `REQUIRED`, so it still joins an outer transaction), and delegates to the plain class. Read-only use cases stay plain classes and are built by `@Produces` methods. REST resources and `AppointmentReminderJob` depend on those ports or produced classes, so they still call the same operations through the transactional bean.

`AppointmentOutboxIntegrationTest` already exists from DPP-22. Retarget its injections, and the lock tests in `PanacheAppointmentRepositoryTest`, at the ports so commit, rollback, and concurrent reminder or row-lock checks run inside the new boundary. Unit tests keep constructing the plain classes and gain the same framework-import and annotation checks course-service uses.

Slices, each left compiling:

1. Appointment mutation ports, adapters, and read-use-case producers. Point `AppointmentResource` and the repository and outbox tests at the ports. Run the use-case unit tests.
2. Availability port and adapter. Point `AvailabilityResource` and its tests at the port. Run the availability unit tests.
3. Reminder port and adapter. Point the reminder job and outbox test at the port. Run the reminder unit tests, then the full `:appointment-service:test` with local PostgreSQL and RabbitMQ, then Spotless.

## Impacted Services

- `appointment-service` application use cases, new infrastructure adapters and producers, `AppointmentResource`, `AvailabilityResource`, `AppointmentReminderJob`.
- Unit tests `AppointmentUseCasesTest`, `AvailabilityUseCasesTest`, `ReminderUseCaseTest`.
- `AppointmentResourceTest`, `AvailabilityResourceTest` (port types).
- `PanacheAppointmentRepositoryTest`, `AppointmentOutboxIntegrationTest` (inject transactional ports).
- No schema, HTTP, or event contract changes. No other service.

## Architecture Justification

Course-service already solved this with ports plus adapters. Putting `@Transactional` on the adapter preserves one transaction around repository writes and outbox inserts, including when a test starts `QuarkusTransaction.requiringNew()` and the adapter joins it. Leaving the use-case class as a CDI bean would make injection ambiguous or would drop the transaction if a caller received the class instead of the adapter.

## Risk Assessment

- Injecting the plain class after it stops being a bean fails deployment. Every CDI injection of a former transactional use case must use the port.
- `@Transactional` on a private delegate call would not start a transaction. The annotation stays on the adapter method the resource or job calls.
- Default `REQUIRED` must stay so lock tests that open an outer transaction still share one database backend with the use case.
- Integration tests need the shared local PostgreSQL and RabbitMQ. A test run can apply Flyway migrations; this ticket adds none.

## Execution Checklist

- [x] Slice 1: appointment mutation ports, adapters, producers, resource and injection updates, framework checks, unit tests
- [x] Slice 2: availability port, adapter, resource and test updates, unit tests
- [x] Slice 3: reminder port, adapter, job and outbox injection, unit tests
- [x] `:appointment-service:test` with local PostgreSQL and RabbitMQ, then Spotless (101 tests, 0 failures; spotlessCheck passed)
- [ ] Prove it works, self-review, Codex cross-family review, PR
