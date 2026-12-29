import { describe, expect, it } from 'vitest'
import {
  editInstructorSchema,
  instructorSchema,
  splitSpecialties,
  toEditInstructorValues,
  toRegisterInstructorPayload,
  toUpdateInstructorPayload,
  type InstructorProfileValues,
  type InstructorValues,
} from './instructor'

const valid: InstructorValues = {
  email: 'hannah@school.test',
  password: 'temp-pass',
  firstName: 'Hannah',
  lastName: 'Lindqvist',
  phone: '',
  licenseCertNumber: '',
  yearsExperience: '0',
  specialties: '',
  vehicleAssigned: '',
}

const errors = (values: InstructorValues) => {
  const result = instructorSchema.safeParse(values)
  return Object.fromEntries(
    (result.error?.issues ?? []).map((issue) => [issue.path.join('.'), issue.message]),
  )
}

describe('instructorSchema', () => {
  it('accepts valid values with blank optional fields and zero years', () => {
    expect(errors(valid)).toEqual({})
  })

  it('names each invalid field', () => {
    expect(
      errors({
        ...valid,
        email: 'hannah',
        password: 'short12',
        firstName: '  ',
        lastName: '',
      }),
    ).toEqual({
      email: 'Enter a valid email address.',
      password: 'Use at least 8 characters.',
      firstName: 'Enter a first name.',
      lastName: 'Enter a last name.',
    })
  })

  it('accepts a 128-character password but not 129', () => {
    expect(errors({ ...valid, password: 'a'.repeat(128) })).toEqual({})
    expect(errors({ ...valid, password: 'a'.repeat(129) })).toEqual({
      password: 'Use at most 128 characters.',
    })
  })

  it('accepts 50-character specialties but not 51', () => {
    expect(errors({ ...valid, specialties: 'a'.repeat(50) })).toEqual({})
    expect(errors({ ...valid, specialties: `Manual, ${'a'.repeat(51)}` })).toEqual({
      specialties: 'Use at most 50 characters per specialty.',
    })
  })

  it.each(['', '-1', '1.5', 'abc', '2147483648'])(
    'refuses %j as years of experience',
    (yearsExperience) => {
      expect(errors({ ...valid, yearsExperience })).toEqual({
        yearsExperience: 'Enter a whole number of years, 0 or more.',
      })
    },
  )

  it('accepts positive whole years, even with surrounding spaces', () => {
    expect(errors({ ...valid, yearsExperience: ' 12 ' })).toEqual({})
  })
})

describe('splitSpecialties', () => {
  it.each([
    ['Category B, Manual, Highway', ['Category B', 'Manual', 'Highway']],
    [' Category B ,, Manual , ', ['Category B', 'Manual']],
    ['Manual, Category B, Manual', ['Manual', 'Category B']],
    [' , ', []],
    ['', []],
  ])('splits %j into trimmed items without blanks or repeats', (value, expected) => {
    expect(splitSpecialties(value)).toEqual(expected)
  })
})

describe('editInstructorSchema', () => {
  const validProfile: InstructorProfileValues = {
    firstName: 'Hannah',
    lastName: 'Lindqvist',
    phone: '',
    licenseCertNumber: '',
    yearsExperience: '0',
    specialties: '',
    vehicleAssigned: '',
  }

  it('has no email or password fields', () => {
    expect(editInstructorSchema.safeParse(validProfile).success).toBe(true)
    expect(Object.keys(editInstructorSchema.shape)).not.toContain('email')
    expect(Object.keys(editInstructorSchema.shape)).not.toContain('password')
  })

  it('refuses negative years', () => {
    const result = editInstructorSchema.safeParse({ ...validProfile, yearsExperience: '-1' })
    expect(result.error?.issues[0]?.message).toBe('Enter a whole number of years, 0 or more.')
  })
})

describe('toEditInstructorValues', () => {
  it('turns stored nulls and lists into form values', () => {
    expect(
      toEditInstructorValues({
        firstName: 'Hannah',
        lastName: 'Lindqvist',
        phone: null,
        licenseCertNumber: null,
        yearsExperience: 8,
        specialties: ['Category B', 'Manual'],
        vehicleAssigned: null,
      }),
    ).toEqual({
      firstName: 'Hannah',
      lastName: 'Lindqvist',
      phone: '',
      licenseCertNumber: '',
      yearsExperience: '8',
      specialties: 'Category B, Manual',
      vehicleAssigned: '',
    })
  })
})

describe('toUpdateInstructorPayload', () => {
  const values: InstructorProfileValues = {
    firstName: ' Hannah ',
    lastName: ' Lindqvist ',
    phone: ' 555-0100 ',
    licenseCertNumber: ' LIC-42 ',
    yearsExperience: ' 7 ',
    specialties: 'Category B, , Manual, Category B ',
    vehicleAssigned: ' Car 7 ',
  }

  it('trims values, numbers years and splits specialties', () => {
    expect(toUpdateInstructorPayload(values)).toEqual({
      firstName: 'Hannah',
      lastName: 'Lindqvist',
      phone: '555-0100',
      specialties: ['Category B', 'Manual'],
      vehicleAssigned: 'Car 7',
      licenseCertNumber: 'LIC-42',
      yearsExperience: 7,
    })
  })

  it('sends null for blank phone and vehicle, but an empty string to clear the license', () => {
    expect(
      toUpdateInstructorPayload({
        ...values,
        phone: '  ',
        licenseCertNumber: ' ',
        vehicleAssigned: '',
        specialties: '',
      }),
    ).toEqual({
      firstName: 'Hannah',
      lastName: 'Lindqvist',
      phone: null,
      specialties: [],
      vehicleAssigned: null,
      licenseCertNumber: '',
      yearsExperience: 7,
    })
  })

  it('never sends email or password', () => {
    const payload = toUpdateInstructorPayload(values)
    expect(payload).not.toHaveProperty('email')
    expect(payload).not.toHaveProperty('password')
  })
})

describe('toRegisterInstructorPayload', () => {
  it('sends blank optional fields as null and an empty specialties list', () => {
    expect(
      toRegisterInstructorPayload({
        ...valid,
        phone: '  ',
        licenseCertNumber: ' ',
        vehicleAssigned: '',
      }),
    ).toEqual({
      email: 'hannah@school.test',
      password: 'temp-pass',
      firstName: 'Hannah',
      lastName: 'Lindqvist',
      phone: null,
      licenseCertNumber: null,
      yearsExperience: 0,
      specialties: [],
      vehicleAssigned: null,
    })
  })

  it('keeps filled optional fields, numbers years and splits specialties', () => {
    expect(
      toRegisterInstructorPayload({
        ...valid,
        phone: ' 555-0100 ',
        licenseCertNumber: ' LIC-42 ',
        yearsExperience: ' 7 ',
        specialties: 'Category B, , Manual , Category B',
        vehicleAssigned: ' Car 7 ',
      }),
    ).toEqual({
      email: 'hannah@school.test',
      password: 'temp-pass',
      firstName: 'Hannah',
      lastName: 'Lindqvist',
      phone: '555-0100',
      licenseCertNumber: 'LIC-42',
      yearsExperience: 7,
      specialties: ['Category B', 'Manual'],
      vehicleAssigned: 'Car 7',
    })
  })

  it('trims names', () => {
    expect(
      toRegisterInstructorPayload({ ...valid, firstName: ' Ana ', lastName: ' Silva ' }),
    ).toMatchObject({ firstName: 'Ana', lastName: 'Silva' })
  })
})
