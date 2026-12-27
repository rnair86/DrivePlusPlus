import { describe, expect, it } from 'vitest'
import {
  courseSchema,
  toCreateCoursePayload,
  toEditCourseValues,
  type CourseValues,
} from './course'

const valid: CourseValues = {
  title: 'Standard manual',
  description: '',
  courseType: 'THEORY',
  durationHours: '20',
  price: '650.00',
}

function messageFor(field: keyof CourseValues, value: string) {
  const result = courseSchema.safeParse({ ...valid, [field]: value })
  return result.success ? undefined : result.error.issues[0]?.message
}

describe('course schema', () => {
  it.each([
    ['title', '', 'Enter a title.'],
    ['title', '   ', 'Enter a title.'],
    ['title', 'a'.repeat(201), 'Use at most 200 characters.'],
    ['durationHours', '', 'Enter the duration in hours.'],
    ['durationHours', '0', 'Enter a whole number of hours, 1 or more.'],
    ['durationHours', '1.5', 'Enter a whole number of hours, 1 or more.'],
    ['durationHours', '-2', 'Enter a whole number of hours, 1 or more.'],
    ['durationHours', '2147483648', 'Enter fewer hours.'],
    ['price', '', 'Enter a price.'],
    ['price', '-1', 'The price cannot be negative.'],
    ['price', 'abc', 'Enter a price such as 650.00.'],
    ['price', '1e3', 'Enter a price such as 650.00.'],
    ['price', '1,000', 'Enter a price such as 650.00.'],
    ['price', '1.005', 'Use at most 2 decimals.'],
    ['price', '100000000', 'Enter a price of at most 99999999.99.'],
  ] as const)('refuses %s "%s"', (field, value, message) => {
    expect(messageFor(field, value)).toBe(message)
  })

  it.each([
    ['title', 'a'.repeat(200)],
    // 200 characters to the server, 400 UTF-16 units to JavaScript.
    ['title', '🚗'.repeat(200)],
    ['description', ''],
    ['durationHours', '1'],
    ['price', '0'],
    ['price', '12.5'],
    ['price', '99999999.99'],
  ] as const)('accepts %s "%s"', (field, value) => {
    expect(messageFor(field, value)).toBeUndefined()
  })

  it('sends trimmed text and numbers', () => {
    expect(
      toCreateCoursePayload({
        ...valid,
        title: '  Night driving ',
        description: ' Dusk and rain. ',
        courseType: 'COMBO',
        price: ' 0 ',
      }),
    ).toEqual({
      title: 'Night driving',
      description: 'Dusk and rain.',
      courseType: 'COMBO',
      durationHours: 20,
      price: 0,
    })
  })

  it('prefills a stored course as form values', () => {
    expect(
      toEditCourseValues({
        title: 'Night driving',
        description: '',
        courseType: 'COMBO',
        durationHours: 20,
        price: 450.5,
      }),
    ).toEqual({
      title: 'Night driving',
      description: '',
      courseType: 'COMBO',
      durationHours: '20',
      price: '450.5',
    })
  })
})
