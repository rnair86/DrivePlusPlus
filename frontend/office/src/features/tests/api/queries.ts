import { queryOptions } from '@tanstack/react-query'
import { testApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'

export const studentTestsQuery = (studentId: string) =>
  queryOptions({
    queryKey: ['tests', 'byStudent', studentId],
    queryFn: async ({ signal }) =>
      unwrap(await testApi.GET('/api/v1/tests', { params: { query: { studentId } }, signal })),
  })
