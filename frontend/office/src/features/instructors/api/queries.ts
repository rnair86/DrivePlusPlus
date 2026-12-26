import { infiniteQueryOptions, keepPreviousData, queryOptions } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
import { joinPages, nextPage, PAGE_SIZE } from '@/shared/api/paging'
import { unwrap } from '@/shared/api/unwrap'
import type { InstructorListSearch } from '../model/search'

export const instructorDetailQuery = (id: string) =>
  queryOptions({
    queryKey: ['instructors', 'detail', id],
    queryFn: async ({ signal }) =>
      unwrap(await userApi.GET('/api/v1/instructors/{id}', { params: { path: { id } }, signal })),
  })

export const instructorListQuery = (search: InstructorListSearch) =>
  queryOptions({
    queryKey: ['instructors', 'list', search],
    queryFn: async ({ signal }) =>
      unwrap(
        await userApi.GET('/api/v1/instructors', {
          params: { query: { q: search.q || undefined, page: search.page - 1, size: 20 } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  })

export const instructorInfiniteQuery = () =>
  infiniteQueryOptions({
    queryKey: ['instructors', 'infinite'],
    queryFn: async ({ pageParam, signal }) =>
      unwrap(
        await userApi.GET('/api/v1/instructors', {
          params: { query: { page: pageParam, size: PAGE_SIZE } },
          signal,
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: nextPage,
    select: joinPages('userId'),
  })
