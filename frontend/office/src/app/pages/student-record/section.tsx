import type { UseQueryResult } from '@tanstack/react-query'
import { CircleAlert } from 'lucide-react'
import { useId, type ReactNode } from 'react'
import { ApiError } from '@/shared/api/errors'
import { cn } from '@/shared/lib/utils'
import { Button } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { LoadingRows } from '@/shared/ui/state-blocks'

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

export function LoadFailed({ message, onRetry }: { message: string; onRetry: () => void }) {
  return (
    <div className="flex flex-col items-start gap-3">
      <p role="alert" className="flex items-center gap-2 text-error-text">
        <CircleAlert aria-hidden className="size-4 shrink-0" />
        {message}
      </p>
      <Button variant="secondary" onClick={onRetry}>
        Try again
      </Button>
    </div>
  )
}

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
    return <LoadFailed message={loadError(error, what)} onRetry={() => void refetch()} />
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
