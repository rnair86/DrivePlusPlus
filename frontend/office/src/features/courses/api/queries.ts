import { queryOptions } from '@tanstack/react-query'
import { courseApi } from '@/shared/api/clients'
import type { paths } from '@/shared/api/generated/course'
import { unwrap } from '@/shared/api/unwrap'

type CourseListParams = NonNullable<paths['/api/v1/courses']['get']['parameters']['query']>
type BatchListParams = NonNullable<paths['/api/v1/batches']['get']['parameters']['query']>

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

export const courseListQuery = (params: CourseListParams) =>
  queryOptions({
    queryKey: ['courses', 'list', params],
    queryFn: async ({ signal }) =>
      unwrap(await courseApi.GET('/api/v1/courses', { params: { query: params }, signal })),
  })

export const batchListQuery = (params: BatchListParams) =>
  queryOptions({
    queryKey: ['batches', 'list', params],
    queryFn: async ({ signal }) =>
      unwrap(await courseApi.GET('/api/v1/batches', { params: { query: params }, signal })),
  })
