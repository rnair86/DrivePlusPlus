# DPP-105 evidence

### Run 2026-12-26T071146Z (supersedes earlier runs)
- Revision: 5fe3fcefb0cb0eef36c17771fad5b84df3e4e7a4 (clean)
- Environment: local; course-service container built from the branch; gateway localhost:11000; Vite dev server from the worktree on 11173
- Execution: scripts/api_proof.py, scripts/ui_proof.cjs, scripts/ui_dblclick.cjs
- Artifacts: 2026-12-26T071146Z/

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | ADMIN deactivates | inactive; enrolment 409 urn:dpp:inactive-course | as expected | 2026-12-26T071146Z/api-proof.log, 2026-12-26T071146Z/02-inactive.png | pass |
| AC2 | ADMIN activates again | enrolment 201 | as expected | 2026-12-26T071146Z/api-proof.log | pass |
| AC3 | deactivation between a PUT's read and save | stays inactive | PUT waited on the row lock, title saved, active false | 2026-12-26T071146Z/api-proof.log | pass |
| AC4 | non-ADMIN and unknown id | 403 and 404 | 403, 404, anonymous 401 | 2026-12-26T071146Z/api-proof.log | pass |
| Boundary | no body, null, or active not a boolean | 400, unchanged | 7 bodies all 400 | 2026-12-26T071146Z/api-proof.log | pass |
| Page | badge, button both ways, toast, sending, failure, mobile | as ticket | as expected | 2026-12-26T071146Z/01..06 png, 2026-12-26T071146Z/ui-proof.log | pass |
| Page | double click | one PATCH | two before the fix (log carried over from the 06:35Z run, before commit 931b381), one after | 2026-12-26T071146Z/ui-dblclick-before-fix.log, 2026-12-26T071146Z/ui-dblclick.log | pass |
