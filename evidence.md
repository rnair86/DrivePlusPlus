# DPP-78 evidence

Revision: `d45a50cd7e7131f8446bc33df88030006299f669` (clean)
Environment: local; Vite dev server from the feature worktree on :5173, services behind Traefik on :8000; synthetic data.

### Run 2026-12-24T14:54Z
- `pnpm lint`, `typecheck`, `test`, `build`: all exit 0; 21 test files, 268 tests (gates.log).

### Run 2026-12-24T14:55Z
- Playwright: register, enrol, already-enrolled, no batches, 390px dark, batch full. Screenshots listed below.

### Run 2026-12-24T14:57Z
- Playwright: keyboard-only selection and Cancel. Chrome DevTools: Lighthouse snapshot. Results are recorded here; no separate artifact was saved.

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Register, pick course and batch, Enrol student | Lands on record with awaitingInvoiceForEnrollmentId | Record page; history state held the enrolment id; banner "Invoice is being created" | proof-from-register.png, proof-record-after-enrol.png (14:55Z) | pass |
| AC1 | Cache invalidation and toast | Three keys invalidated, "<name> enrolled." | Asserted in the automated test | gates.log (14:54Z) | pass |
| AC2 | Batch with 0 seats | Cannot be selected | Radio disabled, row badge "Full" | proof-mobile-dark-batches.png (14:55Z) | pass |
| AC3 | Batch fills after selection, then submit | Batch-full sentence, list refreshed | Sentence shown; row turned Full and unchecked; button disabled | proof-batch-full.png (14:55Z) | pass |
| AC3 | Already enrolled, then submit | Already-enrolled sentence | Sentence shown | proof-already-enrolled.png (14:55Z) | pass |
| AC4 | Cancel after selecting | Record page, no POST | Record page; 0 enrolment POSTs | run 14:57Z | pass |
| AC4 | Skip for now | Record page, no POST | Covered by the automated test; link shown live | gates.log, proof-from-register.png | pass |
| extra | Course with no batches | Empty message, button disabled | As expected | proof-no-batches.png (14:55Z) | pass |
| extra | Keyboard only | Space selects course, Tab to batch, Space selects | Batch checked, solid focus outline, button enabled | run 14:57Z | pass |
| extra | 390px dark | Stacked rows, no horizontal overflow | Overflow 0 | proof-mobile-dark-top.png, proof-mobile-dark-batches.png (14:55Z) | pass |
| extra | Lighthouse snapshot, desktop | Accessibility passes | Accessibility 100, best practices 100; SEO 60 and agentic 33 from app-wide meta, robots, llms and ARD items | run 14:57Z | pass |
| downstream | Invoice appears on the record (DPP-77 behaviour) | Invoice row | Not observed: the local course-service outbox relay is off by design (DPP-19 gate) | - | not run |
