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

/**
 * The Idempotency-Key for a payment: the same amount and method always get the same key, so a
 * resend after a lost answer cannot charge twice, even if the fields were edited and put back.
 */
export function idempotencyKey(keys: Map<string, string>, { amount, method }: Payment): string {
  const details = `${amount} ${method}`
  const key = keys.get(details) ?? crypto.randomUUID()
  keys.set(details, key)
  return key
}
