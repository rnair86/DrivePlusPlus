import { queryOptions } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'

export const instructorDetailQuery = (id: string) =>
  queryOptions({
    queryKey: ['instructors', 'detail', id],
    queryFn: async ({ signal }) =>
      unwrap(await userApi.GET('/api/v1/instructors/{id}', { params: { path: { id } }, signal })),
  })
