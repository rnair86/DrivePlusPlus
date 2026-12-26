import { describe, expect, it } from 'vitest'
import { editStudentSchema, toEditStudentValues, toUpdateStudentPayload } from './edit'

const today = '2026-07-12'
const values = {
  firstName: 'Ana',
  lastName: 'Silva',
  phone: '',
  dateOfBirth: '',
  guardianContact: '',
  licenseStage: 'LEARNER' as const,
}

const messages = (input: typeof values, stored: string | null = null) =>
  editStudentSchema(today, stored)
    .safeParse(input)
    .error?.issues.map((issue) => `${issue.path.join('.')}: ${issue.message}`) ?? []

describe('edit student rules', () => {
  it('accepts a student with no date of birth on file', () => {
    expect(messages(values)).toEqual([])
  })

  it('requires both names', () => {
    expect(messages({ ...values, firstName: ' ', lastName: '' })).toEqual([
      'firstName: Enter a first name.',
      'lastName: Enter a last name.',
    ])
  })

  it('asks a minor for a guardian', () => {
    expect(messages({ ...values, dateOfBirth: '2008-07-13' })).toEqual([
      'guardianContact: Enter a guardian contact. Students under 18 need one.',
    ])
    expect(messages({ ...values, dateOfBirth: '2008-07-12' })).toEqual([])
  })

  // The API keeps the stored date when sent null, so blanking it would change nothing.
  it('does not allow a stored date of birth to be blanked', () => {
    expect(messages(values, '1990-01-01')).toEqual(['dateOfBirth: Enter a date of birth.'])
  })
})

describe('edit student form values', () => {
  it('turns what the student record holds into form values', () => {
    expect(
      toEditStudentValues({
        firstName: 'Ana',
        lastName: 'Silva',
        phone: null,
        dateOfBirth: null,
        guardianContact: null,
        licenseStage: 'FULL',
      }),
    ).toEqual({ ...values, licenseStage: 'FULL' })
  })

  it('sends every editable field, with blanks as null', () => {
    expect(toUpdateStudentPayload({ ...values, phone: ' ', guardianContact: ' Mum ' })).toEqual({
      firstName: 'Ana',
      lastName: 'Silva',
      phone: null,
      dateOfBirth: null,
      guardianContact: 'Mum',
      licenseStage: 'LEARNER',
    })
  })
})
