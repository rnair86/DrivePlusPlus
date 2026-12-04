# Plan Review Findings Task List

## Brief Description

Turn the seven service reviews into a `docs/tasks/DPP-2-Tasks.md` that can be used to create GitHub issues. Discuss the fix for each finding with the user in sequence.

## Implementation Strategy

Inventory review findings and start with the highest priority. For each finding, explain the cause and relevant trade-offs, agree on a fix, then record an issue title, scope, implementation steps, acceptance criteria, and source links. Cross-reference shared fixes so each review finding has clear coverage.

## Impacted Services

- appointment-service
- course-service
- notification-preference-service
- notification-service
- payment-service
- test-service
- user-service

Shared event publishing and local configuration may appear in the planned issues. The deliverables for this task are documentation.

## Architecture Justification

Service-specific issues give each fix an owner. Shared changes are linked where service work depends on them, so the backlog reflects actual sequencing.

## Risk Assessment

Avoid treating static findings as runtime verification. Preserve each finding’s source and capture deployment or migration decisions before an issue is ready.

## Execution Checklist

- [x] Inventory and prioritize all service review findings.
- [x] Discuss and record the agreed fix for each finding, one at a time.
  - [x] DPP-001 user-service administrator bootstrap.
  - [x] DPP-002 user-service API role and ownership checks.
  - [x] DPP-003 user-service account status during authentication.
  - [x] DPP-004 user-service guardian contact validation.
  - [x] DPP-005 user-service outbound event durability.
  - [x] DPP-006 user-service framework independence.
  - [x] DPP-007 notification-preference-service registration replay.
  - [x] DPP-008 notification-preference-service API role and ownership checks.
  - [x] DPP-009 notification-preference-service outbound event durability.
  - [x] DPP-010 notification-preference-service quiet hours.
  - [x] DPP-011 notification-preference-service concurrent preference writes.
  - [x] DPP-012 notification-preference-service framework independence.
  - [x] DPP-013 notification-service API role and ownership checks.
  - [x] DPP-014 notification-service real email delivery.
  - [x] DPP-015 notification-service class-event recipients.
  - [x] DPP-016 notification-service preference update ordering.
  - [x] DPP-017 notification-service delivery deduplication.
  - [x] DPP-018 notification-service missing templates and delivery failures.
  - [x] DPP-019 notification-service framework independence.
  - [x] DPP-020 payment-service API role and ownership checks.
  - [x] DPP-021 payment-service duplicate invoice generation.
  - [x] DPP-022 payment-service monetary validation.
  - [x] DPP-023 payment-service cancellation and payment concurrency.
  - [x] DPP-024 payment-service outbound event durability.
  - [x] DPP-025 payment-service framework independence.
  - [x] DPP-026 course-service API role and ownership checks.
  - [x] DPP-027 course-service outbound event durability.
  - [x] DPP-028 course-service enrollment eligibility.
  - [x] DPP-029 course-service parent batch checks for session mutations.
  - [x] DPP-030 course-service session date, interval, and status validation.
  - [x] DPP-031 course-service framework independence.
  - [x] DPP-032 appointment-service API role and ownership checks.
  - [x] DPP-033 appointment-service concurrent instructor double-booking.
  - [x] DPP-034 appointment-service availability and time ranges.
  - [x] DPP-035 appointment-service rescheduled reminders.
  - [x] DPP-036 appointment-service status transitions.
  - [x] DPP-037 appointment-service outbound event durability.
  - [x] DPP-038 appointment-service framework independence.
  - [x] DPP-039 test-service API role and ownership checks.
  - [x] DPP-040 test-service rescheduled reminders.
  - [x] DPP-041 test-service concurrent state transitions.
  - [x] DPP-042 test-service pending results.
  - [x] DPP-043 test-service outbound event durability.
  - [x] DPP-044 test-service framework independence.
- [x] Verify that each finding is covered in `docs/tasks/DPP-2-Tasks.md` and the entries are ready to convert to GitHub issues.
