import { infiniteQueryOptions, keepPreviousData, queryOptions } from '@tanstack/react-query'
import { courseApi } from '@/shared/api/clients'
import type { paths } from '@/shared/api/generated/course'
import { joinPages, nextPage, PAGE_SIZE } from '@/shared/api/paging'
import { unwrap } from '@/shared/api/unwrap'
import type { CourseListSearch } from '../model/search'

type CourseListParams = NonNullable<paths['/api/v1/courses']['get']['parameters']['query']>
type BatchListParams = NonNullable<paths['/api/v1/batches']['get']['parameters']['query']>

export const courseListQuery = (search: CourseListSearch) =>
  queryOptions({
    queryKey: ['courses', 'list', search],
    queryFn: async ({ signal }) =>
      unwrap(
        await courseApi.GET('/api/v1/courses', {
          params: { query: { page: search.page - 1, size: 20 } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  })

export const courseDetailQuery = (id: string) =>
  queryOptions({
    queryKey: ['courses', 'detail', id],
    queryFn: async ({ signal }) =>
      unwrap(await courseApi.GET('/api/v1/courses/{id}', { params: { path: { id } }, signal })),
  })

export const batchDetailQuery = (id: string) =>
  queryOptions({
    queryKey: ['batches', 'detail', id],
    queryFn: async ({ signal }) =>
      unwrap(await courseApi.GET('/api/v1/batches/{id}', { params: { path: { id } }, signal })),
  })

export const batchSessionsQuery = (id: string) =>
  queryOptions({
    queryKey: ['batches', 'sessions', id],
    queryFn: async ({ signal }) =>
      unwrap(
        await courseApi.GET('/api/v1/batches/{id}/sessions', { params: { path: { id } }, signal }),
      ),
  })

const joinById = joinPages('id')

export const courseInfiniteQuery = (params: Omit<CourseListParams, 'page' | 'size'>) =>
  infiniteQueryOptions({
    queryKey: ['courses', 'infinite', params],
    queryFn: async ({ pageParam, signal }) =>
      unwrap(
        await courseApi.GET('/api/v1/courses', {
          params: { query: { ...params, page: pageParam, size: PAGE_SIZE } },
          signal,
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: nextPage,
    select: joinById,
  })

export const batchInfiniteQuery = (params: Omit<BatchListParams, 'page' | 'size'>) =>
  infiniteQueryOptions({
    queryKey: ['batches', 'infinite', params],
    queryFn: async ({ pageParam, signal }) =>
      unwrap(
        await courseApi.GET('/api/v1/batches', {
          params: { query: { ...params, page: pageParam, size: PAGE_SIZE } },
          signal,
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: nextPage,
    select: joinById,
  })
