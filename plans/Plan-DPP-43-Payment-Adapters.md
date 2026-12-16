# Plan DPP-43: Move payment-service framework wiring into adapters

* **Brief Description:** `payment-service` invoice use cases import `jakarta.enterprise.context.ApplicationScoped` and `jakarta.transaction.Transactional`. Strip them so the use cases are plain Kotlin, and move CDI wiring and transaction boundaries into `infrastructure.adapter`, following DPP-40, DPP-41, and DPP-42. Invoice creation, enrollment-driven invoice generation, payment recording, cancellation, reminder claims, and overdue claims keep the same transaction placement, the same outbox writes, and the same cancellation/payment lock. Prerequisite DPP-17 (payment outbox) is Done, PR #29 merged.

* **Implementation Strategy:**
  1. `application/usecase/InvoiceUseCases.kt`: remove `@ApplicationScoped` and `@Transactional` from the six transactional use cases. Keep constructors and `execute` signatures identical so `InvoiceUseCasesTest` constructs the plain classes unchanged. Add port interfaces in the same file:
     - `CreateInvoice`: `execute(studentId, enrollmentId, amount, dueDate): Invoice`
     - `GenerateInvoiceOnEnrollment`: `execute(payload: EnrollmentCreatedPayload)`
     - `RecordPayment`: `execute(invoiceId, amount, method): Payment`
     - `CancelInvoice`: `execute(id: InvoiceId)`
     - `FindDueReminderInvoices`: `execute()`
     - `MarkOverdueInvoices`: `execute()`
     `ListInvoicesForStudentUseCase` is non-transactional and stays plain.
  2. `infrastructure/adapter/InvoiceUseCaseAdapters.kt`: one `@ApplicationScoped` adapter per port. Each constructor takes the repositories and `DomainEventPublisher`, builds the plain use case as a private `delegate`, and overrides the port method with `@Transactional`.
  3. `infrastructure/adapter/UseCaseProducers.kt`: `@Produces` for `ListInvoicesForStudentUseCase`.
  4. Rewire injection points to ports: `EnrollmentCreatedListener`, `PaymentReminderJob`, `InvoiceResource`.
  5. Tests: switch `@Inject` fields and mock types to the ports in `InvoiceResourceTest`, `EnrollmentCreatedListenerTest`, `EnrollmentInvoiceBrokerTest`, `EnrollmentInvoiceUniquenessTest`, `PanachePaymentRepositoriesTest`, and `PaymentOutboxIntegrationTest`. Add a reflection guard test to `InvoiceUseCasesTest` that checks class, constructor, parameter, and method annotations for `jakarta.*`, `io.quarkus.*`, and `org.eclipse.microprofile.*`.
  6. Verify: grep `core/` and `application/` for framework imports, run `:payment-service:test` with the local infrastructure stack up, run `spotlessCheck`, then Codex review.

* **Impacted Services:** `payment-service` only. Application (`InvoiceUseCases.kt`), new `infrastructure/adapter/` package, messaging listener (`EnrollmentCreatedListener`), scheduling (`PaymentReminderJob`), web (`InvoiceResource`), and tests. No behavior, HTTP, event, migration, or dependency changes. Base: `origin/main` at `5bee84a`.

* **Architecture Justification:** Same as DPP-40, DPP-41, DPP-42. CDI scope and transaction demarcation are framework wiring and belong in infrastructure. Transactional operations sit behind port interfaces so callers go through the CDI proxy, which applies the transaction. Non-transactional classes use a `@Produces` factory. Alternatives rejected: keep annotations on plain classes (fails acceptance criteria); move transactions into listeners and the job (scatters boundaries and duplicates logic across callers); one large adapter (couples unrelated operations).

* **Risk Assessment:**
  * Transaction placement: `RecordPayment` and `CancelInvoice` must keep `findByIdForUpdate` inside the same transaction. The adapter wraps the whole delegate call, so the lock scope is unchanged.
  * Reminder/overdue claims: `FindDueReminderInvoices` and `MarkOverdueInvoices` run as separate transactions from `PaymentReminderJob.run()`, as before. Ordering (reminders first) is unchanged.
  * Enrollment replay: `GenerateInvoiceOnEnrollment` keeps `insertIfAbsent` inside its transaction so a replayed delivery does not create a second invoice or a second outbox row (DPP-14 behavior).
  * Ambiguous beans: plain classes must not carry `@Inject` or scope annotations. Only adapters and the producer class are beans.
  * Test injection: integration tests that `@Inject` concrete classes must switch to ports, or CDI resolves nothing after the concrete classes stop being beans.
  * Rollback: one refactor commit; revert restores annotations.

* **Execution Checklist:**
  - [x] Move Jira DPP-43 to In Progress
  - [x] Create worktree `.worktrees/refactor-DPP-43-payment-adapters` on `refactor/DPP-43-payment-adapters` from `origin/main`
  - [x] Write this plan
  - [x] Strip framework annotations from `InvoiceUseCases.kt` and add six ports
  - [x] Add `InvoiceUseCaseAdapters.kt` and `UseCaseProducers.kt`
  - [x] Rewire `EnrollmentCreatedListener`, `PaymentReminderJob`, `InvoiceResource`
  - [x] Update tests to ports and add the reflection guard test
  - [x] Grep `core/` and `application/` for framework imports (none)
  - [x] Run `.\gradlew.bat :payment-service:test` with `docker compose -f local/docker-compose.infrastructure.yml up -d` (9 classes, 0 failures)
  - [x] Run `.\gradlew.bat :payment-service:spotlessCheck` (passed)
  - [x] Update `docs/system-design/driving-school-system-design.md` adapter-layout note
  - [x] Commit (`7fbb0d2`, `33a27e3`, `f7f9286`)
  - [x] review-diff Stage 1 self-review at High (SP, CR, SE, ST subagents) on `7fbb0d2`: no Critical or Required after rejecting SE3 with evidence (see PR Review Notes)
  - [x] review-diff Stage 2 cross-family review (Codex, gpt-6.2-astra, high, instructed to follow review-diff): round 1 `7fbb0d2` Approve (CR1, ST1 fixed); round 2 `33a27e3` Request changes (CR2 Required, CR3 Nit fixed); round 3 `f7f9286` Approve
  - [x] Open PR against `origin/main`: https://github.com/rnair86/DrivePlusPlus/pull/60
  - [ ] Merge (user), then post-merge closeout: Jira Done, retrospective comment, remove worktree only with approval
