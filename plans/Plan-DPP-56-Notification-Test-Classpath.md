# Plan: DPP-56 notification-service test classpath

## Brief Description
`:notification-service:test` fails on `main` since DPP-19. Its `course-service` test dependency now brings two things into notification-service tests: the `dpp-outbox` module (a second `DomainEventPublisher` bean, so ArC fails with `AmbiguousResolutionException`) and course-service's `db/migration` files (Flyway then sees course's `V1.0.1__Create_outbox_events.sql` as a notification migration). Remove both leaks.

## Implementation Strategy
1. Red: run `:notification-service:test` on unchanged `main` against local infra; keep the failing output (ambiguous `DomainEventPublisher`).
2. Exclude module `dpp-outbox` from `testImplementation(project(":course-service"))` in `notification-service/build.gradle.kts`.
3. Move notification-service migrations from `db/migration` to `db/notification` and set `quarkus.flyway.locations=db/notification`, so no other module's `db/migration` is scanned.
4. Green: re-run the suite, check classpaths, `spotlessCheck`, rebuild the local image and confirm Flyway validates the existing database.

## Impacted Services
- notification-service: test classpath, Flyway location (production config), migration file paths (content unchanged).
- docs/system-design: note the notification migration folder.

## Architecture Justification
The broker test deliberately runs real course-service use cases (DPP-12), so the dependency stays. Flyway history stores version, description, script name and checksum but not folder, so moving files is safe for applied databases. Rejected: a `classes`-only Gradle variant (Quarkus loads the bare classes directory in the app class loader, causing `LinkageError`), test-only `removed-resources` (must be updated for every new course migration), and dropping the dependency (loses the producer-to-consumer check).

## Risk Assessment
- Notification migrations now live in a folder that differs from other services; documented in the design doc.
- New notification migrations must go in `db/notification`; a file put in `db/migration` would be silently ignored.
- PR CI only tests changed services, so cross-module regressions can still slip through (follow-up, out of scope).

## Execution Checklist
- [x] Reproduce failure locally (red), save output
- [x] Exclude `dpp-outbox` from the course-service test dependency
- [x] Try classes-only dependency (rejected: `LinkageError` under Quarkus class loading)
- [x] Move notification migrations to `db/notification` and update `quarkus.flyway.locations`
- [x] Verify test and runtime classpaths
- [x] Run notification-service tests (80 pass) and spotlessCheck
- [x] Rebuild local image; Flyway validates 5 migrations, no migration needed
- [x] Update system design doc
- [x] Prove it works (evidence table)
- [x] Cross-family review (Codex GPT-6.2 Sol, adversarial: no significant findings)
- [x] Open PR
