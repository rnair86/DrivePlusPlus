import { describe, expect, it } from 'vitest'
import { isMinor, registerStudentSchema, toRegisterStudentPayload } from './register'

const today = '2026-07-12'
const adult = {
  email: 'ana@school.test',
  password: 'temp-pass',
  firstName: 'Ana',
  lastName: 'Silva',
  phone: '',
  dateOfBirth: '',
  guardianContact: '',
}
const guardianMessage = 'Enter a guardian contact. Students under 18 need one.'

const errors = (values: typeof adult) => {
  const result = registerStudentSchema(today).safeParse(values)
  return Object.fromEntries(
    (result.error?.issues ?? []).map((issue) => [issue.path.join('.'), issue.message]),
  )
}

describe('isMinor', () => {
  it.each([
    ['2008-07-12', false],
    ['2008-07-13', true],
    ['', false],
  ])('born %j is a minor: %s', (dateOfBirth, expected) => {
    expect(isMinor(dateOfBirth, today)).toBe(expected)
  })

  it('counts a leap day birthday from 1 March', () => {
    expect(isMinor('2008-02-29', '2026-02-28')).toBe(true)
    expect(isMinor('2008-02-29', '2026-03-01')).toBe(false)
  })
})

describe('registerStudentSchema', () => {
  it('accepts an adult with blank optional fields', () => {
    expect(errors(adult)).toEqual({})
  })

  it('names each invalid field', () => {
    expect(
      errors({ ...adult, firstName: '  ', lastName: '', email: 'ana', password: 'short12' }),
    ).toEqual({
      firstName: 'Enter a first name.',
      lastName: 'Enter a last name.',
      email: 'Enter a valid email address.',
      password: 'Use at least 8 characters.',
    })
  })

  it('asks a minor for a guardian even while other fields are invalid', () => {
    expect(errors({ ...adult, firstName: '', dateOfBirth: '2010-01-01' })).toEqual({
      firstName: 'Enter a first name.',
      guardianContact: guardianMessage,
    })
    expect(errors({ ...adult, dateOfBirth: '2010-01-01', guardianContact: '  ' })).toEqual({
      guardianContact: guardianMessage,
    })
    expect(errors({ ...adult, dateOfBirth: '2010-01-01', guardianContact: 'Mum' })).toEqual({})
  })
})

describe('toRegisterStudentPayload', () => {
  it('sends blank optional fields as null', () => {
    expect(toRegisterStudentPayload({ ...adult, phone: '  ' })).toEqual({
      ...adult,
      phone: null,
      dateOfBirth: null,
      guardianContact: null,
    })
  })

  it('keeps filled optional fields', () => {
    const filled = { ...adult, phone: '555', dateOfBirth: '2010-01-01', guardianContact: 'Mum' }
    expect(toRegisterStudentPayload(filled)).toEqual(filled)
  })
})
