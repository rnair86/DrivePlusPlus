# Plan DPP-19 Course Transactional Outbox

## Brief Description

Move all six course-service events (`course.enrollment.created`, `course.enrollment.withdrawn`, `class.batch.created`, `class.session.scheduled`, `class.session.rescheduled`, `class.session.cancelled`) from the direct SmallRye RabbitMqEventPublisher to the shared transactional outbox (`:dpp-outbox`, DPP-54), following the DPP-17 payment-service migration and the adoption contract in `design/outbox-reuse-decision.md` sections 5-6. Each business write and its outbox row commit atomically; the relay republishes with broker confirms, per-row backoff, and stable event IDs.

## Implementation Strategy

1. Test-first (red proof): add course-service test infrastructure adapted from payment-service — `DisposableInfrastructureResource` (disposable PostgreSQL schema, disposable exchange, recording queue bound to the course/class routing keys, `OutboxBrokerProxy` for outage simulation; course-service has no incoming channels so no incoming overrides) and `OutboxBrokerProxy` — plus `CourseOutboxIntegrationTest` covering all six operations: commit stores business row + pending outbox row, forced rollback stores neither, broker outage keeps rows pending with original IDs and a fresh relay delivers them with the wire contract intact (routing key = eventType, deliveryMode 2, payload JSON equal to stored payload, cent-scale `coursePrice`, roster snapshot in session payloads preserved across the outage even if enrollment changes meanwhile). Run it against the unmodified code and capture the failure log under `proof/DPP-19/`.
2. Production cutover: add `implementation(project(":dpp-outbox"))` to `course-service/build.gradle.kts`; delete `infrastructure/messaging/RabbitMqEventPublisher.kt` (the outbox publisher becomes the sole `DomainEventPublisher` bean; all six publishing use cases already run `@Transactional`, so no use-case changes are needed); add Flyway `V1.0.1__Create_outbox_events.sql` with the section 5.1 fresh-table DDL; replace the `mp.messaging.outgoing.dpp-events-out.*` block in `application.properties` with the `dpp.outbox.*` contract for `course_user`, starting with `dpp.outbox.relay.enabled=false`.
3. Rollout gates (contract section 6): DPP-54 shared module (Done), DPP-14 one-invoice-per-enrollment idempotency (Done), destination bindings verified in `local/rabbitmq/definitions.json` (`payment.q.enrollment-events` <- `course.enrollment.created`; `notif.q.class-events` <- `class.#`, `course.enrollment.#`). Deployment config ships `dpp.outbox.relay.enabled=false` (like payment-service today); enablement is explicit per environment via `DPP_OUTBOX_RELAY_ENABLED=true` (compose: `COURSE_OUTBOX_RELAY_ENABLED`) only after the billing-replay gate check passes end to end against the local stack (enroll through the real relay, replay the same event ID, exactly one invoice — script and log in `proof/DPP-19/`).
4. Update `CourseSecurityHttpTest` cleanup to also delete outbox rows for its tracked batch/session/enrollment ids, since HTTP flows now write outbox rows into the shared test database.
5. Run `:course-service:spotlessApply` and the full `:course-service:test`, capturing the green log under `proof/DPP-19/`. Verify all six producers use the outbox (sole-publisher assertion in the integration test plus a grep for the deleted direct publisher).

## Impacted Services

- `course-service`: `build.gradle.kts`, `application.properties`, new Flyway migration, deleted direct publisher, new integration test + disposable test resources, `CourseSecurityHttpTest` cleanup.
- No changes to `dpp-outbox`, `dpp-commons`, consumers (payment-service enrollment listener, notification-service), or other services. Routing keys, payload shapes, sources, and stable event IDs are preserved, so downstream contracts are unchanged.

## Architecture Justification

Option A from the DPP-49 decision: the opt-in `:dpp-outbox` module is the single proven runtime (confirm-mode AMQP, `FOR UPDATE SKIP LOCKED` claims, backoff, retention cleanup, lossless numeric reconstruction). Copying it per service (option C) was rejected in DPP-49 for drift; the SmallRye emitter (option D) was disproved by pilot evidence. Service-local table ownership and `@Transactional` use-case boundaries are preserved, matching DPP-17 exactly.

## Risk Assessment

- Sole-publisher cutover: if both the direct publisher and outbox publisher were beans, CDI would be ambiguous; deleting `RabbitMqEventPublisher` and its channel config in the same change avoids that (DPP-17 precedent).
- `OutboxEventPublisher` is `@Transactional(MANDATORY)`: every publish already runs inside a `@Transactional` use case, but the integration test must prove rollback leaves no row for each of the six operations, not just enrollment.
- Flyway version: course-service has only `V1.0.0`, so `V1.0.1` is next unused; disposable-schema tests exercise it on a fresh schema.
- Payload precision: enrollment payloads carry BigDecimal `coursePrice`; the relay's lossless reconstruction must keep cent scale on the wire (asserted in the outage/contract test).
- Roster snapshot: session payloads capture `recipientIds` at scheduling time; a retry after roster changes must replay the stored payload, not recompute (asserted by enrolling a new student during the simulated outage).
- Relay enablement: enabling in deployment config before gates pass would risk duplicate billing on replay; DPP-14 is done, and enablement happens only after the disabled-relay suite is green, with the gates recorded in a config comment.
- Existing DPP-18 HTTP tests write outbox rows to the shared test database once the publisher swaps; cleanup must delete them to avoid cross-test pollution.
- `SessionChangeRepositoryTest.RecordingEventPublisher` was a CDI `@Alternative` bean, which hijacked `DomainEventPublisher` injection in every Quarkus test (found by the red run: outbox rows never written). Converted to a plain class passed to manually constructed use cases in that one test.

## Execution Checklist

- [x] Add disposable test infrastructure and `CourseOutboxIntegrationTest`; run red and capture `proof/DPP-19/red-integration.log`. (3/3 failed: missing `outbox_events`, direct publisher still active.)
- [x] Add `:dpp-outbox` dependency, Flyway `V1.0.1` outbox table, `dpp.outbox.*` config (relay disabled), delete direct publisher.
- [x] Update `CourseSecurityHttpTest` cleanup for outbox rows; remove the now-vestigial DPP-18 disposable-exchange resource and assert on outbox row counts instead. Converted `SessionChangeRepositoryTest.RecordingEventPublisher` from a CDI alternative to a plain class (it was hijacking publisher injection in all Quarkus tests).
- [x] Run full `:course-service:test` with relay disabled; capture green log.
- [x] Verify billing-replay gate end to end on the local stack (real relay publish + same-ID replay -> exactly one invoice; `proof/DPP-19/billing-replay-gate.log`). Ship relay disabled in deployment config with explicit env enablement (review correction: payment/preference ship `false`; baked-in `true` was reverted).
- [x] Reviews: Codex, Claude, and one adversarial review via delegation; address findings. (Codex P1 billing gate verified end to end on the local stack; session rollback/recovery/wire gaps strengthened. Claude/adversarial high: HTTP tests isolated on a disposable schema; relay restored to disabled-by-default with explicit env enablement, comment corrected to cite the payment binding.)
- [x] Open PR with evidence table; post Jira progress comment (ticket already In Progress).
