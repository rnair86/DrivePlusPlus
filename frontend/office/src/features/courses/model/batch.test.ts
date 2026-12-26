import { describe, expect, it } from 'vitest'
import { batchSchema, toCreateBatchPayload, type BatchValues } from './batch'

const COURSE = '00000000-0000-0000-0000-000000000002'
const INSTRUCTOR = '00000000-0000-0000-0000-000000000004'

const valid: BatchValues = {
  instructorId: INSTRUCTOR,
  startDate: '2026-07-12',
  endDate: '2026-08-23',
  capacity: '20',
}

function messageFor(over: Partial<BatchValues>) {
  const result = batchSchema.safeParse({ ...valid, ...over })
  return result.success ? undefined : result.error.issues[0]?.message
}

describe('batch schema', () => {
  it.each([
    [{ instructorId: '' }, 'Choose an instructor.'],
    [{ instructorId: '   ' }, 'Choose an instructor.'],
    [{ startDate: '' }, 'Enter a start date.'],
    [{ startDate: '12/07/2026' }, 'Enter a valid start date.'],
    [{ startDate: '2026-02-30' }, 'Enter a valid start date.'],
    [{ endDate: '' }, 'Enter an end date.'],
    [{ endDate: '23/08/2026' }, 'Enter a valid end date.'],
    [{ endDate: '2026-02-30' }, 'Enter a valid end date.'],
    [
      { startDate: '2026-07-12', endDate: '2026-07-11' },
      'End date must be on or after the start date.',
    ],
    [{ capacity: '' }, 'Enter the capacity.'],
    [{ capacity: '0' }, 'Enter a whole number of 1 or more.'],
    [{ capacity: '-5' }, 'Enter a whole number of 1 or more.'],
    [{ capacity: '1.5' }, 'Enter a whole number of 1 or more.'],
    [{ capacity: 'abc' }, 'Enter a whole number of 1 or more.'],
    [{ capacity: '2147483648' }, 'Enter a smaller capacity.'],
  ] as const)('refuses %o', (over, message) => {
    expect(messageFor(over)).toBe(message)
  })

  it.each([
    [{ startDate: '2026-07-12', endDate: '2026-07-12' }],
    [{ capacity: '1' }],
    [{ capacity: '20' }],
    [{ capacity: '2147483647' }],
  ] as const)('accepts %o', (over) => {
    expect(messageFor(over)).toBeUndefined()
  })

  it('attaches the date-order error to endDate even when another field is invalid', () => {
    const result = batchSchema.safeParse({
      ...valid,
      instructorId: '',
      endDate: '2026-07-01',
    })
    expect(result.success).toBe(false)
    if (!result.success) {
      expect(result.error.issues).toContainEqual(
        expect.objectContaining({
          path: ['endDate'],
          message: 'End date must be on or after the start date.',
        }),
      )
    }
  })

  it('builds the create payload with numeric capacity', () => {
    expect(toCreateBatchPayload(COURSE, { ...valid, capacity: ' 12 ' })).toEqual({
      courseId: COURSE,
      instructorId: INSTRUCTOR,
      startDate: '2026-07-12',
      endDate: '2026-08-23',
      capacity: 12,
    })
  })
})
