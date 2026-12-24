# DPP-79 evidence

### Run 2026-12-24T16:45:00Z
- Revision: `193285267f8b7f60ea74c322ce11a53e612cbb47` (clean)
- Environment: local. Vite dev server from the worktree on :5179, /api proxied to Traefik :8000 and the local services.
- Execution: Playwright drove the browser; lost replies made by forwarding the POST and aborting the response. Database read with psql. pnpm lint, typecheck, test, build.
- Artifacts: `run3/` (run1/ and run2/ are superseded)

### Run 2026-12-24T17:20:00Z (final revision)
- Revision: `270920409d187f99cd613139a0fbf906ed17e227` (clean)
- Environment: same local stack and Vite dev server.
- Execution: final commit only changes key-conflict handling and a test, so this run checks that path, repeats the lost-reply retry, and re-runs the four commands.
- Artifacts: `run4/`

Decision by the user on 2026-12-24: the Amount and Method fields are locked while the outcome of a payment is unknown (Section 10). AC3 therefore applies to a submit whose failure is known.

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | 40.00 cash on a 100.00 invoice | POST with amount, method and UUID key; invoices re-read; toast; dialog closes | 201, one row 40.00 CASH with that key; row Paid 40.00 (request body shape is asserted by the unit test) | run3/01-dialog.png, 02-recorded-toast.png, live-run.log, database.txt | pass |
| AC2 | Server saves, reply dropped, Retry | Same key, one payment, fields locked | 201 twice, same key, one row | run3/04-uncertain-locked.png, live-run.log, database.txt | pass |
| AC3 | Refused submit, then changed amount and method | New key | Retry kept the key, got 422, fields unlocked; changed details used a new key | run3/06-overpayment-unlocked.png, live-run.log, database.txt | pass |
| AC4 | Lost after save, then Close | Dialog closes, invoices re-read | Dialog closed, GET 200, row Paid 30.00 | run3/07-closed.png, live-run.log | pass |
| AC5 | 60.01 against a 60.00 balance | Field error, no request | Error shown, 0 requests | run3/03-over-balance.png | pass |
| Inferred | 403 on a retry (simulated) | Fields stay locked, warning kept | As expected | run3/05-403-still-locked.png, live-run.log | pass |
| Inferred | Invoice paid elsewhere while open | Mapped sentence | 409 sentence shown | run3/08-already-paid.png | pass |
| Inferred | Dark mode and 375px phone width | Readable, fits, no sideways scroll | As expected | run3/09-dark-desktop.png, 10-dark-phone.png, 11-light-phone.png | pass |
| Inferred | Key conflict on a retry (409 simulated) | Only Close is offered | Close only, conflict sentence shown | run4/01-conflict-close-only.png, live-run.log | pass |
| AC2 (final revision) | Server saves, reply dropped, Retry | Same key, one payment | 201 twice, same key, one row of 70.00 | run4/02-retry-recorded.png, live-run.log, database.txt | pass |
| Ticket commands | lint, typecheck, test, build (final revision) | All pass | 314 tests pass | run4/checks.log | pass |

Verification: Verified (passed 11, failed 0, not run 0)
