import { ApiError, type ProblemDetail } from './errors'

/** Returns the data of an openapi-fetch result, or throws an ApiError. */
export function unwrap<T>(result: { data?: T; error?: unknown; response: Response }): T {
  const { data, error, response } = result
  if (response.ok) return data as T
  // 400 and 401 answer with text or nothing instead of a ProblemDetail.
  const problem = typeof error === 'object' && error !== null ? (error as ProblemDetail) : undefined
  throw new ApiError(response.status, problem)
}
