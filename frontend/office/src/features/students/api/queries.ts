import { keepPreviousData, queryOptions } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'
import type { StudentListSearch } from '../model/search'

export const studentListQuery = (search: StudentListSearch) =>
  queryOptions({
    queryKey: ['students', 'list', search],
    queryFn: async ({ signal }) =>
      unwrap(
        await userApi.GET('/api/v1/students', {
          params: { query: { q: search.q || undefined, page: search.page - 1, size: 20 } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  })

export const studentDetailQuery = (id: string) =>
  queryOptions({
    queryKey: ['students', 'detail', id],
    queryFn: async ({ signal }) =>
      unwrap(await userApi.GET('/api/v1/students/{id}', { params: { path: { id } }, signal })),
  })
