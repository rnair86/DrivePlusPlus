# Plan DPP-13 Restrict Invoice Access

## Brief Description

Restrict the payment-service invoice API so students can read only their own invoices, administrators can read any student's invoices and perform billing changes, and instructors cannot read or change invoices. Enrollment events keep creating invoices through the messaging consumer.

## Implementation Strategy

Keep authorization in the REST adapter, matching notification and user-service resources. `InvoiceResource` takes the caller's `SecurityIdentity`. Create, cancel, and record-payment require the `ADMIN` role before the use case runs, and the same methods are annotated `@RolesAllowed("ADMIN")`. Listing invoices allows `ADMIN` for any student id. A `STUDENT` may list only when the JWT subject is the canonical form of the requested student id (`UUID.toString()`). Instructors, missing roles, a non-JWT principal, and a non-canonical subject are rejected with `ForbiddenException` before any use case. The enrollment listener is unchanged because it has no caller.

Prove the bug first with unit tests that expect rejection and zero use-case calls. Those tests fail while the resource ignores the caller. Then add the checks and re-run `.\gradlew.bat :payment-service:test` with the local PostgreSQL and RabbitMQ stack.

## Impacted Services

- `payment-service` invoice REST API: `InvoiceResource` and `InvoiceResourceTest`
- Enrollment consumer stays as it is. `EnrollmentCreatedListenerTest` already shows invoice generation without a caller.

No database, Flyway, or other service changes.

## Architecture Justification

Role and ownership checks belong at the web adapter. Core and application use cases stay free of security types, and the enrollment consumer can keep calling `GenerateInvoiceOnEnrollmentUseCase` directly. An explicit check inside each method is what the unit tests can execute. `@RolesAllowed` repeats that rule at the JAX-RS boundary, which is the same pattern as `TemplateResource`.

## Risk Assessment

- A student whose subject is uppercase or uses a short UUID group must be rejected, because `UUID.fromString` would otherwise accept it.
- An instructor token must not pass just because its subject equals the student id.
- Rejected calls must not create, cancel, list, or record a payment.
- Defaulting existing resource tests to an administrator identity keeps the current success paths covered.
- `InvoiceResourceHttpTest` runs the four invoice routes against PostgreSQL. Missing, malformed, tampered, and subjectless tokens return 401. Students and instructors receive 403 on the routes they must not use. Administrators receive 200, 201, or 204. Rejected calls leave the invoice row and its payments unchanged.

## Execution Checklist

- [x] Write failing `InvoiceResourceTest` cases for student, administrator, instructor, and non-canonical callers.
- [x] Confirm the failure is missing authorization, not a broken fixture.
- [x] Enforce admin mutations and student-or-admin reads in `InvoiceResource`.
- [x] Confirm `EnrollmentCreatedListenerTest` still covers invoice generation without a caller.
- [x] Run `:payment-service:test` and record the result.
- [x] Compare the JWT subject directly with `studentId.toString()`.
- [x] Add HTTP coverage for 401, 403, and unchanged invoices and payments.
