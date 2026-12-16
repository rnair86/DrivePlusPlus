# DPP-42 evidence

### Run 2026-12-16T17:40:00Z
- Revision: `7d7fa59` (code in `839f7d4`; `5755d70` adds the design-doc line and plan file; `7d7fa59` extends the guard test to constructor and parameter annotations)
- Environment: local (Postgres and RabbitMQ from `local/docker-compose.infrastructure.yml`), Gradle via `.\gradlew.bat`
- Execution:
  - `docker compose -f local/docker-compose.infrastructure.yml up -d`
  - `.\gradlew.bat :notification-service:test` (full suite, run at `839f7d4`; the later guard change was rerun as `NotificationUseCasesTest`: 58 tests, 0 failures)
  - `.\gradlew.bat :notification-service:test --tests "*NotificationUseCasesTest.useCasesCarryNoFrameworkAnnotations*"` with a temporary `@ApplicationScoped` on `ListTemplatesUseCase`: failed as expected; annotation reverted
  - Same guard with a temporary `@jakarta.inject.Inject` on the `ListTemplatesUseCase` constructor: failed as expected (`ListTemplatesUseCase @jakarta.inject.Inject`); reverted
  - `.\gradlew.bat :notification-service:spotlessCheck`
  - Source grep for framework imports and annotations under `application/`: zero hits; under `core/`: zero hits
- Artifacts: none beyond this file. Raw JUnit XML is not published because it contains local JDBC URLs.

## Verification Verdict

Verification: Verified
Passed: 10 | Failed: 0 | Not run: 0

## Evidence Table

| Criterion | Scenario | Expected | Observed | Status |
|---|---|---|---|---|
| AC1 | No framework imports or annotations in `core/` and `application/` | Zero hits | Zero hits | pass |
| AC1 | Guard test fails when a framework annotation is restored | Test fails | Failed on `ListTemplatesUseCase @jakarta.enterprise.context.ApplicationScoped`; passes after revert | pass |
| AC1 | Application use cases constructed and exercised without Quarkus | Plain JUnit tests pass | `NotificationUseCasesTest`: 58 tests, 0 failures | pass |
| AC2 | Claim commits before provider call; outcome commits separately; recovery keeps provider key | Recovery and claim tests pass | `NotificationDeliveryRecoveryTest`: 7 tests, 0 failures | pass |
| AC2 | Consumer claim, broker, and retry paths | Pass | `NotificationConsumersBrokerTest`: 13 tests, 0 failures | pass |
| AC3 | Claims, retries, quiet-hours deferral, supersession, template and cache behavior unchanged | Pass | `NotificationUseCasesTest` (58), `PanacheNotificationRepositoriesTest` (29), `QuietHoursCalculatorTest` (8) pass | pass |
| AC3 | Listener dispatch and preference cache updates | Pass | `NotificationListenerTest`: 12 tests; `PreferenceUpdatedEnvelopeJsonTest`: 5 tests; `DomainEventMappingTest`: 12 tests, all 0 failures | pass |
| AC3 | Template REST and history REST behavior | Pass | `NotificationResourceTest`: 9 tests; `NotificationResourceHttpTest`: 6 tests, 0 failures | pass |
| Suite | Full `:notification-service:test` | 0 failures | 171 tests, 0 failures, 0 errors, 0 skipped | pass |
| Style | `:notification-service:spotlessCheck` | Pass | BUILD SUCCESSFUL | pass |
