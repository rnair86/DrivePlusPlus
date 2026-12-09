# Plan: DPP-48 recipient email lookup

## Brief Description

Notification-service resolves a recipient user ID to the current email by calling an internal user-service read. The route is limited to the notification-service credential, is not on the public gateway, and does not store the address in notification-service.

## Implementation Strategy

Add `GET /internal/recipients/{userId}/email` on user-service. The path is outside `/api/*`, so the existing Traefik `PathPrefix(/api/v1/users)` rule does not publish it. The handler uses `UserAccountRepository` through a small use case and returns only the email. An unknown account or a blank address is 404. A path segment that is not a UUID is 400.

Authentication is HTTP Basic for the configured `notification-service` user with role `NOTIFICATION_SERVICE`. Anonymous callers get 401. A valid user JWT without that role gets 403. The password comes from `NOTIFICATION_SERVICE_CREDENTIAL`.

notification-service gets a `RecipientEmailLookup` port. The HTTP adapter classifies 200 as found, 404 as missing, and timeouts, connection failures, and other upstream statuses as unavailable. `ProcessDomainEventUseCase` looks up the address after the preference and template checks. A found address is used only for that send. A missing address is stored as a failed delivery with a fixed message and no provider call. An unavailable lookup throws so the transaction rolls back and the broker can redeliver. `DomainEventMapping` stops copying a user ID into the recipient address.

A test-only lookup replaces the HTTP client when the notification-service tests boot Quarkus, so the broker tests do not call user-service.

## Impacted Services

- `user-service` internal read, security config, and `UserResourceTest`
- `notification-service` lookup port, HTTP adapter, delivery use case, event mapping, and tests
- No schema change and no Traefik route

## Architecture Justification

The repository port stays in the application use case, and the HTTP call stays in an adapter. The use case depends on the lookup result, not on JAX-RS or the JDK HTTP client. Keeping the route off `/api/*` is what leaves it off the public gateway without a second routing table.

## Risk Assessment

- Basic auth and JWT both stay enabled. A user token presented to the internal route authenticates, then the role check rejects it.
- A missing address writes a final failed row, so it is not retried. A temporary lookup does not write a row.
- The email is not stored on the notification log and is not written to the lookup error.
- Quarkus broker tests need the stub lookup. The HTTP classification is covered by a direct client test against a local server.

## Execution Checklist

- [x] Write failing user-service and notification-service tests
- [x] Add the internal read and the notification lookup
- [x] Run `:user-service:test` and `:notification-service:test`
- [ ] Review and open the pull request
