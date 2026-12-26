import { useMutation, useQueryClient } from '@tanstack/react-query'
import { courseApi } from '@/shared/api/clients'
import type { components } from '@/shared/api/generated/course'
import { unwrap } from '@/shared/api/unwrap'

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
