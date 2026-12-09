# Plan: DPP-11 send notification emails through a real provider

## Brief Description

Replace the hardcoded logging email sender with a real HTTP email provider adapter (Resend) behind the existing `NotificationSender` port, while keeping the logging stub available and default for local development and tests until retry policy requirements (DPP-30) are enabled. Pass the stable `providerKey` from the delivery claim as the provider `Idempotency-Key`, classify temporary vs permanent provider failures so temporary failures remain retryable without creating a `FAILED` record, and reject unusable email addresses without calling the provider.

## Implementation Strategy

1. **Provider selection and configuration (`Resend`):**
   - Select **Resend** (`POST /emails`) because it natively supports an `Idempotency-Key` header with a 24-hour deduplication window, matching `dpp.notification.dedup-window=PT24H`, and requires no third-party SDK beyond the JDK `HttpClient` and Jackson already used in `HttpRecipientEmailLookup`.
   - Externalize configuration in `notification-service/src/main/resources/application.properties` and `local/docker-compose.services.yml`:
     - `dpp.notification.email.provider=${NOTIFICATION_EMAIL_PROVIDER:logging}` (`logging` or `resend`; default `logging` keeps real sends disabled until explicitly enabled).
     - `dpp.notification.email.base-url=${NOTIFICATION_EMAIL_BASE_URL:https://api.resend.com}`
     - `dpp.notification.email.api-key=${NOTIFICATION_EMAIL_API_KEY:}`
     - `dpp.notification.email.from=${NOTIFICATION_EMAIL_FROM:no-reply@driveplusplus.local}`
     - `dpp.notification.email.timeout=${NOTIFICATION_EMAIL_TIMEOUT:PT5S}`
   - Validate configuration eagerly when `provider=resend` (reject blank API key or sender address, or unknown provider names).

2. **Email provider adapter (`NotificationSenders.kt`):**
   - Introduce an internal `EmailSender` interface in `infrastructure.sender` implemented by `LoggingEmailSender` (stub) and `ResendEmailSender` (real HTTP adapter).
   - `ResendEmailSender` sends `POST {baseUrl}/emails` with:
     - `Authorization: Bearer {apiKey}`
     - `Content-Type: application/json`
     - `Idempotency-Key: {providerKey}`
     - JSON payload `{"from": from, "to": [recipient], "subject": subject ?: "", "text": body}`
   - Response classification:
     - `2xx`: accepted -> `SendResult(success = true, providerMessageId = idOrNull, error = null)` (captures `id` when present; still records accepted even if `id` is absent).
     - `408`, `429`, `5xx`, or transport/timeout exceptions -> temporary failure `SendResult(success = false, providerMessageId = null, error = "email provider temporarily unavailable", retryable = true)` (never logs or includes recipient address or API key).
     - Other `4xx` (e.g. `400`, `401`, `403`, `422`) -> permanent failure `SendResult(success = false, providerMessageId = null, error = "email provider rejected delivery (HTTP {status})", retryable = false)`.
   - `CompositeNotificationSender` dispatches `NotificationChannel.EMAIL` to the configured `EmailSender`, forwarding `providerKey`.

3. **Use case handling (`NotificationModels.kt`, `NotificationUseCases.kt`):**
   - Add `retryable: Boolean = false` to `SendResult` (preserving backward compatibility with existing callers/tests).
   - Add `ProviderDeliveryUnavailable` exception in `NotificationUseCases.kt`.
   - In `ProcessDomainEventUseCase`:
     - Validate that a looked-up email address is usable (non-blank, no whitespace/control characters, basic `local@domain` shape); treat an unusable address as `DeliveryStatus.FAILED` with `ADDRESS_UNAVAILABLE` without calling `notificationSender`.
     - When `notificationSender.send(...)` returns `!result.success && result.retryable`, throw `ProviderDeliveryUnavailable(result.error)` inside `withOwnedClaim` so the transaction rolls back, leaving the row `CLAIMED` with its original `providerKey` for retry.
     - When `!result.success && !result.retryable`, record `DeliveryStatus.FAILED` with `result.error` and publish `notification.failed`.
     - When `result.success`, record `DeliveryStatus.SENT` with `result.providerMessageId` and publish `notification.sent`.

4. **Verification and testing:**
   - Extend `NotificationUseCasesTest.kt` to cover:
     - Unusable looked-up address records `FAILED` without calling the sender.
     - Temporary provider failure throws `ProviderDeliveryUnavailable`, leaves claim in `CLAIMED`, and retrying reuses the exact same `providerKey` to complete `SENT`.
     - Permanent provider failure records `FAILED` and does not throw.
   - Add `EmailProviderAdapterTest.kt` in `notification-service/src/test/kotlin/org/rnair/driveplusplus/notificationservice/infrastructure/sender/` using an embedded `com.sun.net.httpserver.HttpServer` (compatible test endpoint) covering:
     - Provider acceptance (`200` with `id`), verifying `Authorization`, `Idempotency-Key`, and JSON payload, and capturing `providerMessageId`.
     - Acceptance without `id` still succeeds.
     - Deduplication behavior when the same `providerKey` is retried against the test endpoint.
     - Permanent `4xx` rejection (`400`/`401`/`422`) returns non-retryable failure without leaking credentials or recipient address.
     - Temporary failures (`429`, `503`, timeout, connection refused) return retryable failure.
     - `CompositeNotificationSender` provider selection (`logging` vs `resend`, and fail-fast on missing `resend` config).
   - Run `.\gradlew.bat :notification-service:test` against the local infrastructure stack.

## Impacted Services

- `notification-service`:
  - `core/models/NotificationModels.kt` (`SendResult.retryable`)
  - `application/usecase/NotificationUseCases.kt` (`ProcessDomainEventUseCase`, `ProviderDeliveryUnavailable`, unusable-address guard)
  - `infrastructure/sender/NotificationSenders.kt` (`EmailSender`, `ResendEmailSender`, `LoggingEmailSender`, `CompositeNotificationSender`)
  - `src/main/resources/application.properties` (externalized email provider config)
  - `src/test/kotlin/.../application/usecase/NotificationUseCasesTest.kt`
  - `src/test/kotlin/.../infrastructure/sender/EmailProviderAdapterTest.kt`
- `local/docker-compose.services.yml` (pass-through env vars for email provider, defaulting to `logging`)
- No database schema changes, no public API changes, and no other services modified.

## Architecture Justification

- Keeps `core` and `application` free of HTTP/provider SDK imports: `ProcessDomainEventUseCase` only sees `NotificationSender` and `SendResult`.
- Uses JDK `HttpClient` + Jackson directly rather than adding a vendor SDK dependency, keeping `notification-service` lightweight and matching `HttpRecipientEmailLookup`.
- Resend's 24-hour `Idempotency-Key` window aligns directly with `dpp.notification.dedup-window=PT24H` established in DPP-29.
- Defaulting `dpp.notification.email.provider=logging` keeps local tests and docker-compose safe without credentials and satisfies the rollout gate ("Enable real sends only after the linked claim and retry requirements are met").

## Risk Assessment

- **Credential / PII leakage:** Error messages returned by `ResendEmailSender` must never echo the API key, response body containing recipient addresses, or the recipient email itself.
- **Retry semantics before DPP-30:** Throwing `ProviderDeliveryUnavailable` causes RabbitMQ redelivery while leaving the row `CLAIMED`. Once DPP-30 adds bounded backoff retries, it will reuse the same `SendResult.retryable` classification.
- **Timeout vs claim lock:** `withOwnedClaim` holds a `PESSIMISTIC_WRITE` row lock during the provider HTTP call, so `dpp.notification.email.timeout` is bounded (default 5 seconds) to avoid holding database connections open indefinitely.
- **Empty subject:** `NotificationTemplate.subjectTemplate` is nullable; Resend requires a subject string, so null subjects fall back to `""`.

## Execution Checklist

- [x] Create feature branch `feat/DPP-11-real-email-provider` from `main`
- [x] Update `SendResult` and `ProcessDomainEventUseCase` for retryable provider failures and unusable addresses
- [x] Implement `ResendEmailSender`, `EmailSender` selection, and externalized config in `NotificationSenders.kt`, `application.properties`, and `local/docker-compose.services.yml`
- [x] Extend `NotificationUseCasesTest.kt` and add `EmailProviderAdapterTest.kt`
- [x] Run `:notification-service:test` and formatting checks (`ktlintCheck` / `check`) with local infrastructure running
- [x] Verify all acceptance criteria and update plan checklist
