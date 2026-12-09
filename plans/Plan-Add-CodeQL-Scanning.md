# Plan: Add CodeQL scanning

## Brief Description

DPP-55 adds a GitHub Actions workflow that scans the Kotlin services with CodeQL and uploads the results to code scanning. The existing build and test workflow stays as it is.

## Implementation Strategy

Add `.github/workflows/codeql.yml`. It uses `github/codeql-action` v4 for `java-kotlin` with a manual build, because Kotlin is not analyzed when the build mode is `none`. The compile step is `./gradlew classes --no-build-cache` on Temurin 25, after CodeQL init, using the same setup-java and setup-gradle actions as CI. The build cache stays off because a restored cache entry skips the compiler and CodeQL then sees no source. The query suite is `security-extended`.

The workflow runs on pull requests to `main`, pushes to `main`, a weekly schedule, and manual dispatch. A pull request that changes only Markdown succeeds without compiling or analyzing. The workflow permissions are `actions: read`, `contents: read`, and `security-events: write`. `ci.yml` is not modified.

This file is CI configuration, so there is no application test to write first. Verification is actionlint plus a Gradle dry run that the `classes` task resolves.

## Impacted Services

- GitHub Actions only
- No service, database, or API changes

## Architecture Justification

A separate workflow keeps the scan off the Postgres and RabbitMQ test job and leaves the existing workflow at `contents: read`. A manual Gradle compile matches the JDK and the projects CI already builds, which is more reliable than autobuild for this multi-project build.

## Risk Assessment

- The first analysis can report existing findings. This change does not fix application code.
- `security-extended` includes lower-precision queries, so some alerts may be false positives. They are dismissed in the code scanning UI rather than by dropping the suite.
- CodeQL will not reliably flag a missing Quarkus role check.
- A Markdown-only pull request produces no CodeQL check run. The workflow itself still succeeds, which matches the current CI skip pattern.
- JDK 25 bytecode must be accepted by the CodeQL bundle shipped with action v4. The first Actions run is the proof.

## Execution Checklist

- [x] Add `.github/workflows/codeql.yml`
- [x] Confirm `./gradlew classes` resolves and actionlint accepts the workflow
- [x] Read-only review of `git diff origin/main...HEAD`
- [x] Open the pull request
