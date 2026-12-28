import { describe, expect, it } from 'vitest'
import {
  instructorSchema,
  splitSpecialties,
  toRegisterInstructorPayload,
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
    [' , ', []],
    ['', []],
  ])('splits %j into trimmed items without blanks', (value, expected) => {
    expect(splitSpecialties(value)).toEqual(expected)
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
        specialties: 'Category B, , Manual ,',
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
