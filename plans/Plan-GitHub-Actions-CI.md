# Plan-GitHub-Actions-CI

## Brief Description

Implement DPP-52 and the dependent DPP-53 in one branch. DPP-52 adds a path-filtered GitHub Actions workflow (`.github/workflows/ci.yml`) that runs Spotless, compiles main and test sources, and builds with `-x test`, and sets `gradlew` to Git mode `100755`. DPP-53 extends the same workflow with a Docker-backed `test` job that boots the Postgres 18 and RabbitMQ 4 Compose stack, probes real readiness, and runs the Gradle `:test` tasks. No deployment, branch protection, or application changes.

## Implementation Strategy

1. Set the Git executable bit on `gradlew` with `git update-index --chmod=+x gradlew` (content stays LF per `.gitattributes`).
2. Create `.github/workflows/ci.yml` with unfiltered triggers (`push` to `main`, `pull_request` to `main`, `workflow_dispatch`), `contents: read`, and the non-cancelling concurrency expression from the ticket.
3. Job `changes`: checkout with `fetch-depth: 0`, then a bash step (`set -euo pipefail`) that computes `run_all`, `has_build_changes`, `infra_changed`, `services`. PR diff uses `git diff --name-only --no-renames base...head`; `*.md` is ignored; shared paths set `run_all`; infra paths set `infra_changed`; service directories are collected uniquely. The classification logic lives in the workflow script and is exercised locally against synthetic git histories.
4. Job `build`: always runs. A first step reads `has_build_changes`; later steps carry `if:` guards (checkout, setup-java 25 temurin, setup-gradle, Gradle). This keeps the job green and cheap for docs-only PRs.
5. Job `test` (`needs: [changes, build]`): always runs; a gate step computes `should_test`; later steps are guarded. Steps: checkout, setup-java, setup-gradle, `docker compose up -d`, bounded Postgres readiness (TCP, each application role runs `SELECT 1`), bounded RabbitMQ readiness (AMQP port, `rabbitmq-diagnostics check_running`, definitions objects via `rabbitmqctl`), Gradle test tasks with `--no-build-cache`, failure diagnostics, JUnit XML upload (`if: always()`, `if-no-files-found: ignore`), `down -v` on `always()`.
6. Pin action majors verified against the primary release/tag sources on 2026-12-04: `actions/checkout@v7`, `actions/setup-java@v6`, `gradle/actions/setup-gradle@v6`, `actions/upload-artifact@v7` (all `node24`).
7. Verify locally: gradlew mode, the two Gradle command lines from DPP-52, actionlint, path-filter cases, then the eight-module test command against an isolated Compose project (own project name, container names, network, volumes; the pre-existing `dpp_postgres` and `dpp_rabbitmq` stack is left untouched). Because application.properties hardcodes ports 5432 and 5672 and only the host is overridable (`POSTGRES_HOST`, `RABBITMQ_HOST`), the isolated run executes Gradle inside a JDK 25 Linux container joined to the isolated network.
8. Record any proven baseline defects found in the process and report them instead of fixing unrelated code.

## Impacted Services

- `.github/workflows/ci.yml` (new).
- `gradlew` (Git mode only, no content change).
- `plans/Plan-GitHub-Actions-CI.md` (this file).
- Formatting only: `build-logic/src/main/kotlin/dpp.kotlin-library.gradle.kts` and `build-logic/src/main/kotlin/dpp.quarkus-service.gradle.kts`.
- Read only, verified but not modified: `dpp-commons`, all seven services, `local/docker-compose.infrastructure.yml`, `local/db-bootstrap/init.sh`, `local/rabbitmq/*`.
- No database schema, API, Helm chart, or application dependency changes.

## Architecture Justification

A single workflow with a `changes` job, an always-green `build` job, and an always-green `test` job keeps required status checks reliable on docs-only PRs (workflow-level `paths:` filters would leave checks pending). Step-level gating inside the job was chosen over job-level `if:` because skipped jobs report as skipped, not success, for some required-check configurations and for downstream `needs`. Change detection in bash with plain git avoids a third-party path-filter action dependency and supply-chain surface. Running Compose from the repository file reuses the exact local stack so CI matches developer environments. `--no-build-cache` is required because `org.gradle.caching=true` would otherwise replay cached test results without touching the stack.

## Risk Assessment

- Path-filter logic errors could skip needed checks. Mitigation: `set -euo pipefail`, merge-base three-dot diff, `fetch-depth: 0`, local test cases for docs-only, single service, shared file, infra only, rename across services, and empty diff.
- Concurrency: non-PR events use `run_id` in the group so `main` and manual runs are never cancelled.
- Readiness false positives: probes use TCP as the application roles, not the Unix-socket init server; RabbitMQ checks confirm definitions were imported.
- Secrets: none required; credentials in Compose and definitions are the existing local dev values already in the repo. `permissions: contents: read` only.
- Tests that depend on ports 5432 and 5672 on the runner: ports are published by Compose to localhost; hosts default to `localhost`.
- Live Actions behavior (Java 25 availability, runner Docker, timings) cannot be proven locally and is pending parent verification after the push.
- `docker compose down -v` in CI only touches the CI project volumes; locally the pre-existing stack must never be torn down.

## Execution Checklist

- [x] Fetch DPP-52 and DPP-53 from Jira (no comments)
- [x] Review `docs/system-design/driving-school-system-design.md`
- [x] Verify current stable action majors against primary sources
- [x] Create this plan file
- [x] Set `gradlew` to mode `100755` and confirm with `git ls-files --stage gradlew`
- [x] Write `.github/workflows/ci.yml` (triggers, permissions, concurrency, `changes`, `build`, `test`)
- [x] Run actionlint against the workflow
- [x] Exercise path-filter cases locally
- [x] Run `:build-logic:spotlessCheck spotlessCheck testClasses build -x test` (Windows and Linux: only `:build-logic:spotlessKotlinGradleCheck` fails, baseline defect in `dpp.kotlin-library.gradle.kts` and `dpp.quarkus-service.gradle.kts`; reported, not fixed here)
- [x] Run `:user-service:spotlessCheck :user-service:testClasses :user-service:build -x test`
- [x] Verify readiness probes against an isolated Compose project
- [x] Run the eight-module `:test` command against the isolated stack with `--no-build-cache`
- [x] Verify `:user-service:test` passes without `privateKey.pem`
- [x] Record baseline defects and remaining gaps
- [x] Commit on the local branch (no push, no PR)

- [x] Apply Spotless to the two convention scripts that fail the new full CI check.
- [x] Disable Gradle parallel execution in the test job and verify path filtering with Unicode filenames, renames, and an invalid merge base.
- [x] Rerun the full build and lint the workflow before publishing. Both passed.
