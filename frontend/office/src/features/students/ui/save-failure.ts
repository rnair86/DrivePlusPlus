import { ApiError } from '@/shared/api/errors'
import { guardianMissing } from '../model/register'

export function saveFailureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:minor-missing-guardian') return guardianMissing
  if (status === 400) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The student was not saved. Check your connection and try again.'
}
