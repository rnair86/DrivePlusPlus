# Plan: DPP-49 Transactional Outbox Reuse Decision

## Brief Description

Complete Jira ticket DPP-49 by making an evidence-based decision on how the remaining producer services (`notification-preference-service`, `payment-service`, `course-service`, `appointment-service`, and `test-service`) will reuse the transactional outbox pattern piloted in `user-service` (DPP-6). Produce a reviewable design decision note under `design/` and update `docs/system-design/driving-school-system-design.md` and `docs/system-design/user-service-outbox-pilot.md` so downstream migration tickets (DPP-9, DPP-17, DPP-19, DPP-22, DPP-24) have a clear, concrete adoption contract. Runtime code changes, dependency changes, and service migrations are out of scope; any required shared implementation will be recorded as separate prerequisite work.

## Implementation Strategy

1. Verify git branch, HEAD commit, and worktree state, and inspect existing files in `design/`, `plans/`, `dpp-commons`, `user-service`, and the five adopting producer services (`notification-preference-service`, `payment-service`, `course-service`, `appointment-service`, `test-service`).
2. Read the `user-service` outbox pilot implementation, Flyway migration, configuration, and tests, along with `dpp-commons` event/messaging abstractions and the current publisher/transaction/test wiring across all five adopting producer services.
3. Start the local PostgreSQL and RabbitMQ infrastructure via `docker compose -f local/docker-compose.infrastructure.yml up -d` and run the verification test suites for all six services (`:user-service:test`, `:notification-preference-service:test`, `:payment-service:test`, `:course-service:test`, `:appointment-service:test`, `:test-service:test`) to gather fresh observed evidence.
4. Evaluate reuse alternatives against the pilot evidence, Clean Architecture boundaries, simplicity principles, and service conventions:
   - Option A: Extract a shared outbox runtime/module (e.g., in `dpp-commons` or a new `dpp-outbox` module) with service-local Flyway table ownership and configuration.
   - Option B: Copy-paste / documented pattern per service with no shared outbox code.
   - Option C: Broker/connector-managed outbox (e.g., SmallRye emitter or Debezium CDC).
5. Document the selected approach, concrete trade-offs, pilot evidence (clearly distinguishing observed behavior from proposed behavior), service-local table ownership, transaction and publisher boundaries, broker confirmation, stable IDs, retry/backoff/cleanup behavior, test strategy, per-service migration mapping, and prerequisite ticket scope in a new design note under `design/`.
6. Update `docs/system-design/driving-school-system-design.md` and `docs/system-design/user-service-outbox-pilot.md` to reference and align with the DPP-49 reuse decision.
7. If the selected decision requires a shared outbox implementation before producer migrations begin, file scoped prerequisite ticket(s) in Jira (or record the exact prerequisite scope if tracker creation is not appropriate) and reference them in the design note.
8. Run `git diff --check`, verify all checklist items, and commit the reviewable documentation changes on the current worktree branch.

## Impacted Services

- `dpp-commons`: Evaluated for shared event/messaging/outbox boundaries (`DomainEventPublisher`, `AbstractRabbitMqEventPublisher`, and module dependency impact); no runtime code edited in DPP-49.
- `user-service`: Pilot reference implementation and tests inspected; pilot doc `docs/system-design/user-service-outbox-pilot.md` updated.
- `notification-preference-service`: Current publisher, transaction boundaries, and tests inspected to map DPP-9 adoption.
- `payment-service`: Current publisher, transaction boundaries, and tests inspected to map DPP-17 adoption.
- `course-service`: Current publisher, transaction boundaries, and tests inspected to map DPP-19 adoption.
- `appointment-service`: Current publisher, transaction boundaries, and tests inspected to map DPP-22 adoption.
- `test-service`: Current publisher, transaction boundaries, and tests inspected to map DPP-24 adoption.
- Documentation only in this ticket: `plans/Plan-DPP-49-Outbox-Reuse.md`, `design/` outbox reuse decision note, `docs/system-design/driving-school-system-design.md`, and `docs/system-design/user-service-outbox-pilot.md`.

## Architecture Justification

An evidence-based decision grounded in the DPP-6 pilot prevents duplicating subtle concurrency, AMQP confirmation, reconnect, and transaction-boundary logic across six services while avoiding premature framework coupling or heavy infrastructure (such as CDC/Debezium) that would violate the platform's low-overhead day-one goal. Keeping this ticket strictly focused on the decision and adoption contract ensures architectural alignment before any shared runtime extraction or service migration code is written.

## Risk Assessment

- **Premature abstraction or wrong module placement**: Putting Quarkus/Hibernate/AMQP outbox runtime code in `dpp-commons` could pull unwanted dependencies or CDI beans into services that do not publish outbox events (e.g., `notification-service`) unless scoped or isolated cleanly.
- **Hidden service-specific differences**: Producer services may differ in transaction boundaries (e.g., scheduled reminder jobs, consumer-triggered writes, or multi-step use cases), schema/search_path conventions, or Quarkus test setup.
- **Conflating observed vs. proposed behavior**: The pilot left open items (per-row backoff, head-of-line blocking, retention/cleanup, in-flight broker restart); the design note must explicitly separate observed pilot evidence from proposed hardening.
- **Environment or test flake**: Running six service test suites against local Docker PostgreSQL and RabbitMQ may surface pre-existing test or schema issues; these must be recorded accurately rather than hidden.

## Execution Checklist

- [x] Fetch DPP-49 from Jira and move it to In Progress
- [x] Create `plans/Plan-DPP-49-Outbox-Reuse.md` before code execution or edits
- [x] Inspect repository layout, git state, `dpp-commons`, `user-service` pilot code/tests, and all five adopting producer services
- [x] Start local infrastructure and run the six-service Gradle test verification suite
- [x] Evaluate reuse options against pilot evidence and document the decision and adoption contract under `design/`
- [x] Update `docs/system-design/driving-school-system-design.md` and `docs/system-design/user-service-outbox-pilot.md`
- [x] File any required prerequisite ticket(s) for shared implementation if selected by the decision (filed [DPP-54](https://rnair86.atlassian.net/browse/DPP-54))
- [x] Run `git diff --check`, verify all acceptance criteria, update plan checklist, and commit changes

- [x] Correct review findings: rollout gates, ordering, transaction wiring, pilot isolation, and deduplication key
- [x] Add and verify DPP-54 blocker links to all five migrations
- [x] Verify review corrections and prepare a PR for the proposed decision

Review corrections: added DPP-14 enrollment replay and DPP-28 preference revision rollout gates and regression checks; verified five DPP-54 Blocks links in Jira. Corrected current Jakarta wiring, proposed adopter atomicity, pilot test isolation, and notification deduplication key. Saved XML reports independently verified: 263 tests across 47 suites, zero failures/errors/skips. Documentation-only corrections checked with `git diff --check`; runtime suites were not repeated. Decision remains proposed for review in PR #12 (now ready for review).

- [x] Consolidate and verify Codex and Grok adversarial findings against source and Jira
- [x] Correct adoption safety, module extraction, SQL, and pilot evidence documentation
- [x] Align DPP-54 requirements and migration ticket rollout instructions
- [x] Verify documentation and prerequisite links, commit, and update PR

Adversarial review corrections: documented owner-supplied stale-reminder checks and suppressed outcomes, concurrent payment scheduler claims, DPP-29 delivery safety, Kotlin all-open/BOM setup, lossless decimal payloads, failure-time backoff, fresh versus upgrade DDL with pending-index replacement, next-unused Flyway versions, explicit deployment relay gates and destination-binding checks. Qualified simulated confirmation, uncommitted locking experiment, same-process recovery and synchronous I/O bounds in both evidence documents. DPP-54 and five migration descriptions updated/read back; existing five Blocks links verified. PostgreSQL executed both documented SQL paths in temporary transactional schemas and rolled back successfully. `git diff --check` passed. No runtime source changes or runtime-suite rerun; the previously verified 263 results remain baseline evidence only. The corrected SHA has not received a further independent model review.
