import { z } from 'zod'

export const courseTypes = ['THEORY', 'PRACTICAL', 'COMBO'] as const

// The server's bounds: a VARCHAR(200) title, a 32-bit duration and a NUMERIC(10,2) price.
const maxTitle = 200
const maxHours = 2_147_483_647
const maxPrice = 99_999_999.99

const wholeHours = 'Enter a whole number of hours, 1 or more.'

export const courseSchema = z.object({
  title: z
    .string()
    .trim()
    .min(1, 'Enter a title.')
    .max(maxTitle, `Use at most ${maxTitle} characters.`),
  description: z.string().trim(),
  courseType: z.enum(courseTypes),
  durationHours: z
    .string()
    .trim()
    .min(1, { error: 'Enter the duration in hours.', abort: true })
    .regex(/^\d+$/, { error: wholeHours, abort: true })
    .refine((value) => Number(value) >= 1, wholeHours)
    .refine((value) => Number(value) <= maxHours, 'Enter fewer hours.'),
  price: z
    .string()
    .trim()
    .min(1, { error: 'Enter a price.', abort: true })
    .refine((value) => !value.startsWith('-'), {
      error: 'The price cannot be negative.',
      abort: true,
    })
    .regex(/^\d+(\.\d+)?$/, { error: 'Enter a price such as 650.00.', abort: true })
    .regex(/^\d+(\.\d{1,2})?$/, { error: 'Use at most 2 decimals.', abort: true })
    .refine((value) => Number(value) <= maxPrice, `Enter a price of at most ${maxPrice}.`),
})

export type CourseValues = z.input<typeof courseSchema>

export function toCreateCoursePayload(values: CourseValues) {
  const course = courseSchema.parse(values)
  return {
    ...course,
    durationHours: Number(course.durationHours),
    price: Number(course.price),
  }
}

type StoredCourse = {
  title: string
  description: string
  courseType: string
  durationHours: number
  price: number
}

export const toEditCourseValues = (course: StoredCourse): CourseValues => ({
  title: course.title,
  description: course.description,
  courseType: courseTypes.find((type) => type === course.courseType) ?? 'THEORY',
  durationHours: String(course.durationHours),
  price: String(course.price),
})
