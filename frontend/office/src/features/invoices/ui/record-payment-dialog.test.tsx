import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { toast } from 'sonner'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { RecordPaymentDialog } from './record-payment-dialog'

const INVOICE = '00000000-0000-0000-0000-000000000006'

const invoice = {
  id: INVOICE,
  studentId: '00000000-0000-0000-0000-000000000001',
  enrollmentId: null,
  amount: 450,
  amountPaid: 100,
  balance: 350,
  dueDate: '2026-08-15',
  status: 'PENDING',
  reminderSentAt: null,
}

type Answer = 'saved' | 'lost' | { status: number; type?: string }

/** Answers each payment with the next answer, the last one for good, and records what was sent. */
function servePayments(...answers: Answer[]) {
  const sent: { url: string; key: string | null; body: unknown }[] = []
  server.use(
    http.post('*/api/v1/invoices/:id/payments', async ({ request }) => {
      const answer = answers[Math.min(sent.length, answers.length - 1)] ?? 'saved'
      sent.push({
        url: new URL(request.url).pathname,
        key: request.headers.get('Idempotency-Key'),
        body: await request.json(),
      })
      if (answer === 'lost') return HttpResponse.error()
      if (answer === 'saved') return HttpResponse.json({ id: 'payment' }, { status: 201 })
      return HttpResponse.json(answer, { status: answer.status })
    }),
  )
  return sent
}

function open() {
  const client = new QueryClient()
  const invalidated = vi.spyOn(client, 'invalidateQueries')
  const onClose = vi.fn()
  const toasted = vi.spyOn(toast, 'success')
  render(
    <QueryClientProvider client={client}>
      <RecordPaymentDialog invoice={invoice} onClose={onClose} />
    </QueryClientProvider>,
  )
  return { user: userEvent.setup(), invalidated, onClose, toasted }
}

const amount = () => screen.getByRole('textbox', { name: 'Amount' })
const method = () => screen.getByRole('combobox', { name: 'Method' })
const button = (name: string) => screen.getByRole('button', { name })
const alert = async () => (await screen.findByRole('alert')).textContent
const UNCERTAIN =
  'Could not confirm the payment. Retry with the same details or close to refresh the invoice.'
const invoices = { queryKey: ['invoices'] }

async function enter(user: ReturnType<typeof userEvent.setup>, value: string) {
  await user.clear(amount())
  await user.type(amount(), value)
}

describe('RecordPaymentDialog', () => {
  afterEach(() => vi.restoreAllMocks())

  it('shows the invoice and offers the whole balance', () => {
    open()
    const dialog = screen.getByRole('dialog', { name: 'Record payment' })

    expect(dialog.textContent).toContain('Invoice amount$450.00')
    expect(dialog.textContent).toContain('Paid$100.00')
    expect(dialog.textContent).toContain('Balance$350.00')
    expect(dialog.textContent).toContain('Due15 Aug 2026')
    expect((amount() as HTMLInputElement).value).toBe('350.00')
    expect((method() as HTMLSelectElement).value).toBe('CASH')
  })

  it('records a payment, refreshes invoices, toasts and closes', async () => {
    const sent = servePayments('saved')
    const { user, invalidated, onClose, toasted } = open()

    await enter(user, '100.00')
    await user.click(button('Record payment'))

    await waitFor(() => expect(onClose).toHaveBeenCalled())
    expect(sent).toHaveLength(1)
    expect(sent[0]?.url).toBe(`/api/v1/invoices/${INVOICE}/payments`)
    expect(sent[0]?.body).toEqual({ amount: 100, method: 'CASH' })
    expect(sent[0]?.key).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-/)
    expect(invalidated).toHaveBeenCalledWith(invoices)
    expect(toasted).toHaveBeenCalledWith('Payment of $100.00 recorded.')
  })

  it.each<[string, Answer]>([
    ['a lost answer', 'lost'],
    ['a server error', { status: 500 }],
    ['an unavailable service', { status: 503 }],
  ])('retries after %s with the same key', async (_name, failure) => {
    const sent = servePayments(failure, 'saved')
    const { user, onClose } = open()

    await user.click(button('Record payment'))
    expect(await alert()).toBe(UNCERTAIN)
    expect(onClose).not.toHaveBeenCalled()
    await user.click(button('Retry'))

    await waitFor(() => expect(onClose).toHaveBeenCalled())
    expect(sent).toHaveLength(2)
    expect(sent[1]?.key).toBe(sent[0]?.key)
    expect(sent[1]?.body).toEqual(sent[0]?.body)
  })

  it('locks the fields until the outcome is known, also while retrying', async () => {
    const sent = servePayments('lost')
    const { user } = open()
    const locked = () =>
      (amount() as HTMLInputElement).readOnly && (method() as HTMLSelectElement).disabled

    await user.click(button('Record payment'))
    await screen.findByRole('alert')
    expect(locked()).toBe(true)
    await user.type(amount(), '9')
    await user.click(button('Retry'))
    await waitFor(() => expect(sent).toHaveLength(2))
    await screen.findByRole('alert')

    expect(locked()).toBe(true)
    expect(sent[1]?.key).toBe(sent[0]?.key)
    expect(sent[1]?.body).toEqual({ amount: 350, method: 'CASH' })
  })

  it.each([401, 403, 429])('stays locked when a retry answers %i', async (status) => {
    const sent = servePayments('lost', { status })
    const { user } = open()

    await user.click(button('Record payment'))
    await user.click(await screen.findByRole('button', { name: 'Retry' }))
    await waitFor(() => expect(sent).toHaveLength(2))
    expect(await alert()).toBe(UNCERTAIN)

    expect((amount() as HTMLInputElement).readOnly).toBe(true)
    expect((method() as HTMLSelectElement).disabled).toBe(true)
    expect(button('Retry')).toBeTruthy()
  })

  it.each([
    [422, 'overpayment'],
    [409, 'invoice-already-paid'],
    [409, 'invoice-cancelled'],
  ])('unlocks when a retry answers %i %s, since nothing was saved', async (status, refusal) => {
    servePayments('lost', { status, type: `urn:dpp:${refusal}` })
    const { user } = open()

    await user.click(button('Record payment'))
    await user.click(await screen.findByRole('button', { name: 'Retry' }))
    await screen.findByRole('button', { name: 'Record payment' })

    expect((amount() as HTMLInputElement).readOnly).toBe(false)
    expect((method() as HTMLSelectElement).disabled).toBe(false)
  })

  it('offers only Close after a key conflict', async () => {
    servePayments('lost', { status: 409, type: 'urn:dpp:idempotency-conflict' })
    const { user, onClose } = open()

    await user.click(button('Record payment'))
    await user.click(await screen.findByRole('button', { name: 'Retry' }))
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Retry' })).toBeNull())

    expect(screen.queryByRole('button', { name: 'Record payment' })).toBeNull()
    await user.click(button('Close'))
    expect(onClose).toHaveBeenCalled()
  })

  it('unlocks after a refusal and takes a new key only for changed details', async () => {
    const refusal = { status: 422, type: 'urn:dpp:overpayment' }
    const sent = servePayments('lost', refusal)
    const { user } = open()
    const send = async (name: string, count: number) => {
      await user.click(button(name))
      await waitFor(() => expect(sent).toHaveLength(count))
      await waitFor(() => expect(screen.getByRole('alert').textContent).not.toBe(''))
    }

    await send('Record payment', 1)
    await screen.findByRole('button', { name: 'Retry' })
    await send('Retry', 2)
    await screen.findByRole('button', { name: 'Record payment' })
    expect((amount() as HTMLInputElement).readOnly).toBe(false)

    await send('Record payment', 3)
    await screen.findByRole('alert')
    await enter(user, '200')
    await send('Record payment', 4)
    await screen.findByRole('alert')
    await user.selectOptions(method(), 'Bank transfer')
    await send('Record payment', 5)

    const [first, retried, unchanged, newAmount, newMethod] = sent.map((request) => request.key)
    expect([retried, unchanged]).toEqual([first, first])
    expect(new Set([first, newAmount, newMethod]).size).toBe(3)
    expect(sent[4]?.body).toEqual({ amount: 200, method: 'BANK_TRANSFER' })
  })

  it('refreshes invoices when closed after a failure', async () => {
    servePayments('lost')
    const { user, invalidated, onClose } = open()

    await user.click(button('Record payment'))
    await screen.findByRole('alert')
    expect(invalidated).toHaveBeenCalledTimes(1)
    await user.click(button('Close'))

    expect(invalidated).toHaveBeenCalledTimes(2)
    expect(invalidated).toHaveBeenLastCalledWith(invoices)
    expect(onClose).toHaveBeenCalled()
  })

  it('closes on Cancel without a refresh when nothing was sent', async () => {
    const { user, invalidated, onClose } = open()

    await user.keyboard('{Escape}')
    await user.click(button('Cancel'))

    expect(onClose).toHaveBeenCalledTimes(2)
    expect(invalidated).not.toHaveBeenCalled()
  })

  it.each([
    [422, 'urn:dpp:overpayment', 'This amount exceeds the remaining balance.'],
    [409, 'urn:dpp:invoice-already-paid', 'This invoice is already paid.'],
    [409, 'urn:dpp:invoice-cancelled', 'This invoice was cancelled.'],
    [
      409,
      'urn:dpp:idempotency-conflict',
      'This payment request conflicted with an earlier attempt. Close and check the invoice.',
    ],
    [403, undefined, 'You do not have access to this.'],
    [422, 'urn:dpp:something-else', 'Something went wrong. Try again.'],
  ])('explains a %i %s', async (status, type, message) => {
    servePayments({ status, type })
    const { user, onClose } = open()

    await user.click(button('Record payment'))

    expect(await alert()).toBe(message)
    expect(screen.queryByRole('button', { name: 'Retry' })).toBeNull()
    expect(onClose).not.toHaveBeenCalled()
  })

  it('refuses more than the balance without calling the service', async () => {
    const sent = servePayments('saved')
    const { user } = open()

    await enter(user, '350.01')
    await user.click(button('Record payment'))

    await screen.findByText('Amount cannot exceed the remaining balance.')
    expect(amount().getAttribute('aria-invalid')).toBe('true')
    expect(document.activeElement).toBe(amount())
    expect(sent).toHaveLength(0)
  })

  it('cannot be left while the payment is on its way', async () => {
    let answer = () => {}
    let requests = 0
    server.use(
      http.post('*/api/v1/invoices/:id/payments', async () => {
        requests += 1
        await new Promise<void>((resolve) => (answer = resolve))
        return HttpResponse.json({ id: 'payment' }, { status: 201 })
      }),
    )
    const { user, onClose } = open()

    await user.click(button('Record payment'))
    await waitFor(() => expect((button('Cancel') as HTMLButtonElement).disabled).toBe(true))
    await user.keyboard('{Escape}')
    expect(onClose).not.toHaveBeenCalled()
    expect((button('Record payment') as HTMLButtonElement).disabled).toBe(true)
    await user.click(button('Record payment'))
    expect((amount() as HTMLInputElement).readOnly).toBe(true)
    expect((method() as HTMLSelectElement).disabled).toBe(true)

    answer()
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1))
    expect(requests).toBe(1)
  })

  it('reports an offline payment at once instead of sending it later', async () => {
    servePayments('lost')
    onlineManager.setOnline(false)
    try {
      const { user } = open()
      await user.click(button('Record payment'))

      expect(await alert()).toBe(UNCERTAIN)
    } finally {
      onlineManager.setOnline(true)
    }
  })
})
