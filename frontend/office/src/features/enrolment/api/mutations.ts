import { useMutation, useQueryClient } from '@tanstack/react-query'
import { courseApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'

export function useEnrollStudent(studentId: string) {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async (batchId: string) =>
      unwrap(await courseApi.POST('/api/v1/enrollments', { body: { studentId, batchId } })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['enrolments', 'byStudent', studentId] })
      void client.invalidateQueries({ queryKey: ['invoices', 'byStudent', studentId] })
    },
    // After a refusal too: a full or closed batch has to show as such.
    onSettled: () => {
      void client.invalidateQueries({ queryKey: ['batches'] })
    },
  })
}
