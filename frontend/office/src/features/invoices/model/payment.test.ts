import { describe, expect, it } from 'vitest'
import { attemptFor, recordPaymentSchema } from './payment'

const schema = recordPaymentSchema(350)

const errorFor = (amount: string, method = 'CASH') =>
  schema.safeParse({ amount, method }).error?.issues[0]?.message

describe('recordPaymentSchema', () => {
  it.each(['350', '350.00', '0.01', '1.15', '19.99', ' 100 '])('accepts %s', (amount) => {
    expect(errorFor(amount)).toBeUndefined()
  })

  it.each([
    ['', 'Enter an amount greater than 0.'],
    ['0', 'Enter an amount greater than 0.'],
    ['-1', 'Enter an amount greater than 0.'],
    ['abc', 'Enter an amount greater than 0.'],
    ['1e2', 'Enter an amount greater than 0.'],
    ['0x10', 'Enter an amount greater than 0.'],
    ['1,000', 'Enter an amount greater than 0.'],
    ['1.001', 'Use at most two decimal places.'],
    ['350.01', 'Amount cannot exceed the remaining balance.'],
  ])('refuses "%s"', (amount, message) => {
    expect(errorFor(amount)).toBe(message)
  })

  it('turns the amount into a number', () => {
    expect(schema.parse({ amount: '100.00', method: 'CARD' })).toEqual({
      amount: 100,
      method: 'CARD',
    })
  })

  it('refuses a method the service does not take', () => {
    expect(errorFor('10', 'CHEQUE')).toBe('Choose a payment method.')
  })
})

describe('attemptFor', () => {
  const first = attemptFor(undefined, { amount: 100, method: 'CASH' })

  it('keeps the key while the amount and method stay the same', () => {
    expect(first.key).toMatch(/^[0-9a-f-]{36}$/)
    expect(attemptFor(first, { amount: 100, method: 'CASH' })).toBe(first)
  })

  it.each([
    { amount: 101, method: 'CASH' },
    { amount: 100, method: 'CARD' },
  ] as const)('takes a new key for $amount by $method', (changed) => {
    expect(attemptFor(first, changed).key).not.toBe(first.key)
  })
})
