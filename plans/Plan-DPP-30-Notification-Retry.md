# DPP-30 Retry Notification Failures Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A temporary notification failure schedules another attempt on the same delivery row, and a missing template is a final configuration failure with no send and no retry.

**Architecture:** Keep the existing `DEFERRED` row and the one-minute deferred job as the retry schedule. The initial send path stops throwing for a retryable provider result or an unavailable recipient lookup, and instead stores the next attempt time, template values, and attempt count on that row. Five temporary attempts or one hour from the first temporary failure becomes `FAILED`. A missing template becomes `FAILED` immediately. Crashes still leave `CLAIMED` so redelivery reuses the provider key.

**Tech Stack:** Kotlin, Quarkus, JUnit 5, PostgreSQL, Flyway, Gradle.

## Global Constraints

- Clean architecture: new rules stay in the application use cases and the domain model. No new framework types in `core`.
- No new dependencies.
- Do not edit an applied Flyway migration. Add `V9.0.0` only.
- Expected values in tests are literals, not values recomputed the way production code computes them.
- One vertical slice at a time: failing test, watch it fail, minimal code, watch it pass.
- Error text must not contain a recipient address or a provider secret.

## Brief Description

Jira DPP-30 (backlog DPP-018). Temporary provider and recipient-lookup failures are retried with bounded backoff on the same `notification_log` row. Repeated failures, the attempt cap, the elapsed-time cap, and a stale reminder all stop on a visible terminal row. An absent template is a visible configuration failure: no provider call and no automatic retry.

## Implementation Strategy

Seams, taken from the ticket's named tests (this run cannot wait for a separate confirmation):

| Seam | What it catches | What it misses |
| --- | --- | --- |
| `ProcessDomainEventUseCase.execute` and `ProcessDeferredDeliveriesUseCase.execute` in `NotificationUseCasesTest` | Schedule, backoff, same provider key, no duplicate send, attempt cap, elapsed cap, stale reminder, missing template, lookup failure | Real PostgreSQL locking and restart |
| `DomainEventListener.dispatch` in `NotificationListenerTest` | A finished use case (scheduled retry) lets the listener return so the broker can ack; a crash still propagates so the broker can redeliver | The retry decision itself |
| `NotificationLogRepository` in `NotificationDeliveryRecoveryTest` | `attempt_count` and `next_attempt_at` survive a new transaction; a terminal row is not claimed again; two workers cannot both claim one due row | Rendering and the email provider |

Bounds, chosen because the ticket requires bounds but does not name numbers:

- At most 5 temporary attempts.
- No further attempt when `now` is after `first_attempt_at + 1 hour`.
- Backoff after attempt 1, 2, 3, 4 is 1, 2, 4, 8 minutes.
- Scheduled retry status stays `DEFERRED`. No new status and no new scheduler.
- Configuration error literal: `template unavailable for TEST_SCHEDULED on EMAIL`.
- Lookup error literal: `recipient lookup unavailable`.

A later recipient whose lookup is unavailable no longer blocks an earlier recipient. Each person has their own row, so the earlier send is not repeated on redelivery.

Files:

- `notification-service/.../core/models/NotificationModels.kt` — `attemptCount` on the log entry.
- `notification-service/.../core/repository/NotificationRepositories.kt` — optional attempt fields on `ClaimOutcome`.
- `notification-service/.../application/usecase/NotificationUseCases.kt` — schedule or finish; missing template records a failure.
- `notification-service/.../infrastructure/entities/NotificationLogJpaEntity.kt`, `NotificationMappers.kt`, `PanacheNotificationRepositories.kt` — persist the count and the first-attempt time.
- `notification-service/src/main/resources/db/migration/V9.0.0__Track_delivery_attempts.sql` — `attempt_count INTEGER NOT NULL DEFAULT 0`.
- The three test files named above, plus the in-memory log double inside `NotificationUseCasesTest.kt`.
- `docs/system-design/driving-school-system-design.md` — one deviation paragraph in section 4.7.

`withOwnedClaim` writes `attempt_count` and `first_attempt_at` only when the outcome sets them (`COALESCE`), so quiet-hour deferrals do not reset a retry count.

## Impacted Services

- `notification-service` (use cases, log table, tests).
- System design note for notification-service only.
- No API change, no other service, no new broker queue.

## Architecture Justification

`DEFERRED` plus the existing job already means "send this row later." A second status or a broker-only retry would leave no schedule to read after a restart, which is the ticket's restart criterion. The attempt cap lives next to the send decision so both the first delivery and the deferred job share one rule. PostgreSQL still owns the claim, so concurrency stays in the repository tests that already lock the row.

## Risk Assessment

- Replacing the throw-and-redeliver path means a retryable failure is acked and retried only by the job. A crash after the provider accepts still throws and stays `CLAIMED`, so the dedup key path does not change.
- Quiet-hour deferral must not increment `attempt_count`.
- The native `UPDATE` must not wipe `first_attempt_at` or template values on a later success.
- `V9.0.0` must be the next migration. Do not edit `V7` or `V8`.
- Final `FAILED` text comes from the provider error string already stored today. Do not add the recipient address to any new message.

## Execution Checklist

- [x] Slice 1: missing template is a final visible failure.
- [x] Slice 2: a retryable provider failure schedules the same row for one minute later and a later success sends once with the same key.
- [x] Slice 3: the fifth temporary failure is `FAILED` and is not sent again.
- [x] Slice 4: a temporary failure more than one hour after the first is `FAILED`.
- [x] Slice 5: a due retry whose reminder is stale expires with no send.
- [x] Slice 6: an unavailable lookup schedules a retry and does not block an earlier recipient.
- [x] Slice 7: the second temporary failure waits two minutes.
- [x] Slice 8: PostgreSQL keeps the schedule, refuses a terminal row, and lets only one worker claim a due row.
- [x] Slice 9: the listener returns after a handled delivery and still propagates a crash.
- [x] Update the notification-service deviation paragraph.
- [x] `:notification-service:test` passes.
- [x] Review fixes: elapsed limit before a retry, broker redelivery leaves a scheduled claim alone, fresh clock before send.
- [x] Proof, cross-family review, then the pull request. Residual: a slow claim lock or template load can still start recipient lookup after the deadline. The post-lookup check still stops the send. Left after two Codex fix rounds.

## Task 1: Missing template

**Test:** rewrite `missingTemplateStoresNothing` so a `TEST_SCHEDULED` email with no template row is `FAILED`, error `template unavailable for TEST_SCHEDULED on EMAIL`, `notification.failed` is published, the sender is not called, and a second `execute` does not create another row or call the sender.

**Run:** `.\gradlew.bat :notification-service:test --tests org.rnair.driveplusplus.notificationservice.application.usecase.NotificationUseCasesTest.missingTemplateStoresNothing`

**Implement:** in `ProcessDomainEventUseCase.execute`, claim the recipient and complete `FAILED` with that message instead of returning. Do the same in `ProcessDeferredDeliveriesUseCase` when the template is gone at retry time. No provider call.

## Task 2: Schedule a temporary provider failure

**Test:** replace `temporaryProviderFailureIsRetryableAndReusesTheSameProviderKey`. First `execute` at `2026-06-02T15:00:00Z` leaves one `DEFERRED` row, `nextAttemptAt` `2026-06-02T15:01:00Z`, `attemptCount` 1, the same provider key, no `notification.failed`. `ProcessDeferredDeliveriesUseCase` at `15:00:30Z` does not send. At `15:01:00Z` a success result sends once, status `SENT`, provider id `re_recovered_1`, one `notification.sent`.

**Run:** that test method.

**Implement:** on `SendResult.retryable`, return a deferred outcome (template values, relevance, attempt count, first-attempt time) instead of throwing `ProviderDeliveryUnavailable`. Remove the exception class when nothing references it.

## Task 3: Attempt cap

**Test:** a due deferred row with `attemptCount` 4 and a retryable sender result becomes `FAILED`, `attemptCount` 5, `nextAttemptAt` null, error `provider down`, no `notification.sent`. Another deferred run does not call the sender.

**Implement:** when the next count would be 5 or more, record `FAILED` instead of `DEFERRED`.

## Task 4: Elapsed cap

**Test:** `firstAttemptAt` `2026-06-02T10:00:00Z`, `attemptCount` 1, `now` `2026-06-02T11:01:00Z`, retryable result, status `FAILED`.

**Implement:** if `now` is after `firstAttemptAt + 1 hour`, record `FAILED`.

## Task 5: Stale reminder

**Test:** a due deferred `TEST_REMINDER` with `relevantUntil` `2026-06-02T10:00:00Z` run at `2026-06-02T11:00:00Z` is `EXPIRED`, sender not called. Extend the existing stale test if it already covers this; otherwise add the assertion that `attemptCount` stays unchanged.

## Task 6: Unavailable lookup

**Test:** rewrite `unavailableLookupIsRetryableAndStoresNothing` so one unavailable lookup at `2026-06-02T15:00:00Z` stores `DEFERRED`, `nextAttemptAt` `2026-06-02T15:01:00Z`, error `recipient lookup unavailable`, and does not throw or send. Rewrite `unavailableLookupForALaterRecipientDoesNotSendTheEarlierOne` so the first recipient is `SENT` and the second is `DEFERRED`. Remove `RecipientLookupUnavailable` when nothing throws it.

## Task 7: Second-step backoff

**Test:** a due row with `attemptCount` 1 that fails retryable at `2026-06-02T11:00:00Z` is `DEFERRED` with `nextAttemptAt` `2026-06-02T11:02:00Z` and `attemptCount` 2. Keep the existing one-minute assertion for a row whose count is 0.

## Task 8: PostgreSQL recovery

**Tests in `NotificationDeliveryRecoveryTest`:**

- `withOwnedClaim` that stores `DEFERRED`, `nextAttemptAt` `2026-06-02T15:01:00Z`, and `attemptCount` 2 is visible from a new transaction; a second claim of that row before it is due returns null.
- A `FAILED` row is not returned by `dueDeferred` and `claimDeferred` returns null.
- Two threads calling `claimDeferred` on one due row produce one non-null claim.

**Migration:** `V9.0.0__Track_delivery_attempts.sql`.

**Implement:** entity, mapper, and the `withOwnedClaim` update. `COALESCE` so a null outcome field leaves the stored count and first-attempt time.

## Task 9: Listener

**Tests:** `dispatch` of a mapped event returns when `execute` returns. `dispatch` throws when `execute` throws `IllegalStateException`.

## Task 10: Design note and full test

Update the section 4.7 deviation paragraph with the retry schedule, the 5-attempt and 1-hour bounds, and the missing-template failure. Run `.\gradlew.bat :notification-service:test`.

Proof for step 5 of work-issue: the Gradle report for the new cases, plus the PostgreSQL recovery test output showing the schedule and the refused terminal claim.
