import { useMutation, useQueryClient } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
import type { components } from '@/shared/api/generated/user'
import { unwrap } from '@/shared/api/unwrap'
import { studentDetailQuery } from './queries'

export function useRegisterStudent() {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (body: components['schemas']['RegisterStudentRequest']) =>
      unwrap(await userApi.POST('/api/v1/students', { body })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['students'] })
    },
  })
}

export function useUpdateStudent(id: string) {
  const client = useQueryClient()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (body: components['schemas']['UpdateStudentProfileRequest']) =>
      unwrap(await userApi.PUT('/api/v1/students/{id}', { params: { path: { id } }, body })),
    onSuccess: (student) => {
      // The record shows the saved values at once, not the cached ones while it refetches.
      client.setQueryData(studentDetailQuery(id).queryKey, student)
      void client.invalidateQueries({ queryKey: ['students'] })
    },
  })
}
