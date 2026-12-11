# Plan: DPP-57 class-session event contracts

## Brief Description

Remove notification-service's test dependency on course-service. Share the class-session wire envelopes as JSON fixtures: course-service proves the outbox relay delivers those envelopes, and notification-service proves it notifies the roster when it receives them. Move notification migrations back to `db/migration`.

## Implementation Strategy

1. Add `contracts/` as a test resource root for course-service and notification-service, so fixtures load as `/events/<eventType>.json`.
2. In `CourseOutboxIntegrationTest`, schedule, reschedule, and cancel one session through the real use cases with batch `...d310`, student `...d311`, and instructor `...d312` (2026-11-03 09:00-11:00 at Room 1, then 2026-11-10 13:00-15:00, then cancel). The batch row is saved with that id because `CreateClassBatchUseCase` assigns a random id. Relay the outbox and read the three broker deliveries. Assert `eventId` is a UUID and `occurredAt` is an ISO-8601 instant, replace those plus `payload.sessionId` with the ticket placeholders, and compare each tree to its fixture. Capture the three fixtures from that run. Do not hand-write them.
3. Add `publishRawAsOutboxRelay` and rewrite `classSessionChangesNotifyTheRecordedRoster` to publish the fixtures with a fresh `eventId`. Delete the course-service use-case fakes and the `testImplementation(project(":course-service"))` dependency.
4. `git mv` `notification-service/src/main/resources/db/notification` to `db/migration` and delete `quarkus.flyway.locations=db/notification`. Remove the `db/notification` sentence from system design section 7.3.
5. Proof: both test suites and `spotlessCheck`, the notification test classpath, a producer failure after a temporary payload field rename (then revert), and a rebuilt notification image whose Flyway validates the existing database.

## Impacted Services

- course-service: one producer contract test and a test resource directory.
- notification-service: broker test, test dependency, Flyway location, migration folder (file contents unchanged).
- `contracts/events/`: three class-session envelopes.
- `docs/system-design/driving-school-system-design.md`: section 7.3.

## Architecture Justification

Services share the wire contract, not each other's modules. DPP-56 showed that a test dependency on course-service leaks its CDI beans and Flyway migrations into notification-service. Fixtures keep the producer and consumer checks without that coupling. Flyway history stores version, description, script name, and checksum, not the folder, so moving the files back does not change an applied database.

## Risk Assessment

- The batch id is fixed, so a second insert of `...d310` in the same schema fails. The test class uses a disposable schema and inserts that id once.
- Re-serializing a fixture on the consumer side changes bytes but not the JSON tree. Dedup uses the replaced `eventId`.
- A new notification migration placed in `db/notification` would be ignored after this change. The design doc goes back to the shared `db/migration` path.
- Local image rebuild uses this worktree as the compose context. It replaces the running `dpp/notification-service` image with this branch.

## Execution Checklist

- [x] Add `contracts/` as a test resource root on both services
- [x] Capture the three class-session fixtures from a real course outbox relay
- [x] Assert producer deliveries match the fixtures after normalizing `eventId`, `occurredAt`, and `sessionId`
- [x] Publish fixtures from the notification broker test and delete the course-service test dependency
- [x] Move notification migrations back to `db/migration` and update the design doc
- [x] Run both test suites, `spotlessCheck`, and the test classpath check
- [x] Confirm a renamed payload field fails the producer contract test, then revert
- [x] Rebuild the notification image and confirm Flyway validates 5 migrations
- [x] Cross-family review. Rejected the CI change-filter finding: DPP-57 leaves `contracts/` routing to DPP-59, and this pull request already changes both service directories.
- [x] Open the pull request
