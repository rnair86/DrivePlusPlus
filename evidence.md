# DPP-86 verification

## Run 2026-12-22 (all times local)
- Revision: branch chore/DPP-86-quarkus-4-trial at c59738e (clean apart from an untracked .quarkus/ folder), baseline at 279922a
- Environment: local, Windows 11, Temurin 25.0.4, Gradle 9.6.1, shared local PostgreSQL and RabbitMQ
- Execution: `gradlew build --continue --no-build-cache` (serial unless noted), `quarkus update --stream=4.0 --dry-run`

| Stage | Change under test | Result | Log |
|---|---|---|---|
| Baseline | Quarkus 3.40.2.1, Kotlin 2.4.10 | All modules pass (two needed a serial rerun) | baseline-3.40.log, baseline-rerun.log |
| Tool | quarkus update --stream=4.0 | Fails in the services | quarkus-update-dryrun.log |
| 1 | Version bump to 4.0.2.1 only | dpp-outbox and notification-service do not compile | q4.log |
| 2 | Plus Jackson 3 package renames | More failures unmasked | q4-ported.log |
| 3 | Plus exchange.name="" on consumers, e2e Kotlin module | Binding failures gone | q4-exp3.log |
| 4 | Plus remaining Jackson 3 API fixes | 15 test failures | q4-final.log, q4-rest.log |
| 5 | Plus Kotlin 2.5.0 | Same 15 test failures | q4-kotlin25.log |
