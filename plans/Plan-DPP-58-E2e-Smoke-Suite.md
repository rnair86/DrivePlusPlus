# Plan: DPP-58 end-to-end smoke suite

## Brief Description

Add an `e2e-tests` Gradle module with three JUnit tests that drive registration, enrollment-to-invoice, and class-session notification over HTTP against the local compose stack. The suite runs only from `e2eTest`, not from `test` or `build`.

## Implementation Strategy

1. Include `e2e-tests` and apply `dpp.kotlin-library`. Depend on JUnit Jupiter, the JUnit platform launcher, and Jackson from the catalog. Use the Quarkus platform BOM so those JUnit coordinates resolve the same way as `dpp-outbox`. Disable `test`. Register `e2eTest` and forward `e2e.userUrl`, `e2e.courseUrl`, `e2e.paymentUrl`, `e2e.notificationUrl`, `e2e.adminEmail`, and `e2e.adminPassword`. URL defaults are ports 8080, 8081, 8084, and 8086.
2. HTTP helper: JDK `HttpClient`, 5 second connect timeout, 10 second request timeout. `eventually` retries assertion failures and transport errors for 60 seconds every 500 milliseconds, then fails with the last status and body or the last transport error.
3. Each test creates its own people and course with a random suffix. Courses are `THEORY` at `100.00`.
4. Tests: student registration reaches one `STUDENT_REGISTERED` row with status `SENT`; enrollment produces an invoice with that `enrollmentId`; a scheduled session produces one shared `CLASS_SESSION_SCHEDULED` `SENT` row for the student and the instructor.
5. README section: start infrastructure, build images, start services with `COURSE_OUTBOX_RELAY_ENABLED=true`, then run `e2eTest` with the admin of that database.

## Impacted Services

- New `e2e-tests` module and `settings.gradle.kts`.
- Root `README.md`.
- No service or compose changes.

## Architecture Justification

The suite calls the running services over HTTP and waits for the broker, outbox relay, and notification log. That is the wiring unit and contract tests do not cover. Keeping it off `test` and `build` means a normal build does not need the stack.

## Risk Assessment

- The course relay is off unless `COURSE_OUTBOX_RELAY_ENABLED=true`. Enrollment and session tests time out without it.
- Bootstrap credentials create an admin only on an empty account table. The suite uses whatever admin already exists.
- A 60 second poll can pass against a slow machine and still fail if a consumer is down. The failure message has to show the last response or transport error.

## Execution Checklist

- [x] Add the module, HTTP helper, and three tests
- [x] Document how to run the suite
- [x] `e2e-tests:build` passes and runs no e2e test
- [x] Run the suite twice against the local stack
- [x] Stop notification-service and confirm the registration and session tests fail within 60 seconds with the last error
- [x] Keep `e2eTest` from being skipped as up to date, and bound every request by the test's 60 second deadline
- [x] Cross-family review with Codex and Antigravity. `doNotTrackState` covers up-to-date checks and the build cache. The 60-second budget starts at test entry. Blank `sourceEventId` values are ignored.
- [x] Open the pull request
