import { QueryClient } from '@tanstack/react-query'
import { reload } from '../lib/reload'
import { ApiError } from './errors'

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      // One retry for a network or server failure; a 4xx answer will not change.
      retry: (failures, error) =>
        failures < 1 && !(error instanceof ApiError && error.status < 500),
    },
  },
})

/** Drops everything read as the previous user and starts over. */
export function resetApp() {
  queryClient.clear()
  reload()
}
