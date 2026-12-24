import { queryOptions } from '@tanstack/react-query'
import { courseApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'

export const studentEnrolmentsQuery = (studentId: string) =>
  queryOptions({
    queryKey: ['enrolments', 'byStudent', studentId],
    queryFn: async ({ signal }) =>
      unwrap(
        await courseApi.GET('/api/v1/enrollments', {
          params: { query: { studentId } },
          signal,
        }),
      ),
  })
