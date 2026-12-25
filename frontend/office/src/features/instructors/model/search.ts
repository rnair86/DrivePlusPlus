import { z } from 'zod'

// The address counts pages from 1; the API counts from 0.
export const instructorListSearch = z.object({
  q: z.string().catch(''),
  page: z.coerce.number().int().min(1).max(100_000).catch(1),
})

export type InstructorListSearch = z.output<typeof instructorListSearch>
