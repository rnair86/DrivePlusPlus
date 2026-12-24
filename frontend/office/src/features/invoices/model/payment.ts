import { z } from 'zod'

export const PAYMENT_METHODS = [
  { value: 'CASH', label: 'Cash' },
  { value: 'CARD', label: 'Card' },
  { value: 'BANK_TRANSFER', label: 'Bank transfer' },
] as const

const positive = 'Enter an amount greater than 0.'

export const recordPaymentSchema = (balance: number) =>
  z.object({
    amount: z
      .string()
      .trim()
      // Number() alone would read "1e2" as 100 and "0x10" as 16.
      .regex(/^-?(\d+\.?\d*|\.\d+)$/, positive)
      .transform(Number)
      .pipe(
        z
          .number()
          .positive(positive)
          .multipleOf(0.01, 'Use at most two decimal places.')
          .max(balance, 'Amount cannot exceed the remaining balance.'),
      ),
    method: z.enum(
      PAYMENT_METHODS.map((method) => method.value),
      'Choose a payment method.',
    ),
  })

export type RecordPaymentValues = z.input<ReturnType<typeof recordPaymentSchema>>
export type Payment = z.output<ReturnType<typeof recordPaymentSchema>>

export type Attempt = { details: string; key: string }

/**
 * The payment to send and its Idempotency-Key. Sending the same amount and method again keeps the
 * key, so a resend after a lost answer cannot charge twice; changed details are a new payment.
 */
export function attemptFor(last: Attempt | undefined, { amount, method }: Payment): Attempt {
  const details = `${amount} ${method}`
  return last?.details === details ? last : { details, key: crypto.randomUUID() }
}
