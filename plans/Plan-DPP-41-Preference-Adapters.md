# Plan DPP-41: Move preference-service framework wiring into adapters

* **Brief Description:** `notification-preference-service` use cases (`UpsertPreferencesUseCase`, `TogglePreferenceUseCase`, `PublishPreferenceSnapshotUseCase`, `SeedDefaultPreferencesUseCase`, `GetPreferenceMatrixUseCase`) import Jakarta CDI and transaction annotations, violating the framework-independent core/application rule. Strip those annotations so the use cases are plain Kotlin, and move CDI wiring plus transaction boundaries into `infrastructure.adapter`, following the DPP-40 user-service pattern. REST paths, owner-only checks, insert-only seeding, event contracts, and the outbox atomicity (preference rows + outbox rows in one transaction) stay identical.

* **Implementation Strategy:**
  1. Use cases: remove `@ApplicationScoped` and `@Transactional` from `PreferenceUseCases.kt`. Each transactional use case gets a small `application.usecase` port interface with the same name without `UseCase` (`UpsertPreferences`, `TogglePreference`, `PublishPreferenceSnapshot`, `SeedDefaultPreferences`). The plain classes implement these interfaces. `GetPreferenceMatrixUseCase` stays non-transactional.
  2. Adapters (`infrastructure/adapter/PreferenceUseCaseAdapters.kt`): one `@ApplicationScoped` adapter per port, annotated `@Transactional` on `execute`, delegating to a plain use case constructed inside it. One transaction per call, as before.
  3. `infrastructure/adapter/UseCaseProducers.kt`: `@Produces` factory for `GetPreferenceMatrixUseCase`.
  4. Rewire injection points to ports or plain types: `PreferenceResource` (ports + producer type), `PreferenceSnapshotResource` (port), `UserRegisteredListener` (port).
  5. Update tests to inject or mock the ports: `PreferenceOutboxIntegrationTest` (already exists, so it is extended rather than added), `PreferenceRelayStartupTest`, `PreferenceResourceTest`, `UserRegisteredListenerTest`. Plain `PreferenceUseCasesTest` stays unchanged.
  6. Verify: grep for `jakarta.`/`io.quarkus.` imports under `core/` and `application/` (expect zero), run `:notification-preference-service:test` with local infrastructure up, run spotless, then build and recreate the service image if verification needs it.

* **Impacted Services:** `notification-preference-service` only. Application (`PreferenceUseCases.kt`), new `infrastructure/adapter/` package, web resources (`PreferenceResource`, `PreferenceSnapshotResource`), messaging listener (`UserRegisteredListener`), and tests listed above. No behavior, HTTP, event, migration, or dependency changes. Base: `origin/main` at `950f090`. Depends on DPP-9 (Done).

* **Architecture Justification:** CDI scope and transaction demarcation are framework wiring, so they belong with other infrastructure beans. Application logic stays plain and unit-testable without Quarkus, which is the ticket's acceptance criterion. Transaction boundaries are kept per method through port adapters, so resources call through the CDI proxy and the transaction is never lost. Alternatives rejected: keeping `@Transactional` on plain classes (imports remain, criteria fail); moving transactions to resources or the listener (scatters boundaries, duplicates logic across callers); one mega-adapter (couples unrelated operations). Non-transactional reads use a `@Produces` factory, not a delegating bean, because no proxy is needed. This is the same shape as DPP-40 and the system design's adapter section.

* **Risk Assessment:**
  * Transaction regression: a missing `@Transactional` on an adapter breaks atomicity (rows without outbox, or outbox without rows). Mitigated by the existing `PreferenceOutboxIntegrationTest` cases (commit, rollback on second item, commit-time failure, rolled-back toggle) which now run through the ports.
  * Self-invocation: calls must go through the adapter bean, never a plain delegate. Resources and listener inject only ports or the producer type.
  * Ambiguous CDI beans: the plain classes must not become beans that compete with adapters for the same port type. They implement the port interface, but no bean-defining annotation is on them. Verify with the Quarkus startup in the integration tests.
  * Overlapping bulk-edit lock ordering (`byPreferenceLock`) must stay in the plain use case, unchanged. `RowLockPreferenceRepository` tests cover it.
  * Rollback: the change is one commit; revert restores annotations and injection types together.

* **Execution Checklist:**
  - [x] Fetch DPP-41, move to In Progress, create worktree `refactor/DPP-41-preference-adapters` from `origin/main`
  - [x] Strip annotations from `PreferenceUseCases.kt`; add port interfaces; keep plain classes
  - [x] Add `infrastructure/adapter/PreferenceUseCaseAdapters.kt` and `UseCaseProducers.kt`
  - [x] Rewire `PreferenceResource`, `PreferenceSnapshotResource`, `UserRegisteredListener` to ports or producer types
  - [x] Update `PreferenceOutboxIntegrationTest`, `PreferenceRelayStartupTest`, `PreferenceResourceTest`, `UserRegisteredListenerTest` to ports
  - [x] Verify no `jakarta.`/`io.quarkus.` imports under `core/` and `application/` (PreferenceUseCases.kt and core/ have zero hits)
  - [x] Run `docker compose -f local/docker-compose.infrastructure.yml up -d` and `.\gradlew.bat :notification-preference-service:test` (51 tests, 0 failures, 0 errors, 0 skipped)
  - [x] Run `.\gradlew.bat :notification-preference-service:spotlessCheck` (passes)
  - [x] Add a reflection guard test (`useCasesCarryNoFrameworkAnnotations`) to `PreferenceUseCasesTest`; prove it fails when an annotation is restored, then revert
  - [x] Update `docs/system-design/driving-school-system-design.md` adapter-layout note to include notification-preference-service
  - [x] Collect evidence for each acceptance criterion (`prove-it-works` table, kept outside the repo)
  - [x] Self-review (single pass, Medium level): no Critical or Required findings
  - [x] External review with Codex (`gpt-6.3-astra`, high effort) on `4aacdb7`: Approve, one Optional finding (CX1: package-wide import scan). Not fixed; recorded in PR Review Notes as a follow-up
  - [x] Re-run full `:notification-preference-service:test` on final code: 52 tests, 0 failures
  - [ ] Publish sanitized evidence to `proof/DPP-41`, push branch, open PR against `main`, link DPP-41
