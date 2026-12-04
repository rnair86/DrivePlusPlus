# Tasks

All review tasks are filed under [Jira epic DPP-2](https://rnair86.atlassian.net/browse/DPP-2). The DPP identifiers in headings and task text are the original repository task IDs. Use the links below each heading for the assigned Jira keys, current status, and dependencies.

## P0

### DPP-001 Remove the built-in administrator credential from startup

- [x] Filed in Jira [DPP-3](https://rnair86.atlassian.net/browse/DPP-3)
- Service: `user-service`
- Suggested labels: `security`, `bug`, `P0`

**Problem**\
On an empty database, the startup observer creates an active administrator from a fixed credential in the source.

**Agreed approach**\
Provision the first administrator once using credentials supplied through a deployment secret. Leave existing accounts untouched during startup.

**Implementation**

1. Replace the hard-coded email and password with deployment-supplied configuration. Use the existing password hasher before persisting the account.
2. Require both settings for bootstrap on an empty database. When credentials are absent or incomplete, skip account creation and log a diagnostic without credential values.
3. Make first-admin creation idempotent across restarts and concurrent starts. Preserve the existing empty-database restriction and use a database-backed guard so competing replicas can start successfully.
4. Document how to inject initial credentials, remove the bootstrap secret after provisioning, and rotate the old default credential on installations that used it.

**Acceptance criteria**

- An empty database with valid bootstrap credentials gets exactly one active administrator that can sign in with the supplied credentials.
- An empty database without complete bootstrap credentials gets no administrator from startup. Logs contain no passwords.
- Concurrent startup and restart leave one bootstrap account. A populated database remains unchanged even if bootstrap credentials are supplied.
- Existing deployments have a documented rotation procedure for the legacy default account. Startup does not automatically change its credentials.

[User service review](../../user-service/docs/private/codex-review/Review.md#p0-remove-the-built-in-administrator-credential-from-normal-startup)

## P1

### DPP-002 Enforce user-service role and ownership checks

- [x] Filed in Jira [DPP-4](https://rnair86.atlassian.net/browse/DPP-4)
- Service: `user-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
The API requires authentication, but profile and account routes accept account IDs without checking the caller’s role or ownership.

**Agreed approach**\
Administrators manage accounts and directories. Student and instructor accounts can view and edit their own permitted profile fields. Instructor accounts have no access to other users’ student profiles.

**Implementation**

1. Require the `ADMIN` role for account status changes, student and instructor registration, and directory searches and listings.
2. Allow profile reads and updates for administrators and for owners of the corresponding profile type. Match the target account ID against the authenticated JWT subject before looking up or changing any profile on a self-service request.
3. Use profile update requests that expose only editable fields. Keep role, status, and account credentials outside profile updates.
4. Cover the role and ownership rules at the REST boundary while keeping the use cases independent of authentication.

**Acceptance criteria**

- Administrators can register students and instructors, manage account status, browse both directories, and retrieve and update profiles.
- Students and instructors can retrieve and update their own profile fields allowed for self-service.
- Students and instructors receive 403 for another user’s profile, directory access, administrative mutations, and access to the other role’s profile routes.
- Rejected mutations leave stored data unchanged. Protected routes continue to reject unauthenticated callers.

[User service review](../../user-service/docs/private/codex-review/Review.md#p1-apply-role-and-ownership-checks-in-the-api)

### DPP-003 Deny inactive account logins and shorten token lifetime

- [x] Filed in Jira [DPP-5](https://rnair86.atlassian.net/browse/DPP-5)
- Service: `user-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
Authentication verifies credentials and issues an eight-hour token regardless of account status. Suspended and archived accounts can sign in again.

**Agreed approach**\
Issue tokens only to active accounts. Newly issued tokens expire 15 minutes after issuance. Holders of a still-valid token retain access until it expires and sign in again to continue.

**Implementation**

1. Check for `ACTIVE` before invoking the token issuer. Return the same public failure as invalid credentials for suspended and archived accounts.
2. Change token issuance to a 15-minute lifetime. Check JWT verification settings in all seven services so expiration grace does not extend the agreed access window.
3. Document the rollout window. Previously issued tokens carry their original expiration and can remain valid for up to eight hours after the last old-version issuer stops issuing tokens.
4. Keep refresh and immediate revocation outside this issue.

**Acceptance criteria**

- Active accounts with valid credentials can sign in. Suspended and archived accounts cannot obtain a token even with valid credentials.
- New tokens have 15 minutes between issuance and expiration and are rejected by protected APIs after expiry.
- An account suspended just after receiving a new token loses access within 15 minutes. Signing in again while the account is suspended fails.
- The issue documents that the 15-minute bound applies to new tokens and describes when the rollout window ends.

[User service review](../../user-service/docs/private/codex-review/Review.md#p1-honor-account-status-during-authentication)


### DPP-005 Pilot a transactional outbox in user-service

- [x] Filed in Jira [DPP-6](https://rnair86.atlassian.net/browse/DPP-6), [DPP-49](https://rnair86.atlassian.net/browse/DPP-49)
- Service: `user-service`
- Suggested labels: `reliability`, `bug`, `P1`

**Problem**\
User-service sends events directly through the RabbitMQ emitter. The database and broker can record different outcomes if a write rolls back or the broker is unavailable.

**Agreed approach**\
Pilot a PostgreSQL outbox for student registration, instructor registration, and account status changes. Decide whether and how to extract a shared component after the pilot.

**Implementation**

1. Add a Flyway migration for a user-service outbox that retains the existing event envelope and its stable event ID.
2. Save the domain write and its outbox row in one database transaction. Reuse the student registration boundary and establish the transaction for instructor registration and account status changes.
3. Publish committed rows through a scheduled relay using the existing RabbitMQ event types and routing keys. Coordinate concurrent relays so they do not normally dispatch the same row in parallel.
4. Mark a row published only after broker confirmation. Keep unconfirmed rows retryable across restarts and reuse the original event ID. Record failures without logging event payloads.
5. Verify the registration consumer preserves custom notification preferences on replay before enabling retries in a shared deployment. See DPP-007. Capture findings from the pilot before designing the shared component.

**Acceptance criteria**

- Each of the three supported operations commits both the business change and its outbox row. A forced rollback persists neither and emits no event.
- Broker unavailability leaves the event pending. After recovery and relay restart, the event reaches the existing destination with its original event ID and contract.
- A retry after an interrupted confirmation can repeat delivery with the same event ID. Replaying registration preserves the recipient’s explicit preference choices.
- The pilot documents observed retry behavior and the information needed for a later decision about sharing the implementation.

[User service review](../../user-service/docs/private/codex-review/Review.md#p1-persist-outbound-events-with-the-database-change), [Preference replay finding](../../notification-preference-service/docs/private/codex-review/Review.md#p1-make-default-seeding-preserve-user-choices)


### DPP-007 Preserve saved preferences when seeding registration defaults

- [x] Filed in Jira [DPP-7](https://rnair86.atlassian.net/browse/DPP-7)
- Service: `notification-preference-service`
- Suggested labels: `bug`, `reliability`, `P1`
- Required before enabling DPP-005 retries in a shared deployment

**Problem**\
Registration events seed defaults using the same upsert used for explicit changes. A duplicate or late event can restore an enabled default over a saved opt-out and clear quiet hours.

**Agreed approach**\
Seed only missing rows. Preserve an existing preference identified by user, event type, and channel, even if the registration event arrives for the first time after that preference is saved.

**Implementation**

1. Give default seeding a dedicated insert-if-absent repository operation. Use a single PostgreSQL insert with conflict handling on the existing composite key.
2. Keep the current role-specific email defaults and leave explicit preference updates on their existing path.
3. Verify late and replayed registration events against saved opt-outs and quiet hours. Cover a concurrent seed and explicit first write alongside the preference upsert finding.

**Acceptance criteria**

- First registration creates the expected missing defaults for students and instructors.
- Replaying a registration event leaves saved preference values and row counts unchanged when all defaults are present.
- Late registration preserves existing opt-outs and quiet hours while filling in missing defaults.
- Concurrent seeding cannot overwrite an explicit preference. Guaranteeing that an explicit first write also succeeds during that race belongs to DPP-011.

[Notification preference service review](../../notification-preference-service/docs/private/codex-review/Review.md#p1-make-default-seeding-preserve-user-choices)


### DPP-008 Restrict notification preference APIs to the account owner

- [x] Filed in Jira [DPP-8](https://rnair86.atlassian.net/browse/DPP-8)
- Service: `notification-preference-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
The preference API accepts a user ID in the path and requires authentication, but it does not verify that the caller owns the preferences being read or changed.

**Agreed approach**\
Users can manage only their own notification preferences. The same rule applies to administrators.

**Implementation**

1. Keep the existing preference routes and compare the path user ID with the verified JWT subject at the REST boundary.
2. Apply the owner check before reading, bulk upserting, or toggling preferences. Reject mismatches without looking up the target user’s settings.
3. Add API tests for owner access, cross-account denial, and administrator denial for another account.

**Acceptance criteria**

- An authenticated owner can read, bulk update, and toggle their own preferences.
- Any signed-in caller targeting another account receives 403 for all three operations, including administrators.
- Rejected writes change no preferences and publish no events. Unauthenticated requests receive 401.

[Notification preference service review](../../notification-preference-service/docs/private/codex-review/Review.md#p1-apply-role-and-ownership-checks-in-the-api)


### DPP-009 Commit preference updates and outbound events together

- [x] Filed in Jira [DPP-9](https://rnair86.atlassian.net/browse/DPP-9)
- Service: `notification-preference-service`
- Suggested labels: `reliability`, `bug`, `P1`
- Depends on: DPP-005 pilot results and the subsequent outbox design decision

**Problem**\
Bulk changes publish individual preference events before the database commits the batch. A partial failure can leave the notification cache reflecting changes that rolled back. A broker outage can also leave a committed opt-out undelivered.

**Agreed approach**\
Return success after preference changes and their outbox events commit locally. Deliver the updates asynchronously. Notifications can use the previous preference until the delivery cache receives the update.

**Implementation**

1. Apply the outbox design chosen after DPP-005. Write preference update records and outbox rows in the same transaction for bulk edits and individual toggles.
2. Preserve the existing preference update routing key, payload contract, and event identity across retries. Add or coordinate payload changes separately where needed.
3. Relay committed events with broker confirmation and retry. Document the delay between a successful API update and delivery applying the new preference.

**Acceptance criteria**

- A successful bulk edit or toggle commits the preference changes and corresponding outbox rows together, even while RabbitMQ is unavailable.
- Failure within a bulk request rolls back every preference change and outbox row from the request. No consumer receives those changes.
- Pending events survive restart and are relayed when RabbitMQ recovers. The delivery cache can apply the committed update without another API request.
- The API returns after the local commit without waiting for notification delivery to apply the update.

[Notification preference service review](../../notification-preference-service/docs/private/codex-review/Review.md#p1-persist-outbound-events-with-the-database-change)


### DPP-013 Protect notification history and template APIs

- [x] Filed in Jira [DPP-10](https://rnair86.atlassian.net/browse/DPP-10)
- Service: `notification-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
Authenticated callers can read delivery history using another user’s ID or no user filter. Template writes also lack an administrator role check.

**Agreed approach**\
Recipients can view their own history. Administrators can query across accounts for delivery troubleshooting and manage templates.

**Implementation**

1. Resolve the caller’s identity and role at the REST boundary. For a non-admin, use the verified JWT subject when the history filter is omitted and reject an explicit mismatch before calling the use case.
2. Allow administrators to query history with or without a user filter. Preserve the event and date filters for permitted queries.
3. Restrict template listing and updates to the administrator role.

**Acceptance criteria**

- A recipient sees only their own history with either no user filter or their own user ID. Targeting another account returns 403.
- Administrators can query across accounts or filter to a specific recipient.
- Administrators can list and update templates. Other signed-in callers receive 403 for those operations, and rejected edits leave templates unchanged.
- Unauthenticated calls to the protected routes return 401.

[Notification service review](../../notification-service/docs/private/codex-review/Review.md#p1-apply-role-and-ownership-checks-in-the-api)


### DPP-014 Send notification emails through a real provider

- [x] Filed in Jira [DPP-11](https://rnair86.atlassian.net/browse/DPP-11), [DPP-48](https://rnair86.atlassian.net/browse/DPP-48)
- Services: `notification-service`, `user-service`
- Suggested labels: `bug`, `P1`
- Coordinate rollout with DPP-017 for deduplication and DPP-018 for retry behavior.

**Problem**\
The active email sender returns a generated success ID without sending. Most notification events contain a user ID, and the mapper currently substitutes that ID for an email address.

**Agreed approach**\
Resolve user IDs to current email addresses through an authenticated service-to-service read of user-service. Retry when the lookup is temporarily unavailable. Keep recipient addresses in user-service.

**Implementation**

1. Add a narrow internal lookup that returns the email address for a recipient ID. Require a notification-service credential and keep the route outside the public gateway.
2. Resolve addresses before sending. Treat a temporary lookup failure as retryable. Record a missing or unusable address without calling the provider.
3. Implement one real email provider adapter behind the existing sender port. Select the provider and deployment configuration during implementation, and require provider deduplication as specified in DPP-017.
4. Record an email as sent only after provider acceptance. Capture the provider message ID when available and keep provider credentials out of source and logs.

**Acceptance criteria**

- A notification event that contains only a user ID reaches the email address returned by user-service. The provider receives a valid address instead of a UUID.
- Public or unrelated callers cannot read recipient email addresses through the internal endpoint.
- Temporary lookup failures are retried, and missing addresses or provider failures are visible without producing a sent record.
- An integration check exercises the real adapter with a provider sandbox or test mail endpoint and confirms that success follows provider acceptance.

[Notification service review](../../notification-service/docs/private/codex-review/Review.md#p1-route-actual-email-delivery-through-a-provider)


### DPP-015 Notify the class roster when a session changes

- [x] Filed in Jira [DPP-12](https://rnair86.atlassian.net/browse/DPP-12)
- Services: `course-service`, `notification-service`
- Suggested labels: `bug`, `P1`
- Coordinate production rollout with DPP-014 and the notification delivery deduplication issue.

**Problem**\
RabbitMQ routes class session events to notification-service, but the service has no mapping for them. The course events also lack the recipient IDs needed for delivery.

**Agreed approach**\
For each scheduling, rescheduling, or cancellation event, include the IDs of active enrolled students and the assigned instructor at the time of the change. Retries use the same recorded audience.

**Implementation**

1. Read active enrollment IDs and the assigned instructor from the batch as part of the course-service operation. Capture a distinct list of recipient IDs alongside the session and batch IDs in each event. Include the session timing needed by the template and relevant previous and new timing for a reschedule.
2. Preserve the established routing keys and coordinate the payload rollout. Handle older payloads safely when they lack the roster.
3. Map all three class event types in notification-service and supply templates for them. Apply each recipient’s delivery preferences and use the email lookup from DPP-014.

**Acceptance criteria**

- Scheduling, rescheduling, and cancelling a session each produce an event addressed to active enrolled students and the assigned instructor. Withdrawn students are excluded.
- A roster change after the event is recorded does not alter the event’s audience on retry.
- Notification-service maps the actual course-service payloads and renders the correct message for each event. Each eligible recipient is considered once per event, and opt-outs are honored.
- An integration check covers the producer payload, RabbitMQ routing, and notification consumer for all three class changes.

[Notification service review](../../notification-service/docs/private/codex-review/Review.md#p1-map-class-events-to-recipients)


### DPP-020 Restrict invoice access to student owners and billing administrators

- [x] Filed in Jira [DPP-13](https://rnair86.atlassian.net/browse/DPP-13)
- Service: `payment-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
The invoice API verifies authentication but accepts caller-supplied student and invoice IDs without enforcing ownership or billing roles.

**Agreed approach**\
Students can view their own invoices. Administrators can look up any student’s invoices, create or cancel invoices, and record payments.

**Implementation**

1. Restrict invoice creation, cancellation, and payment recording endpoints to the `ADMIN` role at the REST boundary.
2. Allow student invoice reads only when the requested student ID matches the verified JWT subject. Allow administrators to query invoices for any student. Deny invoice access to instructors.
3. Reject unauthorized calls before invoking billing use cases. Keep automatic invoice creation through the enrollment event consumer working.

**Acceptance criteria**

- Students can list their own invoices and receive 403 for another student’s invoices or any billing mutation.
- Administrators can list invoices for any student, create and cancel invoices, and record payments.
- Instructors cannot read or change invoices. Unauthenticated calls receive 401.
- Unauthorized calls leave invoices and payments unchanged. Enrollment events still generate invoices through the internal consumer.

[Payment service review](../../payment-service/docs/private/codex-review/Review.md#p1-apply-role-and-ownership-checks-in-the-api)


### DPP-021 Generate at most one invoice per enrollment

- [x] Filed in Jira [DPP-14](https://rnair86.atlassian.net/browse/DPP-14)
- Service: `payment-service`
- Suggested labels: `bug`, `reliability`, `P1`

**Problem**\
Each enrollment event delivery creates a new invoice. The database allows multiple invoices to use the same enrollment ID, so replaying the event can bill a student twice.

**Agreed approach**\
Use the enrollment ID to deduplicate invoice generation. Report any existing duplicates and reconcile them manually before enforcing the uniqueness rule. Preserve invoice and payment history.

**Implementation**

1. Provide a read-only preflight report of duplicate enrollment IDs, the associated invoices, and payment activity. Review and reconcile each group before enabling the constraint. Retain the original invoice records, payments, and their relationship to the enrollment in the audit history.
2. Add a Flyway migration enforcing uniqueness for non-null enrollment IDs. Protect the cutover from concurrent writes and have the migration refuse unresolved duplicates. Standalone invoices with no enrollment ID remain supported.
3. Make the enrollment consumer’s create-if-absent operation atomic. Treat an existing invoice for the same enrollment as successful message processing without changing it or publishing another invoice-created event.
4. Handle an explicit request to create a duplicate enrollment-linked invoice with a billing conflict response.

**Acceptance criteria**

- The preflight identifies duplicate groups and their payment activity. The migration preserves reconciled billing history and refuses to proceed with unresolved duplicates.
- Repeated and concurrent enrollment events create one invoice and one logical invoice-created event. Replaying an enrollment whose invoice was cancelled does not create another invoice.
- A conflicting manual create is rejected. Multiple standalone invoices with no enrollment ID remain supported.

[Payment service review](../../payment-service/docs/private/codex-review/Review.md#p1-make-enrollment-created-invoice-generation-idempotent)


### DPP-022 Validate billing amounts and skip invoices for free enrollments

- [x] Filed in Jira [DPP-15](https://rnair86.atlassian.net/browse/DPP-15)
- Service: `payment-service`
- Suggested labels: `bug`, `P1`

**Problem**\
Payment recording accepts amounts that are zero, negative, or fractional cents. PostgreSQL can round a fractional-cent amount after the application has used it to calculate the balance. Enrollment at a zero course price creates a pending invoice that can receive payment reminders.

**Agreed approach**\
Require positive invoice and payment amounts in exact cents. A free enrollment stays in course history and creates no invoice.

**Implementation**

1. Validate amount, exact cent precision, and the database’s supported amount range before calculating a balance, changing status, or storing an invoice or payment. Normalize amounts that can be represented exactly in cents. Do not round fractional cents.
2. Acknowledge a zero-price enrollment event without creating an invoice or publishing an invoice-created event. Treat negative and fractional-cent course prices as invalid, not as free courses.
3. Enforce positive invoice and payment amounts in PostgreSQL. Report existing nonpositive records before enabling the constraints, preserve their billing history during reconciliation, and ensure legacy zero-value invoices do not generate reminders after rollout.

**Acceptance criteria**

- Manual invoice creation and payment recording reject zero, negative, fractional-cent, and out-of-range amounts without changing stored state. Amounts expressed with extra trailing zeroes are accepted if exact to the cent.
- Valid partial and full payments produce the expected balance and status. Overpayments still fail.
- A zero-price enrollment can be processed repeatedly without creating an invoice or billing event. Invalid nonzero prices are surfaced. Positive prices still create invoices, subject to DPP-021.
- The migration preflight surfaces existing invalid monetary values before constraints are enabled, and the rollout preserves historical billing records.

[Payment service review](../../payment-service/docs/private/codex-review/Review.md#p1-validate-monetary-values-before-comparing-and-storing-them)


### DPP-023 Serialize invoice cancellation with payment recording

- [x] Filed in Jira [DPP-16](https://rnair86.atlassian.net/browse/DPP-16)
- Service: `payment-service`
- Suggested labels: `bug`, `P1`

**Problem**\
Payment recording locks the invoice row. Cancellation can read an older state and later overwrite the status after a payment commits.

**Agreed approach**\
Use the same invoice lock for cancellation and payment recording. Only unpaid invoices are eligible for cancellation. Keep partially paid invoices open for a separate billing process.

**Implementation**

1. Load and lock the invoice in the cancellation transaction using the same repository operation as payment recording. Evaluate eligibility after obtaining the lock.
2. Retain the existing paid and cancelled status checks. Reject cancellation when any payment record exists, including when the invoice is pending or overdue.
3. Use a billing conflict response for a partially paid invoice and preserve its status and payment records. Keep refunds or other balance adjustments outside this issue.

**Acceptance criteria**

- An unpaid pending or overdue invoice can be cancelled. A partially or fully paid invoice cannot be cancelled.
- If cancellation commits first, a competing payment is rejected and no payment record is created. If the payment commits first, cancellation is rejected and the payment remains recorded.
- A rejected cancellation leaves invoice status and recorded payments unchanged. Missing invoices retain their current not-found response.
- PostgreSQL integration checks exercise both orderings of concurrent cancellation and payment.

[Payment service review](../../payment-service/docs/private/codex-review/Review.md#p1-serialize-cancellation-with-payment-recording)


### DPP-024 Move all payment events to the transactional outbox

- [x] Filed in Jira [DPP-17](https://rnair86.atlassian.net/browse/DPP-17)
- Service: `payment-service`
- Suggested labels: `reliability`, `bug`, `P1`
- Depends on: DPP-005 pilot results and the subsequent outbox design decision. Coordinate with DPP-021 for enrollment replay.

**Problem**\
Payment-service publishes events separately from the database writes they describe. A committed write can lose its event, and the reminder job can mark a reminder as sent before RabbitMQ accepts it.

**Agreed approach**\
After the user-service pilot, migrate invoice creation, payment receipts, due reminders, and overdue notices together in a single rollout.

**Implementation**

1. Apply the outbox design chosen after DPP-005. Record `payment.invoice.created`, `payment.received`, `payment.reminder.due`, and `payment.overdue` in the same transactions as their corresponding database changes.
2. Make the scheduled jobs claim each eligible reminder or overdue transition atomically. Store reminder bookkeeping and the event together so concurrent jobs cannot queue the same reminder twice, and only emit overdue events for invoices the job actually moved to overdue.
3. Publish through the relay with broker confirmation and retry. Preserve the existing routing keys, payloads, and event IDs across retries. Distinguish a queued reminder from confirmation of downstream delivery.
4. Switch every payment producer to the outbox in the same release, with verification for both request-driven and scheduled operations.

**Acceptance criteria**

- Each of the four event types has an outbox record only when the associated database change commits. Rolling back an operation leaves no event for the relay.
- A RabbitMQ outage does not lose committed events. Pending events survive a restart and are published after recovery with the original IDs.
- Concurrent scheduled runs queue one reminder per eligible invoice and emit an overdue event only for an invoice that actually changed status.
- Replayed enrollment delivery does not create a second invoice or a second invoice-created outbox record. No payment event producer still publishes directly after rollout.

[Payment service review](../../payment-service/docs/private/codex-review/Review.md#p1-persist-outbound-events-with-the-database-change)


### DPP-026 Enforce course management roles and enrollment ownership

- [x] Filed in Jira [DPP-18](https://rnair86.atlassian.net/browse/DPP-18)
- Service: `course-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
Course endpoints verify sign-in but lack role and ownership checks. Callers can change course data or act on enrollment IDs belonging to other students.

**Agreed approach**\
Students can enroll and withdraw themselves. Administrators can act for any student and manage courses, batches, and sessions.

**Implementation**

1. Require `ADMIN` for course, batch, and session mutations. Keep existing catalog, batch, and session read access for authenticated callers.
2. For student enrollment and enrollment history, require the target student to match the authenticated subject. For withdrawal, verify ownership against the enrollment record before making a change. Administrators can manage and view enrollments for any student.
3. Keep role enforcement at the REST boundary and verify that denied changes create no events or billing side effects.

**Acceptance criteria**

- Students can enroll, list, and withdraw their own enrollments. Requests targeting another student’s enrollment are denied.
- Administrators can manage enrollments for any student and can make course, batch, and session changes.
- Instructors retain authenticated course, batch, and session reads and cannot change enrollments or perform administrative course mutations.
- Denied calls do not change data or publish events. Unauthenticated calls receive 401.

[Course service review](../../course-service/docs/private/codex-review/Review.md#p1-apply-role-and-ownership-checks-in-the-api)


### DPP-027 Move all course events to the transactional outbox

- [x] Filed in Jira [DPP-19](https://rnair86.atlassian.net/browse/DPP-19)
- Service: `course-service`
- Suggested labels: `reliability`, `bug`, `P1`
- Depends on: DPP-005 pilot results and the subsequent outbox design decision. Complete DPP-021 before enabling enrollment event retries in a shared deployment. Coordinate the class payload rollout with DPP-015.

**Problem**\
Course events are handed to RabbitMQ before the local write commits. A committed enrollment can lose the event that starts billing, and downstream services can see a class or enrollment change that rolls back.

**Agreed approach**\
Move all six course events to a single outbox publishing path in one rollout after the user-service pilot.

**Implementation**

1. Apply the outbox design chosen after DPP-005. Record enrollment creation and withdrawal, batch creation, and session scheduling, rescheduling, and cancellation in the same transactions as their corresponding writes.
2. Relay committed events through RabbitMQ with confirmation and retry. Keep the existing routing keys and stable event IDs. Preserve the stored payload on retry, including the class roster snapshot when DPP-015 is present.
3. Cut over all six producers together. Verify enrollment invoice creation, class notification compatibility, and recovery across a broker outage.

**Acceptance criteria**

- Each of the six operations commits its business change and outbox row atomically. A forced rollback publishes no event.
- Events queued during a broker outage survive restart and are sent after recovery using their original IDs and payloads.
- Replayed enrollment creation does not cause duplicate billing. Retried class events retain their captured audience once DPP-015 is implemented.
- All six producers use the outbox after rollout.

[Course service review](../../course-service/docs/private/codex-review/Review.md#p1-persist-outbound-events-with-the-database-change)


### DPP-032 Enforce appointment roles and ownership

- [x] Filed in Jira [DPP-20](https://rnair86.atlassian.net/browse/DPP-20)
- Service: `appointment-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
The appointment API requires sign-in but trusts caller-provided filters and appointment IDs. Callers can access or change other users’ appointments without checking ownership.

**Agreed approach**\
Students can view, book, reschedule, and cancel their own appointments within the scheduling and status rules. Administrators manage all appointments. Instructors can view and complete their assigned lessons.

**Implementation**

1. Scope student and instructor lists to the verified JWT subject, including when a caller omits a filter. Check the stored student or instructor ID before applying an appointment mutation.
2. Require the student on a self-service booking to match the caller. Allow only administrators or the assigned instructor to complete an appointment.
3. Keep availability reads open to signed-in callers for booking. Limit changes to an instructor’s own availability or an administrator.
4. Reject unauthorized requests before changing state or publishing events.

**Acceptance criteria**

- Students can view, book, reschedule, and cancel their own appointments, and cannot do those actions for another student or mark any appointment complete.
- Instructors can view and complete assigned appointments and change their own availability. They cannot complete another instructor’s lesson or change another instructor’s availability.
- Administrators can list and manage appointments and availability across accounts. Denied requests leave state unchanged and create no event.

[Appointment service review](../../appointment-service/docs/private/codex-review/Review.md#p1-apply-role-and-ownership-checks-in-the-api)


### DPP-033 Prevent instructor double-booking in PostgreSQL

- [x] Filed in Jira [DPP-21](https://rnair86.atlassian.net/browse/DPP-21)
- Service: `appointment-service`
- Suggested labels: `bug`, `P1`

**Problem**\
Booking and rescheduling check for overlap before saving. Concurrent transactions can both see an open time and commit overlapping appointments.

**Agreed approach**\
Enforce the no-overlap rule in PostgreSQL for every insert and update. Check existing appointment data and database prerequisites before enabling the constraint.

**Implementation**

1. Report existing non-cancelled overlaps and invalid intervals before migration. Resolve affected records explicitly and verify `btree_gist` is provisioned or can be installed by the database migration role.
2. Add a GiST exclusion constraint combining instructor ID equality with overlap of the appointment’s timestamp range. Use a range inclusive at the start and exclusive at the end to allow adjacent lessons, and preserve the existing exclusion of cancelled appointments from overlap checks.
3. Translate a violation of this specific constraint into an appointment conflict. Roll back the rejected booking or reschedule and ensure it produces no notification event.
4. Cover simultaneous booking and rescheduling against PostgreSQL, including direct persistence checks for the constraint.

**Acceptance criteria**

- Concurrent writes cannot store overlapping non-cancelled appointments for the same instructor. A conflicting API request receives 409.
- Adjacent appointments, appointments for different instructors, and reuse of a cancelled appointment’s time remain possible when otherwise valid.
- The migration reports data or extension prerequisites that would block deployment. It does not silently rewrite existing appointments.
- A losing request leaves no appointment change or event behind.

[Appointment service review](../../appointment-service/docs/private/codex-review/Review.md#p1-prevent-concurrent-instructor-double-booking), [PostgreSQL range constraints](https://www.postgresql.org/docs/current/rangetypes.html#RANGETYPES-CONSTRAINT)


### DPP-037 Move all appointment events to the transactional outbox

- [x] Filed in Jira [DPP-22](https://rnair86.atlassian.net/browse/DPP-22)
- Service: `appointment-service`
- Suggested labels: `reliability`, `bug`, `P1`
- Depends on: DPP-005 pilot results and the subsequent outbox design decision. Coordinate reminder handling with DPP-035 and state transitions with DPP-036.

**Problem**\
Appointment changes publish to RabbitMQ separately from their database writes. The reminder job can mark a lesson as notified even if the broker never accepts the event.

**Agreed approach**\
Move booking, rescheduling, cancellation, and reminder events to the outbox in one rollout. Verify the scheduled job and all three appointment changes as part of the same rollout.

**Implementation**

1. Apply the outbox design chosen after DPP-005. Save `appointment.created`, `appointment.rescheduled`, and `appointment.cancelled` atomically with the corresponding successful state changes.
2. Save `appointment.reminder.due` and its reminder bookkeeping in one transaction. Claim eligible reminders for the current schedule so concurrent jobs and stale reads cannot queue duplicate or obsolete reminders. Distinguish a queued reminder from confirmation of downstream delivery.
3. Publish committed rows with RabbitMQ confirmation and retry. Preserve the original event IDs, routing keys, and payloads. Ensure obsolete reminders are skipped before delivery.
4. Switch all four producers in one release and verify their behavior with PostgreSQL and RabbitMQ.

**Acceptance criteria**

- Each of the four operations commits its state or bookkeeping and its outbox record together. A rollback leaves no event to publish.
- During a broker outage, committed outbox rows survive a restart and are relayed after recovery with their original event IDs.
- Concurrent reminder runs queue only one reminder for the current schedule. A reminder for a moved, cancelled, or already-started lesson does not get sent as current.
- All four producers publish through the outbox after rollout, and booking, rescheduling, cancellation, and scheduled reminders are each covered by integration checks.

[Appointment service review](../../appointment-service/docs/private/codex-review/Review.md#p1-persist-outbound-events-with-the-database-change)


### DPP-039 Enforce test scheduling, schedule ownership, and result permissions

- [x] Filed in Jira [DPP-23](https://rnair86.atlassian.net/browse/DPP-23)
- Service: `test-service`
- Suggested labels: `security`, `bug`, `P1`

**Problem**\
Signed-in callers can supply student or test IDs without ownership checks. The result endpoint does not verify that the caller is an administrator or assigned to the test.

**Agreed approach**\
Students can view their own test schedules. Administrators manage scheduling and can record a result for any test. Instructors can record results only for tests assigned to them.

**Implementation**

1. Require `ADMIN` for test scheduling, rescheduling, and cancellation. Allow administrators to view any student’s test history and scope student reads to the verified JWT subject.
2. At the result endpoint, allow administrators and instructors whose identity matches the test’s recorded examiner or instructor ID. An unassigned test requires an administrator to record the result.
3. Check the current assignment before mutating the result. Keep the authorization rule and the result’s domain validation separate and deny unauthorized requests before persistence or event publication.

**Acceptance criteria**

- Students can access only their own schedules and cannot change a test or record a result.
- Administrators can read schedules, schedule, reschedule, cancel, and record results subject to lifecycle rules.
- Instructors may record a result for an assigned test only. Attempts on tests assigned to someone else or unassigned tests are denied.
- Denied requests leave stored schedules and results unchanged and produce no events. Unauthenticated calls receive 401.

[Test service review](../../test-service/docs/private/codex-review/Review.md#p1-apply-role-and-ownership-checks-in-the-api)


### DPP-043 Move all test events to the transactional outbox

- [x] Filed in Jira [DPP-24](https://rnair86.atlassian.net/browse/DPP-24)
- Service: `test-service`
- Suggested labels: `reliability`, `bug`, `P1`
- Depends on: DPP-005 pilot results and the subsequent outbox design decision. Coordinate with DPP-040, DPP-041, and DPP-042.

**Problem**\
Test changes and reminder bookkeeping commit separately from publishing their events to RabbitMQ. A committed write can lose its event, and a rolled-back change can appear to consumers.

**Agreed approach**\
Move scheduling, rescheduling, cancellation, final result publication, and reminders to the outbox in one rollout.

**Implementation**

1. Apply the outbox design chosen after DPP-005. Record `test.scheduled`, `test.rescheduled`, `test.cancelled`, and `test.result.published` in the same transaction as each successful test mutation.
2. Atomically claim an eligible reminder for the current schedule and save its bookkeeping and `test.reminder.due` outbox record together. Preserve the reminder eligibility rule in DPP-040 and distinguish queued reminders from confirmed delivery.
3. Relay committed events through RabbitMQ with broker confirmation and retry. Preserve the original routing keys, payloads, and event IDs. Skip obsolete reminders before delivery.
4. Switch all five producers in one release. Verify the REST changes and scheduled reminders against PostgreSQL and RabbitMQ.

**Acceptance criteria**

- Each of the five operations commits its state or reminder bookkeeping and its outbox record together. Failed or rolled-back operations publish nothing.
- Pending rows survive a RabbitMQ outage and service restart, and are relayed after recovery with their original IDs and payloads.
- Competing test mutations produce events only for valid transitions. Concurrent reminder runs queue one reminder for the current schedule, and obsolete reminders are skipped.
- All five producers use the outbox after rollout, with integration coverage for the four test changes and the scheduled job.

[Test service review](../../test-service/docs/private/codex-review/Review.md#p1-persist-outbound-events-with-the-database-change)

## P2

### DPP-004 Preserve the guardian contact requirement on student profile updates

- [x] Filed in Jira [DPP-25](https://rnair86.atlassian.net/browse/DPP-25)
- Service: `user-service`
- Suggested labels: `bug`, `P2`

**Problem**\
Student registration requires a nonblank guardian contact for minors. The profile update path can save a minor’s profile with the contact blank or missing.

**Agreed approach**\
Apply the registration rule to the resulting profile on every update. A minor whose stored profile already lacks a guardian contact must supply one before any update can be saved.

**Implementation**

1. Reuse the same minor and guardian contact validation in registration and profile updates. Evaluate the resulting profile using its date of birth.
2. Validate the resulting profile before persisting changes and return the existing domain validation error for a missing or blank contact.
3. Enforce the rule for both administrator and self-service updates described in DPP-002.

**Acceptance criteria**

- A minor can save changes when the resulting profile has a nonblank guardian contact.
- Missing, empty, and whitespace-only contacts fail validation when they would be saved for a minor.
- A minor whose legacy profile lacks a contact cannot save an unrelated change without supplying a contact. A rejected update leaves the stored profile intact.
- Adults can still save profiles without a guardian contact. Existing registration behavior is preserved.

[User service review](../../user-service/docs/private/codex-review/Review.md#p2-preserve-the-guardian-contact-requirement-on-updates)


### DPP-010 Defer notifications during quiet hours in the school time zone

- [x] Filed in Jira [DPP-26](https://rnair86.atlassian.net/browse/DPP-26), [DPP-47](https://rnair86.atlassian.net/browse/DPP-47)
- Services: `notification-preference-service`, `notification-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-009 for preference event delivery and DPP-016 for preference update ordering and DPP-017 for delivery deduplication.

**Problem**\
The preference API stores quiet hours but the preference events and delivery cache omit them, so notifications ignore the saved window.

**Agreed approach**\
Use one named school time zone supplied through deployment configuration. Defer notifications during quiet hours and recheck current preferences and relevance before sending.

**Implementation**

1. Configure and validate an IANA time zone for the school. Evaluate windows in that zone, including windows spanning midnight and daylight-saving transitions.
2. Carry quiet-hours start and end in preference updates and persist them in the notification cache. Make the change compatible with older events and synchronize existing saved quiet hours so they take effect without the user editing them again.
3. Persist deferred notifications with their source event identity and earliest send time. After the window, recheck whether the preference still allows delivery, whether quiet hours have changed, and whether the notification is still relevant. A reminder for a class, lesson, or test that already started must expire without sending.
4. Keep a single delivery record per source event, recipient, and channel across retries and deferral. Record why a deferred notification expired or was suppressed.

**Acceptance criteria**

- A notification outside quiet hours can send immediately. A notification inside quiet hours stays pending until the window ends in the configured school time zone.
- Same-day and overnight windows behave correctly at their boundaries and across daylight-saving changes.
- Pending notifications survive a restart. On release, updates to preferences or quiet hours are honored, and stale reminders are skipped.
- Existing saved quiet hours reach the delivery cache during rollout. Duplicate event delivery cannot cause duplicate sends.

[Notification preference service review](../../notification-preference-service/docs/private/codex-review/Review.md#p2-carry-quiet-hours-through-to-delivery)


### DPP-011 Make notification preference writes atomic

- [x] Filed in Jira [DPP-27](https://rnair86.atlassian.net/browse/DPP-27)
- Service: `notification-preference-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-007 for the seed and explicit-write race and with DPP-009 for event persistence.

**Problem**\
The repository checks for a preference before inserting. Concurrent first writes can both see a missing row, and one can fail on the composite primary key. A toggle separately reads quiet hours before rewriting the full preference, so a concurrent edit can be lost.

**Agreed approach**\
Both valid requests can succeed. The later committed write wins for fields that both requests change. A toggle changes only the enabled flag and preserves quiet hours.

**Implementation**

1. Use a PostgreSQL insert-or-update keyed by user, event type, and channel for explicit preference writes. Keep registration seeding insert-only as planned in DPP-007.
2. Make the toggle update only the enabled flag on conflict. Return the persisted preference from the write and use it to build the response and event.
3. Keep bulk edits transactional. Acquire row locks in a consistent key order for overlapping batches while preserving existing handling of multiple entries for the same key.
4. Test competing first writes, toggles racing with quiet-hours edits, and registration seeding racing with explicit writes against PostgreSQL.

**Acceptance criteria**

- Concurrent explicit writes to a new preference both succeed without a uniqueness error and leave one row.
- For overlapping fields, the later committed explicit write determines the final value. A toggle that lands after a quiet-hours edit leaves the edited quiet hours intact.
- Concurrent bulk edits with overlapping keys complete without an order-dependent deadlock.
- When explicit first write and seeding race, the saved preference reflects the explicit choice and both operations succeed.

[Notification preference service review](../../notification-preference-service/docs/private/codex-review/Review.md#p2-make-simultaneous-first-writes-an-atomic-upsert)


### DPP-016 Apply preference updates only when their revision advances

- [x] Filed in Jira [DPP-28](https://rnair86.atlassian.net/browse/DPP-28)
- Services: `notification-preference-service`, `notification-service`
- Suggested labels: `bug`, `reliability`, `P2`
- Coordinate with DPP-009, DPP-010, and DPP-011.

**Problem**\
The notification cache applies updates in arrival order. Replaying an old enable event after a newer opt-out can turn notifications back on.

**Agreed approach**\
Store an increasing revision per preference key. Apply an incoming update only when its revision is greater than the cached revision.

**Implementation**

1. Add a revision to the preference and cache tables. Advance it atomically with each explicit preference write and put the resulting revision and preference state into its event in the same transaction.
2. Apply incoming events through a single conditional insert or update keyed by user, event type, and channel. Ignore duplicate and older revisions.
3. Coordinate the producer and consumer rollout. Initialize existing cache state from authoritative preference records and prevent legacy events without revisions from overwriting revisioned entries. Include quiet hours in the revisioned state when DPP-010 ships.

**Acceptance criteria**

- If revision 2 disables delivery and arrives before revision 1, revision 1 cannot re-enable it. Replay of revision 2 leaves the cache unchanged.
- Concurrent writes to one preference produce distinct, increasing revisions. Their events reflect the state stored by each write.
- Out-of-order and concurrent consumer deliveries leave the highest accepted revision and its associated state in the cache.
- After rollout, existing opt-outs remain in effect and a legacy event cannot overwrite a revisioned value.

[Notification service review](../../notification-service/docs/private/codex-review/Review.md#p2-prevent-stale-updates-from-replacing-newer-preferences)


### DPP-017 Claim each notification before sending and deduplicate provider retries

- [x] Filed in Jira [DPP-29](https://rnair86.atlassian.net/browse/DPP-29)
- Service: `notification-service`
- Suggested labels: `bug`, `reliability`, `P2`
- Required before enabling real email sends from DPP-014.

**Problem**\
Workers check the delivery log, send the email, and then insert the log row. Parallel workers can both send, and a crash after provider acceptance leaves no local record of the send.

**Agreed approach**\
Persist a delivery record before sending. Require an email provider that recognizes repeat requests made with the same provider key.

**Implementation**

1. Claim each delivery atomically using the existing unique combination of source event, recipient, and channel. Persist a stable provider key before the first attempt, coordinate concurrent workers, and make abandoned claims recoverable.
2. Reuse the same key and provider request on every retry after an uncertain send. Record the accepted outcome and provider message ID when available.
3. Confirm that the selected provider’s deduplication window covers automatic retries after an uncertain send. If the window expires while acceptance is still unknown, record the uncertain outcome for investigation without automatically submitting a new send.
4. Use the same delivery record for quiet-hours deferral and retries. Keep completed deliveries from being claimed again.

**Acceptance criteria**

- Concurrent processing of the same event for one recipient and channel creates one delivery record and does not submit parallel sends.
- After provider acceptance followed by a simulated worker crash, recovery resubmits the same provider key and the provider accepts only one delivery.
- A completed delivery is not sent again on event replay. Recovery after the deduplication window records uncertainty without sending another email.
- Provider integration checks confirm the selected provider’s retry and deduplication behavior before real delivery is enabled.

[Notification service review](../../notification-service/docs/private/codex-review/Review.md#p2-make-delivery-deduplication-safe-before-enabling-providers)


### DPP-018 Retry temporary notification failures and report missing templates

- [x] Filed in Jira [DPP-30](https://rnair86.atlassian.net/browse/DPP-30)
- Service: `notification-service`
- Suggested labels: `bug`, `reliability`, `P2`
- Coordinate with DPP-014 for provider and lookup errors and DPP-017 for claims and retry deduplication.

**Problem**\
A missing template silently stops delivery. When the sender reports a temporary failure, the application records a failed row and then treats that row as a reason to skip all future attempts.

**Agreed approach**\
Retry temporary failures automatically with bounded backoff. Record missing templates as configuration failures that need attention.

**Implementation**

1. Use the persistent delivery record to distinguish a retry scheduled from a final failure or successful send. Track attempts and the earliest next attempt time.
2. Retry temporary provider and recipient lookup failures. Bound retries by attempts and elapsed time. Respect reminder relevance and the provider deduplication window from DPP-017 where acceptance is uncertain.
3. Record a missing template as a final configuration failure and surface the affected event type and channel for troubleshooting. Record a final outcome for permanent errors or exhausted retries and avoid logging recipient addresses or provider secrets.

**Acceptance criteria**

- A temporary failure schedules another attempt with backoff. Recovery can complete the same delivery record without a duplicate send.
- Repeated temporary failures eventually reach a visible final outcome. Attempts cannot continue after the retry limit or after a reminder becomes stale.
- An absent template creates a visible configuration failure and makes no provider call or automatic retry.
- Concurrent deliveries and restart preserve the retry schedule and never retry a terminal delivery.

[Notification service review](../../notification-service/docs/private/codex-review/Review.md#p2-surface-missing-templates-and-retryable-delivery-failures)


### DPP-028 Require an active course and scheduled batch for enrollment

- [x] Filed in Jira [DPP-31](https://rnair86.atlassian.net/browse/DPP-31)
- Service: `course-service`
- Suggested labels: `bug`, `P2`

**Problem**\
Enrollment checks batch capacity and duplicate enrollment but ignores whether the course is active or the batch still accepts new students.

**Agreed approach**\
Accept enrollment only for an active course whose batch is `SCHEDULED`. Reject enrollment in an `IN_PROGRESS`, `COMPLETED`, or `CANCELLED` batch.

**Implementation**

1. Check the course’s active flag and the batch’s status in the enrollment transaction before inserting the enrollment. Use the existing batch lock and coordinate the active-course check with deactivation so concurrent changes cannot bypass the rule.
2. Return a domain conflict for an inactive course or an ineligible batch. Keep the existing missing-record, capacity, and duplicate-enrollment checks.
3. Exercise the same rule for student and administrator requests. Publish or queue enrollment events only for successful enrollment.

**Acceptance criteria**

- A student can enroll in an active course’s scheduled batch when capacity is available and they are not already enrolled.
- An inactive course is rejected even when its batch is scheduled. In-progress, completed, and cancelled batches are rejected even when the course is active.
- A rejected enrollment leaves no persisted enrollment, enrollment event, or downstream invoice. Existing capacity and duplicate protections still work.

[Course service review](../../course-service/docs/private/codex-review/Review.md#p2-enforce-course-and-batch-eligibility-on-enrollment)


### DPP-029 Scope session reschedule and cancellation to the parent batch

- [x] Filed in Jira [DPP-32](https://rnair86.atlassian.net/browse/DPP-32)
- Service: `course-service`
- Suggested labels: `bug`, `P2`

**Problem**\
The nested reschedule and cancel routes accept a batch ID and session ID, but they pass only the session ID to the use case. A request naming the wrong batch can still change the session.

**Agreed approach**\
Treat the batch and session IDs as a single lookup. Return the same 404 response for an unknown session and for a session that belongs to a different batch.

**Implementation**

1. Pass both IDs from the reschedule and cancel routes into their use cases.
2. Resolve the session by batch and session ID together before performing the mutation. Use the existing session-not-found response when the pair has no match.
3. Keep existing routes and successful responses. Cover matching IDs, mismatched IDs, and unknown sessions for both operations.

**Acceptance criteria**

- Reschedule and cancel requests with a matching batch and session ID still succeed when otherwise valid.
- A session that belongs to another batch returns the same 404 response as an unknown session.
- A mismatched or unknown pair leaves the session unchanged and produces no session event or outbox entry.

[Course service review](../../course-service/docs/private/codex-review/Review.md#p2-scope-session-mutations-to-their-parent-batch)


### DPP-030 Validate course session dates, times, and state changes

- [x] Filed in Jira [DPP-33](https://rnair86.atlassian.net/browse/DPP-33)
- Service: `course-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-029 for reschedule and cancellation lookups.

**Problem**\
The service accepts dates outside the parent batch and sessions whose end time is at or before the start. A cancelled session can also be rescheduled and emit a misleading event.

**Agreed approach**\
Require session dates to fall within the parent batch dates, inclusive, for administrators too. A session outside that range requires a separate correction or extension of the batch dates first.

**Implementation**

1. Validate that the session date falls within the batch’s stored date range and that the end time is later than the start on both scheduling and rescheduling.
2. Limit rescheduling and cancellation to planned sessions. Check the current status in the mutation transaction and reject a transition if another request has already changed the state.
3. Return a validation error for invalid dates or time ranges and a conflict for invalid state changes. Save and publish events only for valid changes.

**Acceptance criteria**

- Sessions on either batch boundary date are accepted when otherwise valid. Dates before or after the batch range are rejected for both creation and rescheduling, including administrator requests.
- An end time equal to or earlier than the start time is rejected.
- A held or cancelled session cannot be rescheduled or cancelled. A valid planned session can be rescheduled or cancelled.
- Invalid requests do not change a session or publish an event. Concurrent rescheduling and cancellation cannot publish a reschedule for a session that is already cancelled.

[Course service review](../../course-service/docs/private/codex-review/Review.md#p2-validate-session-dates-intervals-and-status)


### DPP-034 Require instructor availability for booking and rescheduling

- [x] Filed in Jira [DPP-34](https://rnair86.atlassian.net/browse/DPP-34)
- Service: `appointment-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-010 for the configured school time zone and DPP-033 for overlap handling.

**Problem**\
Booking and rescheduling check existing appointments but ignore recurring availability. They also accept an appointment whose end time is at or before its start.

**Agreed approach**\
Evaluate availability in the configured school time zone. Require the full appointment interval to fit within recorded availability. An instructor with no availability set is unavailable for booking.

**Implementation**

1. Validate that the requested end instant is strictly after the start instant before checking availability or saving. Validate the time range when defining availability as well.
2. Evaluate the requested interval against the instructor’s recorded days and hours in the named school time zone. Require continuous availability for the full interval and account for daylight-saving changes.
3. Use the same validation for booking and rescheduling, including administrative requests. Keep the appointment overlap rule and return an actionable error when the requested interval is unavailable.
4. Document the rollout requirement to record instructors’ hours before accepting bookings or reschedules. Existing appointments remain visible.

**Acceptance criteria**

- A valid interval fully covered by recorded availability is accepted if it has no booking conflict. An interval that falls outside coverage or crosses a gap is rejected.
- Booking and rescheduling both reject an instructor with no availability set. These rejections leave existing data and events unchanged.
- A zero-length or inverted booking or availability interval is rejected. Tests cover availability boundaries and a daylight-saving transition in the school time zone.
- Availability is enforced for administrators and student self-service bookings.

[Appointment service review](../../appointment-service/docs/private/codex-review/Review.md#p2-respect-instructor-availability-and-validate-the-time-range)


### DPP-035 Send appointment reminders for the current start time

- [x] Filed in Jira [DPP-35](https://rnair86.atlassian.net/browse/DPP-35)
- Service: `appointment-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-037 for the appointment outbox and DPP-010 for deferred delivery.

**Problem**\
The reminder query covers only confirmed appointments and lacks a lower time bound. A rescheduled appointment is skipped, and a past appointment can qualify. Rescheduling also retains the old reminder timestamp.

**Agreed approach**\
Give a moved lesson a fresh reminder for its new start time, even if a reminder went out previously. Keep the existing 24-hour window.

**Implementation**

1. Select confirmed and rescheduled appointments whose starts are strictly after the current time and at most 24 hours ahead. Exclude terminal appointments and appointments already queued or reminded for their current start.
2. Clear prior reminder bookkeeping in the same write when rescheduling changes the start instant. Preserve it when the start instant is unchanged.
3. Make reminder bookkeeping specific to the selected schedule so an older job cannot mark a newer start as already reminded. Carry the appointment ID and scheduled start through delivery so a deferred notification for an obsolete time can be skipped.

**Acceptance criteria**

- Confirmed and rescheduled lessons in the next 24 hours qualify if they have no reminder for their current schedule. Past, cancelled, completed, or out-of-window lessons are skipped.
- Moving a lesson with an existing reminder makes it eligible for a new reminder when its new start enters the window. Changing only its end time leaves eligibility unchanged.
- Repeated job runs do not create multiple reminders for the same schedule. A stale job cannot suppress reminders for a newer schedule.
- A deferred reminder for an appointment that was moved again or has already started is skipped.

[Appointment service review](../../appointment-service/docs/private/codex-review/Review.md#p2-select-upcoming-rescheduled-appointments-for-reminders)


### DPP-036 Enforce valid appointment status transitions

- [x] Filed in Jira [DPP-36](https://rnair86.atlassian.net/browse/DPP-36)
- Service: `appointment-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-032 for role and ownership checks and DPP-035 for reminder resets.

**Problem**\
Rescheduling can change completed or cancelled appointments. The completion operation can return success for an unknown appointment or apply an invalid transition.

**Agreed approach**\
An assigned instructor or administrator may complete a confirmed or rescheduled lesson at or after its scheduled end.

**Implementation**

1. Allow reschedule, cancellation, and completion only from confirmed or rescheduled state. Treat cancelled, completed, and no-show appointments as terminal.
2. Check the current status and, for completion, the current scheduled end in the same transaction as the change. Serialize competing transitions or apply a conditional write so a stale request cannot overwrite a newer status or schedule.
3. Return 404 for an unknown appointment and a conflict for an invalid transition or premature completion. Publish existing events only for committed valid transitions.

**Acceptance criteria**

- An authorized caller can complete a confirmed or rescheduled lesson at or after its scheduled end. A request immediately before the end is rejected.
- An unknown appointment returns 404. A cancelled, completed, or no-show appointment cannot be modified through these transitions.
- Concurrent reschedule, cancel, and complete requests are evaluated against the current state and scheduled end. A losing request cannot overwrite a terminal transition or produce an event.
- Valid rescheduling and cancellation still work for an active appointment under the role and scheduling rules.

[Appointment service review](../../appointment-service/docs/private/codex-review/Review.md#p2-enforce-appointment-status-transitions)


### DPP-040 Send test reminders for the current start time

- [x] Filed in Jira [DPP-37](https://rnair86.atlassian.net/browse/DPP-37)
- Service: `test-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-010 for deferred delivery and DPP-043 for the test-service outbox.

**Problem**\
The reminder query excludes rescheduled tests and can select past tests. Rescheduling also retains the old reminder timestamp.

**Agreed approach**\
Reset reminder eligibility when the test’s start changes. Send a fresh reminder for the updated start within the existing 24-hour window.

**Implementation**

1. Select scheduled and rescheduled tests with a start strictly after the current time and at most 24 hours ahead. Exclude cancelled or completed tests and tests already queued or reminded for the current schedule.
2. Reset reminder bookkeeping atomically when the start changes. Keep it unchanged if the start instant stays the same.
3. Bind the reminder claim to the selected schedule. Carry the test ID and scheduled start through delivery so deferred reminders can be checked against the current test before sending.

**Acceptance criteria**

- A scheduled or rescheduled test in the upcoming 24-hour window qualifies if its current schedule has no reminder. Past, out-of-window, cancelled, and completed tests are skipped.
- Moving a previously reminded test makes the new start eligible for a reminder. Saving the same start does not reset eligibility.
- Repeated runs do not queue another reminder for the same schedule. A stale job cannot mark a later schedule as reminded.
- A deferred reminder for a test that moved again or already started is skipped.

[Test service review](../../test-service/docs/private/codex-review/Review.md#p2-select-upcoming-rescheduled-tests-for-reminders)


### DPP-041 Serialize test status and result updates with a row lock

- [x] Filed in Jira [DPP-38](https://rnair86.atlassian.net/browse/DPP-38)
- Service: `test-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-039 for result authorization and DPP-040 for reminder resets.

**Problem**\
Test mutations read state and later update the row by ID. Two callers can both pass the initial check, overwrite a result or status, or publish contradictory events.

**Agreed approach**\
Rescheduling, cancellation, and result recording acquire the same database row lock and evaluate the latest test state before saving.

**Implementation**

1. Acquire the test row lock before reading state for each mutation, and hold it until commit. Apply existing transition rules and verify any instructor assignment against the locked row before recording a result.
2. Save the transition and corresponding event or outbox entry only after authorization and state validation succeed. Keep the missing-test response and existing transition rules, including the currently tested ability to reschedule a cancelled test.
3. Exercise competing operations against PostgreSQL using separate transactions so tests distinguish a stale read from a real state transition.

**Acceptance criteria**

- Two concurrent result submissions cannot both complete the same test or overwrite the accepted result.
- If cancellation commits first, a competing result is rejected. If a result commits first, a competing cancellation is rejected. Only the accepted transition creates its event.
- Rescheduling uses the same lock. It cannot overwrite a completed result, and reminder bookkeeping reflects the final accepted schedule.
- Unknown tests still return the existing not-found response, and other existing transition rules are preserved.

[Test service review](../../test-service/docs/private/codex-review/Review.md#p2-make-test-state-transitions-atomic)


### DPP-042 Accept only final results when completing a test

- [x] Filed in Jira [DPP-39](https://rnair86.atlassian.net/browse/DPP-39)
- Service: `test-service`
- Suggested labels: `bug`, `P2`
- Coordinate with DPP-039 for authorization and DPP-041 for result locking.

**Problem**\
The result endpoint accepts `PENDING`, but result persistence always changes the test to completed. A pending submission therefore blocks a later final result.

**Agreed approach**\
Accept only `PASS` or `FAIL` on the result endpoint. Reject `PENDING` and leave the test open. Report existing completed tests with pending results for review.

**Implementation**

1. Validate the result before saving, changing status, or publishing an event. Return a clear validation response for `PENDING` and retain existing behavior for authorized final results.
2. Keep existing read compatibility for any persisted pending result. Provide a read-only preflight report for completed tests with pending results and leave those records for explicit review.
3. Document the accepted result values and verify the endpoint and application operation both enforce the rule.

**Acceptance criteria**

- A `PENDING` submission is rejected without changing the test, its reminder eligibility, or its result, and produces no result event.
- A subsequent authorized `PASS` or `FAIL` submission can complete that open test and produces one logical result event.
- The preflight report identifies existing completed tests with pending results without automatically modifying them.

[Test service review](../../test-service/docs/private/codex-review/Review.md#p2-keep-pending-results-out-of-the-completed-state)

## P3

### DPP-006 Move user-service framework wiring into adapters

- [x] Filed in Jira [DPP-40](https://rnair86.atlassian.net/browse/DPP-40)
- Service: `user-service`
- Suggested labels: `refactor`, `P3`
- Depends on: DPP-005

**Problem**\
User-service application classes import Jakarta CDI and transaction annotations. The application startup observer also imports Quarkus runtime and logging APIs. The project requires framework-independent core and application layers.

**Agreed approach**\
Finish the user-service outbox pilot first. Move framework wiring into adapters in a separate refactor that preserves the use cases and the pilot’s transaction guarantees.

**Implementation**

1. Construct plain Kotlin use cases from CDI wiring outside the application layer. Move the Quarkus startup observer and logging to an infrastructure adapter that calls framework-independent bootstrap logic.
2. Manage transactions at the adapter boundaries. Preserve the single database transaction that covers each account write and its outbox insert.
3. Verify that REST operations and startup still use the same use cases and that existing unit tests can construct application logic directly.

**Acceptance criteria**

- User-service core and application packages have no imports from Quarkus or Jakarta frameworks.
- The application unit tests run without a Quarkus runtime. REST and startup paths continue to pass their integration checks.
- The outbox rollback and delivery checks from DPP-005 continue to pass after transactions move into adapters.
- Bootstrap remains idempotent and keeps the deployment-secret behavior from DPP-001.

[User service review](../../user-service/docs/private/codex-review/Review.md#p3-keep-application-logic-framework-independent)

### DPP-012 Move preference-service framework wiring into adapters

- [x] Filed in Jira [DPP-41](https://rnair86.atlassian.net/browse/DPP-41)
- Service: `notification-preference-service`
- Suggested labels: `refactor`, `P3`
- Depends on: DPP-009

**Problem**\
Preference use cases import Jakarta CDI and transaction annotations, which conflicts with the requirement for framework-independent core and application code.

**Agreed approach**\
Complete the preference outbox first. Move CDI and transaction handling to adapters in a separate refactor, preserving the behavior verified for the outbox.

**Implementation**

1. Construct the plain Kotlin use cases through CDI wiring outside the application layer.
2. Apply transactions in adapters for bulk preference edits, toggles, and registration seeding. Preserve one transaction for each write operation and its corresponding outbox rows.
3. Run the use case unit tests and verify that REST and RabbitMQ entry points still call the correct application code.

**Acceptance criteria**

- Core and application packages have no Quarkus or Jakarta framework imports. Unit tests can construct use cases without a Quarkus runtime.
- Owner-only REST access and insert-only default seeding continue to work.
- Outbox rollback and delivery checks from DPP-009 still pass after moving the transaction boundaries.

[Notification preference service review](../../notification-preference-service/docs/private/codex-review/Review.md#p3-keep-application-logic-framework-independent)

### DPP-019 Move notification-service framework wiring into adapters

- [x] Filed in Jira [DPP-42](https://rnair86.atlassian.net/browse/DPP-42)
- Service: `notification-service`
- Suggested labels: `refactor`, `P3`
- Depends on: DPP-010, DPP-017, and DPP-018

**Problem**\
Notification use cases import CDI and transaction annotations. Framework wiring belongs outside the application layer, and delivery relies on clear boundaries between database writes and the provider call.

**Agreed approach**\
Fix and test delivery claims, retries, and quiet-hours deferral first. Move framework wiring into adapters in a separate refactor that preserves the tested behavior.

**Implementation**

1. Move CDI construction for the plain Kotlin use cases into adapter wiring. Keep injection and framework annotations outside core and application packages.
2. Move transaction handling to adapters for delivery state changes, preference cache updates, and template writes. Preserve the committed claim before sending and the separate outcome write. Keep provider calls outside database transactions.
3. Run the existing delivery, deferral, retry, cache, and REST checks against the new boundaries.

**Acceptance criteria**

- Core and application packages are free of framework imports. Application unit tests can construct and exercise the use cases without a Quarkus runtime.
- The claim still commits before the provider call and the outcome commits separately. Recovery preserves the same provider key.
- Claims, retries, quiet-hours deferral, cache updates, and template writes exhibit the same behavior before and after the refactor.

[Notification service review](../../notification-service/docs/private/codex-review/Review.md#p3-keep-application-logic-framework-independent)

### DPP-025 Move payment-service framework wiring into adapters

- [x] Filed in Jira [DPP-43](https://rnair86.atlassian.net/browse/DPP-43)
- Service: `payment-service`
- Suggested labels: `refactor`, `P3`
- Depends on: DPP-024

**Problem**\
Payment use cases import CDI and transaction annotations. The project requires framework-independent core and application layers.

**Agreed approach**\
Complete and verify the payment outbox rollout first. Move the framework wiring into adapters in a separate refactor that preserves the verified transaction behavior.

**Implementation**

1. Construct plain Kotlin payment use cases through CDI wiring outside the application layer.
2. Put transaction boundaries in adapters for invoice creation and cancellation, enrollment consumption, payment recording, and scheduled billing operations. Preserve atomic commits for business changes and outbox entries and the shared invoice lock for cancellation and payment.
3. Verify REST endpoints, the enrollment listener, and scheduled jobs continue to call the same application operations.

**Acceptance criteria**

- Payment core and application packages have no Quarkus or Jakarta framework imports. Application unit tests can construct use cases without a Quarkus runtime.
- Invoice generation and replay handling, payment recording and cancellation, and scheduled billing retain their confirmed behavior.
- The DPP-024 commit, rollback, restart, and relay checks still pass after transaction boundaries move.

[Payment service review](../../payment-service/docs/private/codex-review/Review.md#p3-keep-application-logic-framework-independent)

### DPP-031 Move course-service framework wiring into adapters

- [x] Filed in Jira [DPP-44](https://rnair86.atlassian.net/browse/DPP-44)
- Service: `course-service`
- Suggested labels: `refactor`, `P3`
- Depends on: DPP-027

**Problem**\
Course use cases import CDI and transaction annotations. The project requires framework-independent core and application logic.

**Agreed approach**\
Complete and verify the course outbox rollout first. Move framework wiring into adapters in a separate refactor, preserving the tested transactions for course, batch, enrollment, and session writes.

**Implementation**

1. Construct plain Kotlin course use cases from CDI wiring outside the application layer.
2. Move transaction handling to adapters. Preserve enrollment locking and eligibility checks, batch-scoped session mutations, and atomic commits for business changes and outbox entries.
3. Verify that REST routes still use the same application operations and that Kotlin unit tests can construct them directly.

**Acceptance criteria**

- Course core and application packages have no Quarkus or Jakarta framework imports. Unit tests run without a Quarkus runtime.
- Course, batch, enrollment, and session REST operations preserve the agreed authorization and domain behavior.
- The DPP-027 commit, rollback, and publishing checks for all six events still pass after moving transaction boundaries.

[Course service review](../../course-service/docs/private/codex-review/Review.md#p3-keep-application-logic-framework-independent)

### DPP-038 Move appointment-service framework wiring into adapters

- [x] Filed in Jira [DPP-45](https://rnair86.atlassian.net/browse/DPP-45)
- Service: `appointment-service`
- Suggested labels: `refactor`, `P3`
- Depends on: DPP-037

**Problem**\
Appointment use cases import CDI and transaction annotations. The project requires core and application logic that can run without the framework.

**Agreed approach**\
Verify appointment and reminder transactions after the outbox rollout. Move framework wiring into adapters as a separate refactor that preserves those guarantees.

**Implementation**

1. Construct plain Kotlin use cases through CDI wiring outside the application layer.
2. Move transaction boundaries for availability changes, appointment mutations, and scheduled reminders into adapters. Preserve scheduling locks and atomic commits of reminder bookkeeping or appointment changes with outbox rows.
3. Verify that the REST resources and reminder job still call the same operations.

**Acceptance criteria**

- Core and application packages have no Quarkus or Jakarta framework imports. Use-case tests can run without a Quarkus runtime.
- Booking, rescheduling, cancellation, completion, and availability operations retain their agreed behavior.
- The DPP-037 commit, rollback, and concurrent reminder checks still pass with the new transaction boundaries.

[Appointment service review](../../appointment-service/docs/private/codex-review/Review.md#p3-keep-application-logic-framework-independent)

### DPP-044 Move test-service framework wiring into adapters

- [x] Filed in Jira [DPP-46](https://rnair86.atlassian.net/browse/DPP-46)
- Service: `test-service`
- Suggested labels: `refactor`, `P3`
- Depends on: DPP-043. Preserve the test row locking from DPP-041.

**Problem**\
Test use cases contain CDI and transaction annotations. The project requires framework-independent core and application code.

**Agreed approach**\
Verify test mutation and reminder transactions after the outbox rollout. Move framework wiring into adapters in a separate refactor that preserves the tested behavior.

**Implementation**

1. Construct plain Kotlin test use cases through CDI wiring outside core and application packages.
2. Apply transaction handling in adapters for scheduling, rescheduling, cancellation, final result recording, and reminder processing. Preserve the shared test row lock and the atomic writes of test changes or reminder bookkeeping with their outbox records.
3. Verify the REST resources and scheduled job continue to call the same operations, and that application tests can construct the use cases without Quarkus.

**Acceptance criteria**

- Core and application packages have no Quarkus or Jakarta framework imports. Use-case tests run without a Quarkus runtime.
- Rescheduling, cancellation, and result recording still acquire the shared row lock before checking current state.
- Test mutations and reminder processing still commit their state and outbox records together. Existing commit, rollback, and retry checks from DPP-043 pass after the refactor.

[Test service review](../../test-service/docs/private/codex-review/Review.md#p3-keep-application-logic-framework-independent)
