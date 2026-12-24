import { useMutation, useQueryClient } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
import type { components } from '@/shared/api/generated/user'
import { unwrap } from '@/shared/api/unwrap'

export function useRegisterStudent() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (body: components['schemas']['RegisterStudentRequest']) =>
      unwrap(await userApi.POST('/api/v1/students', { body })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['students'] })
    },
  })
}
