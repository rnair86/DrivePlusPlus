# DPP-19 evidence

Branch: feat/DPP-19-course-outbox (commits a228065, 28beb0c, f3ab796, be87805)
Contract: design/outbox-reuse-decision.md sections 5-6. Plan: plans/Plan-DPP-19-Course-Outbox.md.

Commands (PowerShell, local PostgreSQL/RabbitMQ stack up):

- Red: `.\gradlew.bat :course-service:test --tests "*CourseOutboxIntegrationTest"` against the unmodified code -> 3/3 failed (`red-integration.log`).
- Green (relay disabled): `.\gradlew.bat :course-service:test` -> BUILD SUCCESSFUL (`green-course-service-test-relay-disabled.log`).
- Green (final): `.\gradlew.bat :course-service:test` -> BUILD SUCCESSFUL (`green-course-service-test.log`).
- Billing replay gate: `.\proof\DPP-19\verify-billing-replay.ps1` — rebuilds the course image,
  recreates the container with COURSE_OUTBOX_RELAY_ENABLED=true, enrolls through the real relay,
  confirms exactly one invoice, resets published_at to replay the same event_id, confirms still
  exactly one invoice (`billing-replay-gate.log`, ends with GATE PASS).

| Acceptance criterion | Proof | Result |
| --- | --- | --- |
| Each of the six operations commits business change + outbox row atomically; forced rollback publishes no event | CourseOutboxIntegrationTest committedOperationsStoreEventsAndRolledBackOnesStoreNone (all six ops, rollback row/event/session counts) | pass |
| Broker outage: queued events survive and are sent after recovery with original IDs and payloads | aBrokerOutageKeepsEveryEventAndANewRelayPublishesTheSameIdsAndRoster (fresh sender+relay, exactly-once per ID, wire contract incl. cent-scale coursePrice literal, date/time formats, per-event rosters) | pass |
| Replayed enrollment does not duplicate billing; retried class events retain captured audience | billing-replay-gate.log (true broker replay through payment-service listener -> 1 invoice before and after); scheduled roster excludes student enrolled during outage | pass |
| All six producers use the outbox after rollout | theOutboxPublisherIsTheOnlyCoursePublisher; RabbitMqEventPublisher and outgoing channel deleted | pass |
