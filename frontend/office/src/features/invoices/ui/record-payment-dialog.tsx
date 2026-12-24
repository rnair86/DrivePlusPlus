import { zodResolver } from '@hookform/resolvers/zod'
import { useQueryClient } from '@tanstack/react-query'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { Dialog } from 'radix-ui'
import { useRef, useState, type ReactNode } from 'react'
import { useForm, type FieldError } from 'react-hook-form'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/payment'
import { formatDate } from '@/shared/lib/dates'
import { formatMoney } from '@/shared/lib/money'
import { cn } from '@/shared/lib/utils'
import { Button } from '@/shared/ui/button'
import { Input } from '@/shared/ui/input'
import { Label } from '@/shared/ui/label'
import { useRecordPayment } from '../api/mutations'
import {
  attemptFor,
  PAYMENT_METHODS,
  recordPaymentSchema,
  type Attempt,
  type Payment,
  type RecordPaymentValues,
} from '../model/payment'

type Invoice = components['schemas']['InvoiceResponse']

const refusals: Record<string, string> = {
  'urn:dpp:overpayment': 'This amount exceeds the remaining balance.',
  'urn:dpp:invoice-already-paid': 'This invoice is already paid.',
  'urn:dpp:invoice-cancelled': 'This invoice was cancelled.',
  'urn:dpp:idempotency-conflict':
    'This payment request conflicted with an earlier attempt. Close and check the invoice.',
}

// No answer, or a server failure: the payment may or may not have been saved.
const isUncertain = (error: Error) => !(error instanceof ApiError) || error.status >= 500

// The service looks for the key before these, so they also mean an earlier attempt saved nothing.
// A 401, 403 or 429 on a retry says nothing about the first one.
const settling = new Set([
  'urn:dpp:overpayment',
  'urn:dpp:invoice-already-paid',
  'urn:dpp:invoice-cancelled',
])

const settlesOutcome = (error: Error) =>
  error instanceof ApiError && settling.has(error.problem?.type ?? '')

const couldNotConfirm =
  'Could not confirm the payment. Retry with the same details or close to refresh the invoice.'

function failureMessage(error: Error, unconfirmed: boolean) {
  if (isUncertain(error)) return couldNotConfirm
  const { status, problem } = error as ApiError
  const refusal = refusals[problem?.type ?? '']
  if (refusal) return refusal
  // An earlier attempt may have been saved, and this answer does not say.
  if (unconfirmed) return couldNotConfirm
  return status === 403 ? 'You do not have access to this.' : 'Something went wrong. Try again.'
}

function Summary({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex justify-between gap-3">
      <dt className="text-text-muted">{label}</dt>
      <dd className="font-medium tabular-nums">{children}</dd>
    </div>
  )
}

function Field({
  id,
  label,
  error,
  children,
}: {
  id: string
  label: string
  error?: FieldError
  children: ReactNode
}) {
  return (
    <div className="flex flex-col gap-1.5">
      <Label htmlFor={id}>{label}</Label>
      {children}
      <div aria-live="polite" className="empty:-mt-1.5">
        {error && (
          <p id={`${id}-error`} className="flex items-center gap-1.5 text-xs text-error-text">
            <CircleAlert aria-hidden className="size-3.5 shrink-0" />
            {error.message}
          </p>
        )}
      </div>
    </div>
  )
}

const describedBy = (id: string, error?: FieldError) => ({
  id,
  'aria-invalid': Boolean(error),
  'aria-describedby': error ? `${id}-error` : undefined,
})

/** Mount it to open: each opening starts with a fresh form and fresh idempotency keys. */
export function RecordPaymentDialog({
  invoice,
  onClose,
}: {
  invoice: Invoice
  onClose: () => void
}) {
  const client = useQueryClient()
  const payment = useRecordPayment()
  const last = useRef<Attempt>(undefined)
  // Outlives the mutation's error, which a retry clears before the answer is in.
  const [unconfirmed, setUnconfirmed] = useState(false)
  const [opener] = useState(() => document.activeElement as HTMLElement | null)
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<RecordPaymentValues, unknown, Payment>({
    resolver: zodResolver(recordPaymentSchema(invoice.balance)),
    mode: 'onTouched',
    defaultValues: { amount: invoice.balance.toFixed(2), method: 'CASH' },
  })
  const busy = isSubmitting || payment.isPending
  // Until the outcome is known, the only choices are the same payment again or leaving.
  const locked = payment.isPending || unconfirmed
  // The key belongs to another payment, so sending it again can only be refused again.
  const conflicted =
    payment.error instanceof ApiError &&
    payment.error.problem?.type === 'urn:dpp:idempotency-conflict'

  function close() {
    // Leaving now would lose the key of a payment whose outcome is not known yet.
    if (payment.isPending) return
    // After a failure the invoice on the page may be out of date.
    if (payment.isError) void client.invalidateQueries({ queryKey: ['invoices'] })
    onClose()
  }

  const submit = handleSubmit((values) => {
    last.current = attemptFor(last.current, values)
    payment.mutate(
      { ...values, invoiceId: invoice.id, key: last.current.key },
      {
        onError: (error) =>
          setUnconfirmed((before) => isUncertain(error) || (before && !settlesOutcome(error))),
        onSuccess: () => {
          toast.success(`Payment of ${formatMoney(values.amount)} recorded.`)
          onClose()
        },
      },
    )
  })

  return (
    <Dialog.Root open onOpenChange={(open) => !open && close()}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-40 bg-black/45 data-[state=open]:animate-in data-[state=open]:fade-in-0 dark:bg-black/65" />
        <Dialog.Content
          aria-describedby={undefined}
          // A stray click must not throw away the key of an unconfirmed payment.
          onInteractOutside={(event) => event.preventDefault()}
          onCloseAutoFocus={(event) => {
            event.preventDefault()
            opener?.focus()
          }}
          className="fixed top-1/2 left-1/2 z-50 flex max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-md -translate-x-1/2 -translate-y-1/2 flex-col gap-5 overflow-y-auto overscroll-contain rounded-lg bg-popover p-6 text-popover-foreground shadow-[0_12px_32px_rgb(0_0_0/0.18)] data-[state=open]:animate-in data-[state=open]:duration-180 data-[state=open]:fade-in-0 data-[state=open]:motion-safe:zoom-in-95 dark:border dark:shadow-none"
        >
          <Dialog.Title className="text-xl font-semibold">Record payment</Dialog.Title>
          <dl className="flex flex-col gap-2 rounded-md border bg-surface-muted p-4">
            <Summary label="Invoice amount">{formatMoney(invoice.amount)}</Summary>
            <Summary label="Paid">{formatMoney(invoice.amountPaid)}</Summary>
            <Summary label="Balance">{formatMoney(invoice.balance)}</Summary>
            <Summary label="Due">{formatDate(invoice.dueDate)}</Summary>
          </dl>
          <form noValidate onSubmit={(event) => void submit(event)} className="flex flex-col gap-3">
            <Field id="amount" label="Amount" error={errors.amount}>
              <Input
                {...describedBy('amount', errors.amount)}
                inputMode="decimal"
                autoComplete="off"
                className="tabular-nums read-only:bg-surface-muted"
                readOnly={locked}
                {...register('amount')}
              />
            </Field>
            <Field id="method" label="Method" error={errors.method}>
              <select
                {...describedBy('method', errors.method)}
                className="h-(--control-height) w-full rounded-md border border-input bg-surface px-2 text-base text-foreground aria-invalid:border-error-text disabled:bg-surface-muted disabled:opacity-50 md:text-sm"
                {...register('method')}
                disabled={locked}
              >
                {PAYMENT_METHODS.map(({ value, label }) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </Field>
            {payment.error && (
              <p
                role="alert"
                className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
              >
                <CircleAlert aria-hidden className="size-4 shrink-0" />
                {failureMessage(payment.error, unconfirmed)}
              </p>
            )}
            {/* Keeps focus in the field: an error shown on blur would move these mid-click. */}
            <div
              className="flex justify-end gap-2 pt-2"
              onMouseDown={(event) => event.preventDefault()}
            >
              <Button
                type="button"
                variant="secondary"
                onClick={close}
                disabled={payment.isPending}
              >
                {unconfirmed || conflicted ? 'Close' : 'Cancel'}
              </Button>
              {!conflicted && (
                <Button type="submit" disabled={busy} className="relative">
                  {/* The label stays in place, unseen, so the button keeps its width. */}
                  <span className={cn(busy && 'opacity-0')}>
                    {unconfirmed ? 'Retry' : 'Record payment'}
                  </span>
                  {busy && (
                    <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />
                  )}
                </Button>
              )}
            </div>
          </form>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  )
}
