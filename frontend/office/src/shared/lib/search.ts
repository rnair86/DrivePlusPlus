import type { z } from 'zod'

/** Reads address filters through a schema that supplies its own fallbacks. */
export function parseSearch<T extends z.ZodType>(schema: T, params: URLSearchParams): z.output<T> {
  return schema.parse(Object.fromEntries(params))
}
