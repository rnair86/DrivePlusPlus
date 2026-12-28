import { useMutation, useQueryClient } from '@tanstack/react-query'
import { userApi } from '@/shared/api/clients'
import type { components } from '@/shared/api/generated/user'
import { unwrap } from '@/shared/api/unwrap'

type AccountStatus = components['schemas']['AccountStatus']

export function useSetAccountStatus(queryKey: readonly unknown[]) {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async ({ id, status }: { id: string; status: AccountStatus }) =>
      unwrap(
        await userApi.PATCH('/api/v1/users/{id}/status', {
          params: { path: { id } },
          body: { status },
        }),
      ),
    onSuccess: () => {
      // The record and its list share this root, so the person refetches and the list is stale.
      void client.invalidateQueries({ queryKey })
    },
  })
}
