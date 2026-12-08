# Plan: Protect notification history and template APIs

## Brief Description

DPP-10 stops authenticated callers from reading another account's notification history and from listing or editing templates unless they are administrators. Recipients stay limited to their own history. Unauthenticated calls to these routes stay rejected.

## Implementation Strategy

Enforce the rules at the REST boundary in `NotificationHistoryResource` and `TemplateResource`, using the same JWT subject and `ADMIN` role checks already used by the user and notification-preference services. The history and template use cases stay unchanged and free of security types.

For a non-admin history call, take the verified JWT subject when `userId` is omitted, and reject a subject that is missing, not a JWT, or not the canonical UUID text before the use case runs. An explicit `userId` that is not that same text is rejected the same way. Administrators may omit `userId` or set it, and event and date filters are still forwarded.

Template list and update require the `ADMIN` role, both as an in-method check (so a direct call cannot reach the use case) and with `@RolesAllowed("ADMIN")` at the JAX-RS boundary. `/api/*` is already `authenticated`, which is what returns 401.

Tests are written first in `NotificationResourceTest`. Unit tests cover scoping and the "use case not called" rule. HTTP tests in the same file cover 401, 403, and a rejected template edit leaving the stored template unchanged.

## Impacted Services

- `notification-service` history and template REST resources
- `notification-service` web API tests
- No schema, messaging, or other services

## Architecture Justification

Identity and role belong at the REST adapter. Putting them in the use case would pull Quarkus security into application code and break the clean-architecture rule that core and application stay framework-free. Matching the preference service's exact subject-text comparison avoids treating uppercase or short UUID spellings as the same account.

## Risk Assessment

- A non-canonical JWT subject is rejected even when `UUID.fromString` would normalize it. That matches the preference service and is the intended bypass fix.
- Only the role name `ADMIN` is treated as administrator, matching `UserRole` and existing tokens.
- Template rows are unique per event type and channel. HTTP tests that update one must restore it.
- Existing unit tests construct the resources directly, so they must pass a security identity. Admin callers keep the old "forward the given user id" behavior.
- 401 is produced by the existing `/api/*` authentication policy. The new tests lock that in; they do not add a second anonymous check inside the method.

## Execution Checklist

- [x] Write failing unit and HTTP tests for the acceptance criteria
- [x] Run the new tests and confirm they fail because the checks are absent
- [x] Enforce history scoping and admin-only template access at the REST boundary
- [x] Re-run the new tests and confirm they pass
- [x] Run `:notification-service:test` with local Postgres and RabbitMQ
- [ ] Codex review of `git diff origin/main...HEAD`, then a second reviewer because this is auth
- [ ] Fix valid findings and open the pull request
