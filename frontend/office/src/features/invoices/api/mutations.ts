import { useMutation, useQueryClient } from '@tanstack/react-query'
import { paymentApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'
import type { Payment } from '../model/payment'

export function useRecordPayment() {
  const client = useQueryClient()
  return useMutation({
    // Offline must fail at once; the default pauses the write and sends it later.
    networkMode: 'always',
    mutationFn: async ({ invoiceId, key, ...body }: Payment & { invoiceId: string; key: string }) =>
      unwrap(
        await paymentApi.POST('/api/v1/invoices/{id}/payments', {
          params: { path: { id: invoiceId }, header: { 'Idempotency-Key': key } },
          body,
        }),
      ),
    // After a failure too: a lost answer may have been saved, and the page can be left without Close.
    onSettled: () => void client.invalidateQueries({ queryKey: ['invoices'] }),
  })
}
