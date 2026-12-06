# Plan: Local Deployment Rehearsal (post DPP-28 merge)

## Brief Description

Deploy the merged `main` (PR 14, `f12401f`) locally: all seven services, Traefik, PostgreSQL and RabbitMQ. Exercise real HTTP, authentication, registration, preference updates, the snapshot/cache comparison and notification processing with the built-in stub senders. Rehearse the DPP-28 old-to-new maintenance cutover, coordinated rollback and roll-forward. Report concrete blockers. This is deployment verification, not a code review.

## Implementation Strategy

1. Inventory first, read-only: containers, images, volumes, networks, ports, database schema versions, queue state, key files. Report blockers.
2. Existing stack and data are preserved. Non-destructive work (normal Flyway migration by starting the merged services) may use it; no volume or row is deleted. Service starts and restarts are recorded.
3. The destructive rehearsal (old versions, seeded opt-outs, cutover, rollback, roll-forward) runs on disposable volumes via a local overlay, keeping container names and ports so the merged helpers work unchanged. The existing volumes are detached and never written by it.
4. Old images are built from the pre-DPP-28 merge base (`15f53d3`) in a temporary git worktree outside the primary checkout; new images from this worktree. Image IDs are recorded at each step.
5. Evidence is written to `docs/deployment-rehearsal/` with secrets (passwords, tokens, keys) scrubbed.

## Impacted Services

- All seven services (built and run, not modified), Traefik, PostgreSQL, RabbitMQ.
- New files: this plan, `local/rehearsal/`, `local/docker-compose.rollback.yml`, `docs/deployment-rehearsal/` report.
- Changed local operations files, for defects the rehearsal proved: `local/preference-revision-helpers.ps1`, `local/preference-revision-rollout.md`.
- No source, migration or runtime change. A runtime defect is reported with evidence before any change.

## Architecture Justification

- An isolated disposable stack is the only way to rehearse rollback and revision bumps without risking existing local data.
- Using the merged runbook and helper functions as they are written tests the documents themselves; deviations needed to run on the isolated stack are listed in the report.
- Building old artifacts from the pre-merge commit gives a real old-to-new transition instead of simulating it.
- No new dependency: Docker Compose, PowerShell and the existing Gradle build.

## Risk Assessment

- The runbook helpers hardcode `dpp_postgres`, `dpp_rabbitmq`, port 8085 and the compose project `dpp_local_services`; the isolated stack must not silently operate on the existing containers.
- Host port collisions between the existing infrastructure and the disposable stack.
- JWT signing needs a private key that is not in the repository; a throwaway rehearsal key pair must never be committed.
- Applying newer Flyway migrations to the existing databases is forward-only.
- Memory: fourteen JVMs at once would be heavy; only one stack of services runs at a time.
- Secrets could leak into logs or evidence; scrub before saving.
- Stop after two failed attempts on one blocker.

## Execution Checklist

- [x] Read current AGENTS, system design section and merged runbook
- [x] Inventory: containers, images, volumes, networks, ports
- [x] Inventory: schema versions per database, queue depths, existing data counts
- [x] Inventory: JWT keys, admin bootstrap, test-provider confirmation
- [x] Report concrete blockers
- [x] Build all seven service artifacts and images from merged main
- [x] Deploy seven services plus gateway on the existing stack; Flyway migrates normally (identity `suppressed_at`)
- [x] Verify seven-service readiness and migration versions
- [ ] Gateway: admin login, student and instructor registration, preference update and toggle, authorization negatives (partial: re-enable and cross-user negatives not run)
- [ ] Queue outcomes, notification log, source/cache comparison, snapshot (run; processing fails, blocker 1)
- [x] Build old (pre-DPP-28) images; bring up isolated disposable stack with old versions
- [x] Seed opt-outs and record image IDs (seeded on both releases; old-release seeding of defaults impossible, blocker 1)
- [ ] Rehearse cutover per runbook; verify digests, retained opt-outs, replayed legacy event (steps 1-9 run; digest fails, replay not run)
- [ ] Rehearse coordinated rollback with preserved images; verify image IDs and state (images and source state verified; cache state not)
- [ ] Rehearse roll-forward with revision bump; verify (images, revisions and source state verified; cache state not)
- [x] Write scrubbed evidence report; list remaining running stack and URLs
- [x] Commit (no push, no PR)
