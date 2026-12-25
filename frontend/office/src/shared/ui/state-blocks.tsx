import { CircleAlert } from 'lucide-react'
import { useEffect, useState, type ReactNode } from 'react'
import { cn } from '@/shared/lib/utils'
import { Button } from './button'

const block = 'flex flex-col items-start gap-3 rounded-lg border bg-surface p-(--card-padding)'

/** Skeleton rows, held back for 300ms so a quick answer does not flash them. */
export function LoadingRows({ label }: { label: string }) {
  const [shown, setShown] = useState(false)
  useEffect(() => {
    const timer = setTimeout(() => setShown(true), 300)
    return () => clearTimeout(timer)
  }, [])

  return (
    <div role="status">
      {shown && (
        <div className="flex flex-col gap-px overflow-hidden rounded-lg border bg-surface">
          <span className="sr-only">{label}</span>
          {Array.from({ length: 5 }, (_, i) => (
            <div key={i} aria-hidden className="flex h-(--row-height) items-center px-4">
              <div className="h-4 w-full rounded-sm bg-surface-muted motion-safe:animate-pulse" />
            </div>
          ))}
        </div>
      )}
    </div>
  )
}

/** Nothing to show: says so and offers the next action, if any, as `children`. */
export function EmptyState({ message, children }: { message: string; children?: ReactNode }) {
  return (
    <div className={block}>
      <p role="status" className="wrap-anywhere">
        {message}
      </p>
      {children}
    </div>
  )
}

export function ErrorState({
  message,
  onRetry,
  retryDisabled,
  className,
}: {
  message: string
  onRetry: () => void
  retryDisabled?: boolean
  className?: string
}) {
  return (
    <div className={cn(block, className)}>
      <p role="alert" className="flex items-center gap-2 text-error-text">
        <CircleAlert aria-hidden className="size-4 shrink-0" />
        {message}
      </p>
      <Button type="button" variant="secondary" disabled={retryDisabled} onClick={onRetry}>
        Try again
      </Button>
    </div>
  )
}
