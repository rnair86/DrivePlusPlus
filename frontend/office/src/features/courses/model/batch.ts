import { z } from 'zod'

// The server stores capacity as a 32-bit integer.
const maxCapacity = 2_147_483_647
const isoDate = /^\d{4}-\d{2}-\d{2}$/
const wholeCapacity = 'Enter a whole number of 1 or more.'

export const batchSchema = z
  .object({
    instructorId: z.string().trim().min(1, 'Choose an instructor.'),
    startDate: z
      .string()
      .trim()
      .min(1, { error: 'Enter a start date.', abort: true })
      .regex(isoDate, 'Enter a valid start date.'),
    endDate: z
      .string()
      .trim()
      .min(1, { error: 'Enter an end date.', abort: true })
      .regex(isoDate, 'Enter a valid end date.'),
    capacity: z
      .string()
      .trim()
      .min(1, { error: 'Enter the capacity.', abort: true })
      .regex(/^\d+$/, { error: wholeCapacity, abort: true })
      .refine((value) => Number(value) >= 1, wholeCapacity)
      .refine((value) => Number(value) <= maxCapacity, 'Enter a smaller capacity.'),
  })
  .refine(
    (batch) =>
      !isoDate.test(batch.startDate) ||
      !isoDate.test(batch.endDate) ||
      batch.endDate >= batch.startDate,
    {
      path: ['endDate'],
      error: 'End date must be on or after the start date.',
    },
  )

export type BatchValues = z.input<typeof batchSchema>

export function toCreateBatchPayload(courseId: string, values: BatchValues) {
  const batch = batchSchema.parse(values)
  return {
    courseId,
    instructorId: batch.instructorId,
    startDate: batch.startDate,
    endDate: batch.endDate,
    capacity: Number(batch.capacity),
  }
}
