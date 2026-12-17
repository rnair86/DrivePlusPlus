# Plan DPP-46: Move test-service framework wiring into adapters

**Brief Description:** Remove Quarkus and Jakarta imports from test-service core and application code. Build the use cases from CDI outside those packages, and move the transaction for scheduling, rescheduling, cancellation, result recording, and reminder processing onto adapters so the row lock and outbox writes stay in one commit.

## Implementation Strategy

Follow the appointment-service shape from DPP-45. Each transactional operation gets an application port and a plain use-case class. An `@ApplicationScoped` adapter implements the port, holds `@Transactional` (default `REQUIRED`, so it still joins an outer transaction and the repository row lock), and delegates. Read-only get and list use cases are built by `@Produces`. `TestResource` and `TestReminderJob` depend on those ports.

`TestOutboxIntegrationTest` already exists from DPP-24. Retarget its injections at the ports. Unit tests keep constructing the plain classes and gain the framework-import and annotation checks. The test task tracks the scanned Kotlin files, because an unused import does not change the class file and would otherwise leave the scan cached.

Slices:

1. Mutation ports, adapters, and read producers. Point `TestResource` and the outbox test at the ports. Run `TestUseCasesTest` and `TestResourceTest`.
2. Reminder port and adapter. Point the job and outbox test at the port. Run `ReminderUseCaseTest`.
3. Framework checks, Gradle test inputs, and the design-doc census. Run the use-case tests, then `:test-service:test` with local PostgreSQL and RabbitMQ, then Spotless.

## Impacted Services

- `test-service` use cases, new adapters and producers, `TestResource`, `TestReminderJob`, listed tests, `build.gradle.kts`.
- One sentence in `docs/system-design/driving-school-system-design.md` and the reminder-job sketch.
- No schema, HTTP, or event contract changes. No other service.

## Architecture Justification

Appointment-service already uses ports plus adapters for this rule. `@Transactional` on the adapter method the resource or job calls keeps the lock and the outbox insert in the same transaction. Leaving the use-case class as a bean would make injection ambiguous or drop the transaction.

## Risk Assessment

- Every CDI injection of a former transactional use case must use the port, or deployment fails.
- `@Transactional` must stay on the adapter method, not a private delegate.
- Default `REQUIRED` must stay so an outer test transaction still shares the locked row.
- This ticket adds no Flyway migration. Integration tests use the shared local database.

## Execution Checklist

- [x] Slice 1: mutation ports, adapters, producers, resource and outbox injections, unit tests
- [x] Slice 2: reminder port, adapter, job, unit tests
- [x] Slice 3: framework checks, Gradle inputs, design doc
- [x] `:test-service:test` and Spotless (78 tests, 0 failures)
- [ ] Prove it works, self-review, Codex review, PR
