### Run 2026-12-25T03:14:43Z
- Revision: 6c64a5a + uncommitted DPP-96 changes (committed unchanged afterwards)
- Environment: local compose stack, course-service container rebuilt from the branch, JDK/Quarkus 3.40.2.1
- Execution: verify.py over HTTP with an admin token; outbox_events counted in Postgres
- Artifacts: run1/http.log, verify.py


### Run 2026-12-25T03:23:30Z
- Revision: 223c1b6 + self-review fixes (committed unchanged as 2ac042f)
- Environment: local compose stack, course-service container rebuilt from the branch
- Execution: verify.py over HTTP with an admin token; 106 course-service tests, spotlessCheck
- Artifacts: run2/http.log (24 checks, 0 failed), verify.py

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Valid create and update | 201 and 200 | 201 and 200 | run2/http.log (Run 2026-12-25T03:23:30Z) | pass |
| AC2 | Blank or long title, NUL character, negative, 3-decimal or too large price, zero duration, on create and update | 422 urn:dpp:invalid-course, nothing changed | As expected, stored course unchanged | run2/http.log (Run 2026-12-25T03:23:30Z) | pass |
| AC3 | Zero capacity; end before start | 422 urn:dpp:invalid-batch, no event | As expected, outbox +0 | run2/http.log (Run 2026-12-25T03:23:30Z) | pass |
| AC4 | Batch for inactive course | 409 urn:dpp:inactive-course | 409, outbox +0 | run2/http.log (Run 2026-12-25T03:23:30Z) | pass |
| AC5 | Price 0 and one-day batch | Accepted | 201, outbox +1 | run2/http.log (Run 2026-12-25T03:23:30Z) | pass |

Verification: Verified. Passed 5, failed 0, not run 0.

### Final revision
- 5364826 adds only tests on top of 2ac042f: 108 course-service tests and spotlessCheck pass. Live results above still apply.
