# DPP-71 evidence

### Run 2026-12-23T13:56:35Z
- Revision: `3820868bb2c88ba96ea54ece0d825b7ea88a3a5e` (tests and build rerun on this commit, gradle-output.log). login-422.http was captured at e4c21ee; the only later change is documentation.
- Environment: local, Windows 11, JDK 25.0.4, Quarkus 3.40.2.1, shared local PostgreSQL; throwaway user-service on port 18081 with a placeholder recipient-lookup credential
- Execution: `gradlew.bat test spotlessCheck --continue --rerun-tasks`; `gradlew.bat :user-service:quarkusBuild`; `java -jar quarkus-run.jar` then curl
- Artifacts: dpp-commons-tests.xml, full-test-summary.txt, gradle-output.log, login-422.http

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Subclass without errorType | type about:blank | about:blank | dpp-commons-tests.xml | pass |
| AC1 | Real 422 from a running user-service | type about:blank | about:blank, HTTP 422 | login-422.http | pass |
| AC2 | ConflictException with urn:dpp:example | HTTP 409, same type | matched (also 404 and 422) | dpp-commons-tests.xml | pass |
| AC3 | Existing one-argument call sites | all modules compile, tests pass | build successful, 0 failures | full-test-summary.txt | pass |
| Inferred | Unexpected 500 keeps the default | type about:blank | about:blank | dpp-commons-tests.xml | pass |

No service sets a custom code yet, so the custom type is proven at mapper level only.
