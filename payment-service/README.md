# payment-service

Invoices and payments. Listens on port 11084. Swagger UI is at <http://localhost:11084/q/swagger-ui/>.

Calls to `/api/v1` need `Authorization: Bearer` from `POST /api/v1/auth/login` on user-service. Login itself is public. In Swagger UI, open **Authorize** and paste the raw token.

HTTP path: `/api/v1/invoices`, including `POST /{id}/payments` and `DELETE /{id}` to cancel.

`course.enrollment.created` creates one invoice due 14 days later and publishes `payment.invoice.created`. A redelivery of that message can create a second invoice. There is no deduplication.

Payments can be partial. The invoice becomes `PAID` only when the paid total equals the invoice amount. A further payment on a `PAID` or `CANCELLED` invoice is rejected, and a payment larger than the remaining balance is rejected. Each accepted payment publishes `payment.received`.

Recording a payment accepts an optional `Idempotency-Key` header (UUID). Repeating a key with the same invoice, amount and method returns the first payment; anything else is a 409.

Cancel rejects an invoice that is already `PAID` or `CANCELLED`. `PENDING` and `OVERDUE` can be cancelled, and cancel does not publish an event.

Once an hour the service publishes `payment.reminder.due` for `PENDING` invoices due within 3 days that have not been reminded yet. It then marks invoices whose due date is before today as `OVERDUE` and publishes `payment.overdue`. An invoice due today is not overdue.
