import { queryOptions } from '@tanstack/react-query'
import { appointmentApi } from '@/shared/api/clients'
import { unwrap } from '@/shared/api/unwrap'

export const studentAppointmentsQuery = (studentId: string) =>
  queryOptions({
    queryKey: ['appointments', 'byStudent', studentId],
    queryFn: async ({ signal }) =>
      unwrap(
        await appointmentApi.GET('/api/v1/appointments', {
          params: { query: { studentId } },
          signal,
        }),
      ),
  })
