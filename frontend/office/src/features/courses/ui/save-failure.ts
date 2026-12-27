import { ApiError } from '@/shared/api/errors'

export function saveFailureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:invalid-course') {
    return 'The course was not accepted. Check the values and try again.'
  }
  if (status === 400) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The course was not saved. Check your connection and try again.'
}
