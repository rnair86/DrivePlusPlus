# Plan: Local Deployment Rehearsal (post DPP-28 merge)

## Brief Description

Deploy the merged `main` (PR 14, `f12401f`) locally: all seven services, Traefik, PostgreSQL and RabbitMQ. Exercise real HTTP, authentication, registration, preference updates, the snapshot/cache comparison and notification processing with the built-in stub senders. Rehearse the DPP-28 old-to-new maintenance cutover, coordinated rollback and roll-forward. Report concrete blockers. This is deployment verification, not a code review.

Follow-up (authorized after `b53e59f`): fix the blocker the rehearsal found, so that all eight `@Incoming` methods in the preference, notification and payment services can decode real broker messages, then repeat the full-stack scenario.

## Implementation Strategy

1. Inventory first, read-only: containers, images, volumes, networks, ports, database schema versions, queue state, key files. Report blockers.
2. Existing stack and data are preserved. Non-destructive work (normal Flyway migration by starting the merged services) may use it; no volume or row is deleted. Service starts and restarts are recorded.
3. The destructive rehearsal (old versions, seeded opt-outs, cutover, rollback, roll-forward) runs on disposable volumes via a local overlay, keeping container names and ports so the merged helpers work unchanged. The existing volumes are detached and never written by it.
4. Old images are built from the pre-DPP-28 merge base (`15f53d3`) in a temporary git worktree outside the primary checkout; new images from this worktree. Image IDs are recorded at each step.
5. Evidence is written to `docs/deployment-rehearsal/` with secrets (passwords, tokens, keys) scrubbed.

Follow-up:

6. Reproduce through the real SmallRye connector first: a Quarkus test publishes with the service's own `DomainEventPublisher` to a disposable exchange, and the listener consumes a disposable queue. It must fail with the current signatures.
7. Choose the decoding from what the broker test observes (content type, payload type), preferring the connector's documented one. Envelope fields, the legacy `revision` default and listener behavior stay as they are.
8. Cover every affected method with a broker test that asserts the stored effect, for both producer paths (emitter and the outbox's raw client).
9. Tests run against the disposable volumes with application services stopped, never against the original data.

## Impacted Services

- All seven services (built and run, not modified), Traefik, PostgreSQL, RabbitMQ.
- New files: this plan, `local/rehearsal/`, `local/docker-compose.rollback.yml`, `docs/deployment-rehearsal/` report.
- Changed local operations files, for defects the rehearsal proved: `local/preference-revision-helpers.ps1`, `local/preference-revision-rollout.md`.
- No source, migration or runtime change. A runtime defect is reported with evidence before any change.

Follow-up scope: the listener classes of `notification-preference-service`, `notification-service`, `payment-service`, their tests, and the existing rehearsal scripts and docs. No dead-letter queue, new dependency, topology or producer change.

## Architecture Justification

- An isolated disposable stack is the only way to rehearse rollback and revision bumps without risking existing local data.
- Using the merged runbook and helper functions as they are written tests the documents themselves; deviations needed to run on the isolated stack are listed in the report.
- Building old artifacts from the pre-merge commit gives a real old-to-new transition instead of simulating it.
- No new dependency: Docker Compose, PowerShell and the existing Gradle build.

Follow-up:

- Decoding at the listener keeps the typed envelopes and use cases unchanged, and keeps framework types out of `core` and `application`.
- A broker test is needed because direct method calls are what hid the defect.

## Risk Assessment

- The runbook helpers hardcode `dpp_postgres`, `dpp_rabbitmq`, port 8085 and the compose project `dpp_local_services`; the isolated stack must not silently operate on the existing containers.
- Host port collisions between the existing infrastructure and the disposable stack.
- JWT signing needs a private key that is not in the repository; a throwaway rehearsal key pair must never be committed.
- Applying newer Flyway migrations to the existing databases is forward-only.
- Memory: fourteen JVMs at once would be heavy; only one stack of services runs at a time.
- Secrets could leak into logs or evidence; scrub before saving.
- Stop after two failed attempts on one blocker.

Follow-up:

- A decoder that differs from the application `ObjectMapper` (Kotlin defaults, `Instant`) could drop the legacy `revision` default.
- Disposable test queues need broker admin credentials, as the existing `DisposableExchangeResource` does.
- Messages rejected before the fix are gone; the fix does not recover them.

## Execution Checklist

- [x] Read current AGENTS, system design section and merged runbook
- [x] Inventory: containers, images, volumes, networks, ports
- [x] Inventory: schema versions per database, queue depths, existing data counts
- [x] Inventory: JWT keys, admin bootstrap, test-provider confirmation
- [x] Report concrete blockers
- [x] Build all seven service artifacts and images from merged main
- [x] Deploy seven services plus gateway on the existing stack; Flyway migrates normally (identity `suppressed_at`)
- [x] Verify seven-service readiness and migration versions
- [x] Gateway: admin login, student and instructor registration, preference update and toggle, authorization negatives (completed in the repeat run)
- [x] Queue outcomes, notification log, source/cache comparison, snapshot (completed in the repeat run)
- [x] Build old (pre-DPP-28) images; bring up isolated disposable stack with old versions
- [x] Seed opt-outs and record image IDs (seeded on both releases; old-release seeding of defaults impossible, blocker 1)
- [x] Rehearse cutover per runbook; verify digests, retained opt-outs, replayed legacy event (repeat run, patched baseline)
- [x] Rehearse coordinated rollback with preserved images; verify image IDs and state (repeat run, patched baseline)
- [x] Rehearse roll-forward with revision bump; verify (repeat run)
- [x] Write scrubbed evidence report; list remaining running stack and URLs
- [x] Commit (no push, no PR)

Follow-up: consumer deserialization

- [x] Update this plan before edits
- [x] Reproduce through the real connector with failing broker tests on disposable volumes
- [x] Record observed content type and payload type; choose the decoding
- [x] Fix the eight listener methods
- [x] Broker tests green for every method; existing listener tests adjusted only where signatures changed
- [x] Affected suites, formatting check and build
- [x] Repeat the disposable full-stack scenario: cache, notifications, enrollment invoice, cutover, rollback, roll-forward
- [x] Verify the Flyway rollback overlay, readiness helper and tag guard in that run
- [x] Restore the normal stack; confirm original data unchanged
- [x] Update the report and runbook status; commit (no push, no PR)

Follow-up: review findings at `05d1b39` (Antigravity)

Approach: each broker test resource creates a disposable PostgreSQL schema and disposable broker objects, records an undo step per object, and runs them all on `stop()` or on a failed `start()`. The schema is selected with `currentSchema`, so Flyway and the application never see `public`. The helper and rehearsal scripts require PowerShell 7. Runtime code does not change; the double-based decimal decoding stays, limited to `NUMERIC(10,2)`.

Risk: a wrong override would write test rows into local data, so isolation is proven on disposable volumes that hold rows, not on the original data.

- [x] Update this plan before fixes
- [x] Schema and broker isolation for the three broker tests; unused helper removed; class-events test observes the ack
- [x] Prove: two uncached runs leave data unchanged; failing assertion, failed start and failed stop leave nothing behind
- [x] `#requires -Version 7.0` and runbook `pwsh` instructions; prove 5.1 fails at once and 7 readiness works
- [x] Runbook roll-forward: loopback with rollback overlay, fresh token first
- [x] System design: listener signatures and rehearsal status
- [x] Affected suites uncached, formatting, build, fingerprints; commit (no push, no PR)

Follow-up: stable RabbitMQ node identity

- Description: the local broker names its data directory after the container ID, so recreating the container hides every queued message.
- Strategy: `hostname: ${RABBITMQ_HOSTNAME:-dpp-rabbitmq}` in the infrastructure compose file. The variable lets an existing volume keep its old identity. Prove on a separate project, container, port and volumes, publishing with confirms through the project's own AMQP client jar.
- Impacted: `local/docker-compose.infrastructure.yml`, a migration note with an operational gate, proof script, report. `.gitignore` for the per-machine `local/.env`. No service or dependency change.
- Justification: a fixed hostname is what RabbitMQ documents for retaining data; the override is the only way to adopt an existing node without moving files.
- Risk: the first `up` after this change recreates an existing broker under a new node name. The live broker and its volume are not touched in this task.

- [x] Extend this plan before edits
- [x] Compose change and standard config render
- [x] Prove on disposable broker: defect, fix, keeping an old identity, and that the fixed name alone recovers nothing
- [x] Migration note and gate, report; confirm the live broker is unchanged; commit (no push, no PR)
