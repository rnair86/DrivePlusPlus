# Plan: DPP-60 nightly end-to-end workflow

## Brief Description

Add a GitHub Actions workflow that builds this commit, boots a fresh local stack, and runs `:e2e-tests:e2eTest` on pushes to `main`, nightly, and manual dispatch.

## Implementation Strategy

1. Add `.github/workflows/e2e.yml` with the same checkout, Java 25, and Gradle action versions as `ci.yml`.
2. Generate a throwaway RSA key pair in the runner workspace before `quarkusBuild`, so every image signs and verifies with the matching pair. Do not commit the keys.
3. Start infrastructure with `--wait`, then the five services with `COURSE_OUTBOX_RELAY_ENABLED=true` and a fixed bootstrap admin. The account table is empty on a fresh runner, so that admin is created.
4. Poll `/q/health/ready` on ports 8080, 8081, 8084, 8085, and 8086 for up to 5 minutes. Name any service that never becomes ready.
5. Run `e2eTest` with that admin. On failure, upload compose logs and the e2e report.
6. Check the workflow with actionlint. A full clean-runner rehearsal uses the same container and volume names as the live local stack, so it is not run here.

## Impacted Services

- `.github/workflows/e2e.yml` only. No service or compose changes.

## Architecture Justification

The suite is too slow for every pull request. Running it after merge and nightly catches cross-service wiring breaks without lengthening pull-request CI. A fresh runner has no signing key and no admin, so the workflow creates both and throws them away.

## Risk Assessment

- `workflow_dispatch` works only after this file is on the default branch.
- The bootstrap password is a fixed test value because the stack is disposable. It must not be printed beyond the Gradle command.
- Compose `--wait` only waits for a healthcheck when one exists. The following readiness poll is what fails the job with a service name.
- Reusing the live local container names for a rehearsal would replace the developer's stack. That rehearsal stays on the first GitHub run.

## Execution Checklist

- [x] Add `e2e.yml`
- [x] Run actionlint
- [x] Codex review: random masked admin password, and one concurrency group per commit
- [x] Antigravity review: password was already masked. Wait for Postgres roles and RabbitMQ definitions before starting services.
- [x] Open the pull request
