import { useMutation, useQueryClient } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
import type { components } from '@/shared/api/generated/user'
import { unwrap } from '@/shared/api/unwrap'

export function useRegisterInstructor() {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (body: components['schemas']['RegisterInstructorRequest']) =>
      unwrap(await userApi.POST('/api/v1/instructors', { body })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['instructors'] })
    },
  })
}
