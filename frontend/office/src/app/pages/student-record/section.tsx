import type { UseQueryResult } from '@tanstack/react-query'
import { useId, type ReactNode } from 'react'
import { ApiError } from '@/shared/api/errors'
import { cn } from '@/shared/lib/utils'
import { Card } from '@/shared/ui/card'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'

export function Section({ title, children }: { title: string; children: ReactNode }) {
  const heading = useId()
  return (
    <Card role="region" aria-labelledby={heading} className="min-w-0 gap-4">
      <h2 id={heading} className="text-base font-semibold">
        {title}
      </h2>
      {children}
    </Card>
  )
}

export const loadError = (error: Error, what: string) =>
  error instanceof ApiError && error.status === 403
    ? 'You do not have access to this.'
    : `${what} not loaded. Check your connection and try again.`

/** A section's list: loading, failed, empty or shown. A failed refetch keeps what is on screen. */
export function ListBody<T>({
  query: { data, error, refetch },
  what,
  empty,
  children,
}: {
  query: UseQueryResult<T[]>
  /** Starts the failure sentence, such as "The tests were". */
  what: string
  empty: ReactNode
  children: (items: T[]) => ReactNode
}) {
  if (!data) {
    if (!error) return <LoadingRows label="Loading…" />
    return (
      // Already inside a card, so no border of its own.
      <ErrorState
        className="border-0 bg-transparent p-0"
        message={loadError(error, what)}
        onRetry={() => void refetch()}
      />
    )
  }
  return data.length === 0 ? empty : children(data)
}

export function Field({
  label,
  className,
  children,
}: {
  label: string
  className?: string
  children: ReactNode
}) {
  return (
    <div className={cn('min-w-0', className)}>
      <dt className="text-(length:--font-size-label) text-text-muted">{label}</dt>
      <dd className="wrap-anywhere">{children}</dd>
    </div>
  )
}
