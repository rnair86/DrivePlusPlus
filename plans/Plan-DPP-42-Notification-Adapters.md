# Plan DPP-42: Move notification-service framework wiring into adapters

* **Brief Description:** `notification-service` use cases import Jakarta CDI, `@Inject`, `@ConfigProperty`, and `@Transactional` annotations. Strip them so the use cases are plain Kotlin, and move CDI wiring plus transaction boundaries into `infrastructure.adapter`, following DPP-40 and DPP-41. Delivery claims, retries, quiet-hours deferral, cache updates, and template writes keep the same behavior, transaction placement, and provider key. The ticket's delivery and recovery tests stay green unchanged.

* **Implementation Strategy:**
  1. Use cases (`application/usecase/NotificationUseCases.kt`): remove `@ApplicationScoped`, `@Inject`, `@ConfigProperty`, and `@Transactional`. Constructors and `execute` signatures stay identical so existing tests construct the plain classes unchanged. Add port interfaces for the transactional operations, with default arguments kept on the interface so existing callers compile:
     - `ProcessDomainEvent`: `execute`, `expireDeferredAppointmentReminder`, `expireDeferredTestReminder` (all three were `@Transactional`).
     - `UpdatePreferenceCache`: `execute` (`@Transactional`).
     - `UpdateTemplate`: `execute` (`@Transactional`).
     `ProcessDeferredDeliveriesUseCase`, `GetNotificationHistoryUseCase`, and `ListTemplatesUseCase` are non-transactional and stay plain.
  2. Adapters (`infrastructure/adapter/NotificationUseCaseAdapters.kt`): one `@ApplicationScoped` adapter per port, `@Transactional` on each port method, delegating to a plain use case built inside it. The `dedup-window` config and `ZoneId` are passed in from the adapter constructor.
  3. `infrastructure/adapter/UseCaseProducers.kt`: `@Produces` for the three non-transactional plain use cases, using the same config and zone.
  4. Rewire injection points to ports or producer types: `DomainEventListener`, `PreferenceUpdatedListener`, `TemplateResource`.
  5. Tests: switch mocks in `NotificationListenerTest`, `PreferenceUpdatedEnvelopeJsonTest`, and `NotificationResourceTest` to the ports. Add a reflection guard test to `NotificationUseCasesTest` (like DPP-41). `NotificationDeliveryRecoveryTest.kt` already exists, so it is extended rather than added.
  6. Verify: grep for framework imports under `core/` and `application/`, run `:notification-service:test` with local infrastructure up, run spotless, then Codex review.

* **Impacted Services:** `notification-service` only. Application (`NotificationUseCases.kt`), new `infrastructure/adapter/` package, messaging listeners (`DomainEventListener`, `PreferenceUpdatedListener`), web (`TemplateResource`), and tests. No behavior, HTTP, event, migration, or dependency changes. Base: `origin/main` at `c68799e`.

* **Architecture Justification:** Same as DPP-40 and DPP-41: CDI scope and transaction demarcation are framework wiring and belong in infrastructure. Application logic stays plain and unit-testable. Transactional operations sit behind port interfaces so callers go through the CDI proxy, which is where the transaction is applied. Non-transactional classes use a `@Produces` factory because no proxy is needed. Alternatives rejected: keeping annotations on plain classes (fails the criteria); moving transactions into listeners (scatters boundaries across two listeners and the job); one large adapter (couples unrelated operations).

* **Risk Assessment:**
  * **Transaction placement conflict (decided, see below):** the ticket's step 2 says to keep provider calls outside database transactions. The current code does not do that. `ProcessDomainEventUseCase.execute` is `@Transactional`, and inside it `beginClaim` commits in its own `REQUIRES_NEW` transaction before the send, and `withOwnedClaim` (`REQUIRES_NEW`, pessimistic lock) runs the send and writes the outcome. The provider call therefore runs while that row is locked. Acceptance criterion 3 requires behavior to match before and after. Moving the send out of the lock would change concurrency semantics, so this refactor preserves the current placement and records the conflict for a follow-up decision.
  * Self-invocation and CDI proxy: resources and listeners inject ports only; plain classes are built inside adapters and never proxied.
  * Ambiguous beans: plain classes must not carry `@Inject` (the current `@Inject constructor` form would make them beans). Removed in this change.
  * Recovery and claim ordering: `beginClaim`, `withOwnedClaim`, and `claimDeferred` are infrastructure repository methods and are unchanged. `NotificationDeliveryRecoveryTest` and `NotificationUseCasesTest` pin the ordering.
  * Rollback: one refactor commit per slice; revert in reverse order.

* **Execution Checklist:**
  - [x] Fetch DPP-42, move to In Progress, create worktree `refactor/DPP-42-notification-adapters` from `origin/main`, copy ignored `local/.env`
  - [x] Strip annotations from `NotificationUseCases.kt`; add port interfaces; keep plain classes and their constructors
  - [x] Add `infrastructure/adapter/NotificationUseCaseAdapters.kt` and `UseCaseProducers.kt`
  - [x] Rewire `DomainEventListener`, `PreferenceUpdatedListener`, `TemplateResource` to ports or producer types
  - [x] Update `NotificationListenerTest`, `PreferenceUpdatedEnvelopeJsonTest`, `NotificationResourceTest` mocks to ports
  - [x] Add reflection guard test to `NotificationUseCasesTest`; prove it fails when an annotation is restored (fails on `ListTemplatesUseCase`), then revert
  - [x] `NotificationDeliveryRecoveryTest` (7 tests) already covers claim, recovery, and provider-key behavior; left unchanged
  - [x] Verify no framework imports or annotations under `core/` and `application/` (zero hits)
  - [x] Run `docker compose -f local/docker-compose.infrastructure.yml up -d` and `.\gradlew.bat :notification-service:test` (171 tests, 0 failures, 0 errors, 0 skipped)
  - [x] Run `.\gradlew.bat :notification-service:spotlessCheck` (passes)
  - [x] Update `docs/system-design/driving-school-system-design.md` adapter-layout note to include notification-service
  - [x] Collect evidence for each acceptance criterion (`prove-it-works` table, kept outside the repo)
  - [x] Self-review (single pass, Medium level): no Critical or Required findings
  - [x] Codex external review (`gpt-6.3-astra`, high effort) on `5755d70`: Approve. CX1 (Nit, regression): the guard missed constructor and parameter annotations and the MicroProfile namespace. Fixed and proven by a negative check (`@Inject` on a constructor fails the guard). CX2 (FYI, pre-existing): provider send runs inside the owned-claim `REQUIRES_NEW` lock, kept as-is; recorded in PR Review Notes as a follow-up
  - [ ] Push, open PR against `main`, link DPP-42
