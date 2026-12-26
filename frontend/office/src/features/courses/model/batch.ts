import { z } from 'zod'

// The server stores capacity as a 32-bit integer.
const maxCapacity = 2_147_483_647
const isoDate = z.iso.date()
const wholeCapacity = 'Enter a whole number of 1 or more.'

export const batchSchema = z
  .object({
    instructorId: z.string().trim().min(1, 'Choose an instructor.'),
    startDate: z
      .string()
      .trim()
      .min(1, { error: 'Enter a start date.', abort: true })
      .pipe(z.iso.date({ error: 'Enter a valid start date.' })),
    endDate: z
      .string()
      .trim()
      .min(1, { error: 'Enter an end date.', abort: true })
      .pipe(z.iso.date({ error: 'Enter a valid end date.' })),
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
      !isoDate.safeParse(batch.startDate).success ||
      !isoDate.safeParse(batch.endDate).success ||
      batch.endDate >= batch.startDate,
    {
      path: ['endDate'],
      error: 'End date must be on or after the start date.',
      when: () => true,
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
