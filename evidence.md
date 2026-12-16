# DPP-41 evidence

### Run 2026-12-16T15:25:00Z
- Revision: `4aacdb7` (code and tests; later commit `42eea9f` changes only the plan file)
- Environment: local (Postgres and RabbitMQ from `local/docker-compose.infrastructure.yml`), Gradle via `.\gradlew.bat`
- Execution:
  - `docker compose -f local/docker-compose.infrastructure.yml up -d`
  - `.\gradlew.bat :notification-preference-service:test` (full suite)
  - `.\gradlew.bat :notification-preference-service:test --tests "*PreferenceUseCasesTest*"` (after adding the guard test)
  - Negative check: temporarily added `@ApplicationScoped` to `TogglePreferenceUseCase`; the guard test failed; annotation reverted
  - `.\gradlew.bat :notification-preference-service:spotlessCheck`
  - Source grep for `jakarta.` / `io.quarkus.` imports under `core/` and `application/usecase/PreferenceUseCases.kt`: zero hits
- Artifacts: none beyond this file. Raw JUnit XML is not published because it contains local JDBC URLs.

## Verification Verdict

Verification: Verified
Passed: 10 | Failed: 0 | Not run: 0

## Evidence Table

| Criterion | Scenario | Expected | Observed | Status |
|---|---|---|---|---|
| AC1 | Core and application have no Quarkus/Jakarta imports | Zero framework imports | Zero hits in `application/usecase/PreferenceUseCases.kt` and `core/` | pass |
| AC1 | Guard test fails if a framework annotation is restored | Test fails | Failed at `PreferenceUseCasesTest.kt:416` with the temporary annotation; passes after revert | pass |
| AC1 | Plain use cases constructible without Quarkus | Plain JUnit tests construct use cases directly | `PreferenceUseCasesTest`: 14 tests, 0 failures | pass |
| AC2 | Owner-only REST access; non-owner, non-UUID, and unauthenticated rejected | 200 for owner, 401 or 403 otherwise, no change | `PreferenceResourceHttpTest`: 6 tests, 0 failures; `PreferenceResourceTest`: 4 tests, 0 failures | pass |
| AC2 | Insert-only default seeding on registration (replay and late registration keep opt-outs) | Saved opt-outs and row counts unchanged | `UserRegisteredListenerDatabaseTest`: 3 tests, 0 failures; `UserRegisteredListenerTest`: 2 tests, 0 failures | pass |
| AC3 | Rollback on second item rolls back all rows and events | No rows, no outbox rows | `aFailureOnTheSecondItemRollsBackEveryChangeAndEvent` passed | pass |
| AC3 | Commit-time failure leaves no change and no event | No rows, no outbox rows | `aCommitTimeFailureLeavesNoChangeAndNoEvent` passed | pass |
| AC3 | Rolled-back toggle leaves no change and no event | No rows, no outbox rows | `aRolledBackToggleLeavesNoChangeAndNoEvent` passed | pass |
| AC3 | Committed edit and toggle stay pending; broker outage then relay keeps identity | Pending rows; same event id after relay | `PreferenceOutboxIntegrationTest`: 7 tests, 0 failures; `PreferenceRelayStartupTest`: 1 test, 0 failures | pass |
| Suite | Full `:notification-preference-service:test` | 0 failures | 52 tests, 0 failures, 0 errors, 0 skipped | pass |
| Style | `:notification-preference-service:spotlessCheck` | Pass | BUILD SUCCESSFUL | pass |
