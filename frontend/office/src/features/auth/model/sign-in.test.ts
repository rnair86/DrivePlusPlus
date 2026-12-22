import { describe, expect, it } from 'vitest'
import { safeNextUrl, signInSchema } from './sign-in'

describe('signInSchema', () => {
  it('accepts an email and a password', () => {
    expect(signInSchema.safeParse({ email: 'a@school.test', password: 'x' }).success).toBe(true)
  })

  it.each([
    [{ email: 'ada', password: 'x' }, 'Enter a valid email address.'],
    [{ email: 'a@school.test', password: '' }, 'Enter your password.'],
  ])('rejects %o', (value, message) => {
    expect(signInSchema.safeParse(value).error?.issues[0].message).toBe(message)
  })
})

describe('safeNextUrl', () => {
  it.each([
    ['/students', '/students'],
    ['/invoices?status=overdue', '/invoices?status=overdue'],
    [`${window.location.origin}/courses`, '/courses'],
  ])('follows %s', (next, expected) => {
    expect(safeNextUrl(next)).toBe(expected)
  })

  it.each([
    null,
    '',
    'https://evil.example',
    'https://evil.example/students',
    '//evil.example',
    '/\\evil.example',
    '/.//evil.example',
    '/..//evil.example/x',
    `${window.location.origin}//evil.example`,
    'javascript:alert(1)',
    'http://[',
    '/sign-in',
    '/sign-in?next=%2Fstudents',
  ])('falls back to /students for %s', (next) => {
    expect(safeNextUrl(next)).toBe('/students')
  })
})
