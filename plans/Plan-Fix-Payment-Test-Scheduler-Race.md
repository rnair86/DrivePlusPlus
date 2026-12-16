# Plan: Fix payment test scheduler race

## Brief Description
CI run 49906627148 failed on `PaymentOutboxIntegrationTest.aLockedInvoiceIsRemindedBeforeItCanBecomeOverdue`. Make the test deterministic.

## Implementation Strategy
Root cause: `PaymentReminderJob` (`@Scheduled(every = "1h")`) also fires at application start, including in tests. While its reminder claim is uncommitted, the test's reminder pass skips the invoice (`SKIP LOCKED`) and the overdue pass ignores it, so it stays `PENDING`. Set `%test.quarkus.scheduler.enabled=false` in payment-service.

## Impacted Services
payment-service test profile only.

## Architecture Justification
Tests drive the use cases directly, so the scheduler only adds interference. test-service already disables it in its broker tests. A profile property covers every payment test, not only one test resource.

## Risk Assessment
No payment test relies on the scheduler. The production behaviour is unchanged: a skipped invoice is picked up by the next hourly run. appointment-service and notification-service tests also leave their schedulers on; they are not changed here.

## Execution Checklist
- [x] Confirm the job runs at test startup
- [x] Reproduce the CI assertion failure by holding the reminder claim
- [x] Disable the scheduler in the test profile
- [x] Confirm the job no longer runs, and payment tests and Spotless pass
