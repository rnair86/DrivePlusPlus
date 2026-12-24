import { queryOptions } from '@tanstack/react-query'
import { paymentApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'

export const studentInvoicesQuery = (studentId: string) =>
  queryOptions({
    queryKey: ['invoices', 'byStudent', studentId],
    queryFn: async ({ signal }) =>
      unwrap(
        await paymentApi.GET('/api/v1/invoices', { params: { query: { studentId } }, signal }),
      ),
  })
