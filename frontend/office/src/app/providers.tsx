import { QueryClientProvider } from '@tanstack/react-query'
import type { CSSProperties, ReactNode } from 'react'
import { Toaster } from 'sonner'
import { queryClient } from '@/shared/api/query-client'

const toastColors = {
  '--normal-bg': 'var(--color-surface-overlay)',
  '--normal-text': 'var(--color-text)',
  '--normal-border': 'var(--color-border)',
} as CSSProperties

export function Providers({ children }: { children: ReactNode }) {
  return (
    <QueryClientProvider client={queryClient}>
      {children}
      <Toaster style={toastColors} toastOptions={{ duration: 5000 }} />
    </QueryClientProvider>
  )
}
