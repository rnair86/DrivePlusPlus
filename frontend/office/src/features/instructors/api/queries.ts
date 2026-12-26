import { infiniteQueryOptions, keepPreviousData, queryOptions } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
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

const PAGE_SIZE = 50

const nextPage = (last: { totalElements: number }, _pages: unknown, page: number) =>
  (page + 1) * PAGE_SIZE < last.totalElements ? page + 1 : undefined

const joinPages = <T extends { userId: string }>({
  pages,
}: {
  pages: { items: T[]; totalElements: number }[]
}) => ({
  items: [
    ...new Map(pages.flatMap((page) => page.items).map((item) => [item.userId, item])).values(),
  ],
  moved: pages.some((page) => page.totalElements !== pages[0]?.totalElements),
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
    select: joinPages,
  })
