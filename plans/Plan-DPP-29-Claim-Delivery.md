# Plan: DPP-29 claim each delivery

## Brief Description

Persist one notification delivery row before the provider is called, with a stable provider key. A second worker or a replay must not send again. Recovery after a crash resubmits that same key. After the deduplication window, an unknown acceptance is recorded and not sent again.

## Implementation Strategy

Add `provider_key` and `claimed_at` to `notification_log`, and allow `CLAIMED` and `UNCERTAIN` statuses. The unique key stays `(source_event_id, user_id, channel)`.

`beginClaim` inserts a `CLAIMED` row in its own transaction. A conflict locks the existing row. A terminal status (`SENT`, `FAILED`, `SUPPRESSED_BY_PREFERENCE`, `UNCERTAIN`) is not sent. A fresh claim is left to its owner. An abandoned claim inside the deduplication window is taken by compare-and-set on `claimed_at` and sent with the original key. An abandoned claim outside that window becomes `UNCERTAIN` with no send.

The use case looks up the address and checks the template before claiming. It sends only after `beginClaim` returns a row this worker owns, then `finishClaim` records the outcome in a new transaction. The sender port takes the provider key. The logging sender still ignores it. A test sender accepts one delivery per key.

Quiet-hour deferral is not implemented. The claimed row is the record that later deferral will reuse. A real provider sandbox stays with DPP-11.

## Impacted Services

- `notification-service` log schema, repository, delivery use case, and sender port
- No other service and no public API change

## Architecture Justification

The claim commits before the provider call, so a crash after acceptance still leaves the key. The repository owns the database transaction. The use case decides send, skip, or uncertain. The provider key is an argument to the existing sender port, so a later real provider can deduplicate without another workflow change.

## Risk Assessment

- A claim lease that is too short can let a second worker send while the first is still in the provider call. The default lease is 30 seconds.
- `FAILED` is terminal in this ticket. Temporary provider retries stay with DPP-30.
- Holding no row lock during the provider call is intentional. Ownership is the compare-and-set on `claimed_at`.
- Existing rows are backfilled with a key and left terminal, so they are not sent again.

## Execution Checklist

- [x] Add the migration, claim operations, and sender key
- [x] Cover one claim, crash recovery, replay, and an expired window
- [x] Run `:notification-service:test`
- [ ] Review and open the pull request
