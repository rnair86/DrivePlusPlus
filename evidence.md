# DPP-46 verification evidence

### Run 2026-12-17T00:40:00Z
- Production revision for the full suite: `8a98d3cd20a95e64c956025465733ca18f97cfbd`
- Final reviewed revision: `0a66e6dc864c906ee81abc44f60cd71d7afa8e63`
- Later commits change only the architecture scanner tests and the design sketch. `TestUseCasesTest` was re-run on the final revision: 35 tests, 0 failures.
- Environment: local PostgreSQL and RabbitMQ already running. `.\gradlew.bat :test-service:spotlessCheck :test-service:test --offline`
- Artifacts: [test-service-test.log](test-service-test.log), [TestUseCasesTest.xml](TestUseCasesTest.xml), [ReminderUseCaseTest.xml](ReminderUseCaseTest.xml), [TestOutboxIntegrationTest.xml](TestOutboxIntegrationTest.xml)

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| No Quarkus or Jakarta imports in core or application, and use-case tests run without Quarkus | Plain JUnit source scan and annotation checks | Those checks pass | TestUseCasesTest 35 tests, 0 failures, including the scan. ReminderUseCaseTest 3 tests, 0 failures | TestUseCasesTest.xml, ReminderUseCaseTest.xml | pass |
| Reschedule, cancel, and result recording lock the row before checking state | Plain tests reject a closed or missing locked row | Lock result drives the rejection | Passing cases include throwsWhenReschedulingACompletedTestAndPublishesNothing, throwsWhenCancellingACompletedTest, throwsWhenRecordingAResultForACompletedTest | TestUseCasesTest.xml | pass |
| Mutations and reminders commit state and outbox records together | TestOutboxIntegrationTest | Commit, rollback, and broker retry pass | 20 tests, 0 failures, including aCommittedScheduleStoresTheEventAndARolledBackScheduleStoresNone, rescheduleCancelResultAndReminderRollBackWithTheirEvents, and aBrokerOutageKeepsEveryEventAndANewRelayPublishesTheSameIds | TestOutboxIntegrationTest.xml | pass |

Verification: Verified. Passed: 3. Failed: 0. Not run: 0.
Full suite on the production revision: 78 tests, 0 failures. Spotless passed.
