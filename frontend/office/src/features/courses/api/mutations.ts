import { useMutation, useQueryClient } from '@tanstack/react-query'
import { courseApi } from '@/shared/api/clients'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/course'
import { unwrap } from '@/shared/api/unwrap'
import { batchSessionsQuery, courseDetailQuery } from './queries'

export function useCreateCourse() {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (body: components['schemas']['CreateCourseRequest']) =>
      unwrap(await courseApi.POST('/api/v1/courses', { body })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['courses'] })
    },
  })
}

export function useUpdateCourse(id: string) {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (body: components['schemas']['CreateCourseRequest']) =>
      unwrap(await courseApi.PUT('/api/v1/courses/{id}', { params: { path: { id } }, body })),
    onSuccess: (course) => {
      // The detail page shows the saved values at once, not the cached ones while it refetches.
      client.setQueryData(courseDetailQuery(id).queryKey, course)
      void client.invalidateQueries({ queryKey: ['courses'] })
    },
  })
}

export function useCreateBatch() {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (body: components['schemas']['CreateBatchRequest']) =>
      unwrap(await courseApi.POST('/api/v1/batches', { body })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['batches'] })
    },
  })
}

export function useAddSession(batchId: string) {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (body: components['schemas']['ScheduleSessionRequest']) =>
      unwrap(
        await courseApi.POST('/api/v1/batches/{id}/sessions', {
          params: { path: { id: batchId } },
          body,
        }),
      ),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: batchSessionsQuery(batchId).queryKey })
    },
  })
}

export function useMoveSession(batchId: string) {
  const client = useQueryClient()
  const sessionsKey = batchSessionsQuery(batchId).queryKey
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async ({
      sessionId,
      body,
    }: {
      sessionId: string
      body: components['schemas']['RescheduleSessionRequest']
    }) =>
      unwrap(
        await courseApi.PUT('/api/v1/batches/{id}/sessions/{sessionId}', {
          params: { path: { id: batchId, sessionId } },
          body,
        }),
      ),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: sessionsKey })
    },
    onError: (error) => {
      // The session changed elsewhere; refresh the list so the row shows its real status.
      if (error instanceof ApiError && error.problem?.type === 'urn:dpp:session-not-planned') {
        void client.invalidateQueries({ queryKey: sessionsKey })
      }
    },
  })
}

export function useCancelSession(batchId: string) {
  const client = useQueryClient()
  const sessionsKey = batchSessionsQuery(batchId).queryKey
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (sessionId: string) =>
      unwrap(
        await courseApi.DELETE('/api/v1/batches/{id}/sessions/{sessionId}', {
          params: { path: { id: batchId, sessionId } },
        }),
      ),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: sessionsKey })
    },
    onError: (error) => {
      // The session changed elsewhere; refresh the list so the row shows its real status.
      if (error instanceof ApiError && error.problem?.type === 'urn:dpp:session-not-planned') {
        void client.invalidateQueries({ queryKey: sessionsKey })
      }
    },
  })
}

export function useSetCourseStatus(id: string) {
  const client = useQueryClient()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (active: boolean) =>
      unwrap(
        await courseApi.PATCH('/api/v1/courses/{id}/status', {
          params: { path: { id } },
          body: { active },
        }),
      ),
    onSuccess: (course) => {
      // The page shows the new status at once, not the cached one while it refetches.
      client.setQueryData(courseDetailQuery(id).queryKey, course)
      void client.invalidateQueries({ queryKey: ['courses'] })
    },
  })
}
