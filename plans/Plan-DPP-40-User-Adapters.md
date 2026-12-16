# Plan DPP-40: Move user-service framework wiring into adapters

* **Brief Description:** User-service application classes import Jakarta CDI/transaction annotations and the startup observer imports Quarkus runtime/logging, violating the framework-independent core/application rule. Strip framework annotations from every application class so it is plain Kotlin constructible in unit tests, and move CDI wiring plus transaction boundaries into `@ApplicationScoped` adapters under `infrastructure.adapter` that delegate to the plain use cases. Behavior, HTTP contracts, event contracts, transaction atomicity (account write + outbox insert in one transaction), and bootstrap semantics (idempotent, deployment-secret only) stay identical.

* **Implementation Strategy:**

  1. Slice 1 — User use cases: remove `@ApplicationScoped`/`@Transactional` from `UserUseCases.kt` (plain classes, same constructors and `execute` signatures). Final shape after review: `UpdateAccountStatusAdapter` (transactional, implements the `application` port interface of the same name) serves `UserResource`; `AuthenticateUserUseCase` is served by the `@Produces` factory in slice 3. Existing `UserUseCasesTest` constructs the plain classes directly and must stay green untouched.
  2. Slice 2 — Bootstrap (riskiest first within remaining work): make `UserBootstrapService` plain — constructor keeps repo, hasher, and `Optional<String>` credentials (java.util is framework-free); `execute()` returns a `BootstrapOutcome` (`CREATED`, `ALREADY_PROVISIONED`, `MISSING_CREDENTIALS`) instead of observing `StartupEvent` or logging. `UserBootstrapAdapter` holds the `@ConfigProperty` optionals, the `@Transactional @Observes StartupEvent` method, and the log lines (info on created, the existing warn text on missing credentials, silent when provisioned). Update `UserBootstrapServiceTest` to assert outcomes and lock ordering on the plain service, and cover adapter log mapping (including never logging email/password) in an adapter test; update `BootstrapAdminLoginTest` construction.
  3. Slice 3 — Student, instructor, recipient-email use cases: strip annotations from `StudentUseCases.kt`, `InstructorUseCases.kt`, `GetRecipientEmailUseCase.kt`. Final shape after review: transactional operations (`RegisterStudent`, `UpdateStudentProfile`, `RegisterInstructor`) sit behind `application` port interfaces implemented by transactional adapters; non-transactional use cases (gets/search/list/authenticate/update-instructor/recipient) are plain classes served by one `@Produces` factory. Resources inject ports/plain types only — never infrastructure types. Update-instructor stays non-transactional, matching today where the resource transaction covers it. Plain use-case unit tests stay untouched.
  4. Slice 4 — Outbox atomicity rename: rename `OutboxAtomicityTest` to `UserOutboxAtomicityTest` (keeps the proven property in the name; the ticket's requested `UserOutboxIntegrationTest` filename is superseded by this clearer name — same suite, same cases) and switch its injections to the ports. Commit and rollback cases prove the moved transaction boundaries still make account write + outbox insert atomic.
  5. Verify no `jakarta.*` or `io.quarkus.*` imports remain under `core/` or `application/` (grep), run the full `:user-service:test` and spotless after every slice.

* **Impacted Services:** `user-service` only. Application (`UserUseCases.kt`, `StudentUseCases.kt`, `InstructorUseCases.kt`, `GetRecipientEmailUseCase.kt`, `UserBootstrapService.kt`), new `infrastructure/adapter/` package, web resources (`AuthResource`, `UserResource`, `StudentResource`, `InstructorResource`, `RecipientEmailResource`), and tests (bootstrap tests, resource tests, renamed outbox integration test, `OutboxRelayBrokerTest`). No behavior, contract, migration, or dependency changes. Base is `origin/main` at `2f8eb07`.

* **Architecture Justification:** Adapters sit at the framework boundary the clean-architecture rule already names: CDI scope and transaction demarcation are framework wiring, so they belong with the other infrastructure beans, while application logic stays plain and unit-testable without Quarkus (the ticket's acceptance criteria). Transactional boundaries are preserved method-for-method through port adapters; non-transactional use cases need no proxy and are produced directly. Alternatives rejected: keeping `@Transactional` on plain classes (imports remain, criteria fail); moving transactions onto resources (scatters boundaries and changes listener/other callers); a single mega-adapter (couples unrelated constructors). Non-transactional use cases are served by one `@Produces` factory instead of per-class delegating beans (no CDI proxy is needed without a transaction), and transactional use cases sit behind small `application` port interfaces so web depends inward on `application`, never on infrastructure types. Returning a `BootstrapOutcome` instead of logging inside the service keeps the plain layer free of Quarkus `Log` while preserving the exact log lines at the observer.

* **Risk Assessment:**

  * Transaction boundary regressions: a missed or added `@Transactional` changes atomicity (account without outbox, or vice versa). Mitigated by preserving placement per method and by the renamed outbox integration suite (commit + forced rollback per flow).
  * CDI self-invocation pitfalls: adapters must be called through the CDI proxy (resources/tests inject ports, plain delegates are constructed inside adapters and never proxied) — same shape as today.
  * Bootstrap behavior drift: lock-before-count ordering, blank-credential handling, and log text are pinned by updated tests; `BootstrapAdminLoginTest` guards the deployment-secret path end to end.
  * Test churn hiding behavior change: plain-class unit tests stay byte-identical where possible; resource tests mock the same port/plain types they did before, with the same expectations.
  * Rollback: each slice is an independent commit; reverting a slice restores that group's wiring without touching the others.

* **Execution Checklist:**

  - [x] Fetch DPP-40, move it to In Progress, create worktree `refactor/DPP-40-user-adapters` from `origin/main`
  - [x] Slice 1: plain UserUseCases + adapters; run user/auth/status tests; commit
  - [x] Slice 2: plain bootstrap + observer adapter; update bootstrap tests; run them; commit
  - [x] Slice 3: plain Student/Instructor/Recipient use cases + adapters; update resources/tests; run them; commit
  - [x] Slice 4: rename OutboxAtomicityTest to UserOutboxAtomicityTest on ports; run it; commit
  - [x] Full `:user-service:test` (167 tests, 0 failures), spotless, framework-import grep over core/application (zero hits)
  - [x] Collect prove-it-works evidence for every acceptance criterion
  - [ ] Self-review, then external Codex review until clean
  - [ ] Push, open PR against `main`, link DPP-40
