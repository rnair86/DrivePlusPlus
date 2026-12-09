# Plan: DPP-12 notify the class roster when a session changes

## Brief Description

When a class session is scheduled, rescheduled, or cancelled, publish the active students and the assigned instructor as they are at that moment, and have notification-service send each of them the matching email. A later roster change must not change who a retry notifies. Payloads that predate the roster are ignored.

## Implementation Strategy

- In course-service, read active enrollment student IDs for the session's batch and append the batch instructor. Store that distinct list, plus the session timing (previous and new times on a reschedule), on the existing `class.session.scheduled`, `class.session.rescheduled`, and `class.session.cancelled` events. Keep those routing keys.
- In notification-service, map those three event types to `CLASS_SESSION_SCHEDULED`, `CLASS_SESSION_RESCHEDULED`, and `CLASS_SESSION_CANCELLED`. Read recipients only from `recipientIds`. Skip invalid IDs, ignore a missing roster, and pass each id once. Substitute the timing fields into the seeded email templates. Existing preference checks suppress opt-outs.
- Bind the three routing keys on the disposable class-events queue and cover producer payload, routing, and the consumer in the broker test.

## Impacted Services

- `course-service` session use cases and enrollment repository
- `notification-service` domain-event mapping, template rendering, template seed migration, and the class-events broker test
- Event catalog row for `class.session.cancelled` in `docs/system-design/driving-school-system-design.md`

## Architecture Justification

The audience is copied into the event at publish time. Notification-service never calls course-service back, so a redelivery uses the same recipients. That matches the current fire-and-forget event style and does not wait for the course-service outbox (DPP-19).

## Risk Assessment

- In-flight messages without `recipientIds` must not fail the consumer.
- Duplicate student and instructor IDs must not send two emails.
- Withdrawn and completed enrollments must stay off the list.
- The broker test topology currently does not bind `class.session.*`. Forgetting that binding would make the integration test miss the queue.
- Template placeholders that are absent on an old payload stay unsubstituted. Those payloads have no recipients, so they are not sent.

## Execution Checklist

- [x] Extend session use-case tests for the recorded roster and timing
- [x] Publish the roster and timing from schedule, reschedule, and cancel
- [x] List only active enrollment student IDs
- [x] Map the three class events, seed templates, and render timing
- [x] Cover routing and the consumer, including a missing roster and an opt-out
- [x] Update the event catalog for the cancelled payload
- [x] Run the affected tests, then the full test suite
- [x] Address the review: publish the course-service session events through RabbitMQ and acknowledge by event id
- [x] Merge an existing class session on save, and skip template seed rows that already exist
- [x] Assert the six class emails with literal times and distinct addresses
