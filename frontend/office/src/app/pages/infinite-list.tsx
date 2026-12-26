import type { UseInfiniteQueryResult } from '@tanstack/react-query'
import { LoaderCircle } from 'lucide-react'
import type { ReactNode } from 'react'
import { cn } from '@/shared/lib/utils'
import { Button } from '@/shared/ui/button'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { loadError } from './student-record/section'

/** A paged list: loading, failed, empty or shown. A failed refetch keeps what is on screen. */
export function InfiniteList<T>({
  query,
  what,
  empty,
  more,
  busy,
  children,
}: {
  query: UseInfiniteQueryResult<{ items: T[]; moved: boolean }>
  /** Starts the failure sentence, such as "The batches were". */
  what: string
  empty: string
  /** The label of the button that loads the next page. */
  more: string
  /** Something else is being sent: load nothing meanwhile. */
  busy?: boolean
  children: (items: T[], state: { hasNextPage: boolean; moved: boolean }) => ReactNode
}) {
  const { data, error, refetch, hasNextPage, isFetching, fetchNextPage } = query
  const { isFetchingNextPage, isFetchNextPageError } = query
  // Asking again while anything is loading would cancel that request.
  const waiting = busy || isFetching
  const loadMore = async () => {
    const next = await fetchNextPage()
    // Reload what is shown, which picks up a row that moved to an earlier page.
    if (next.data?.moved) await refetch()
  }
  if (data) {
    if (data.items.length === 0) return <p role="status">{empty}</p>
    return (
      <div className="flex flex-col gap-3">
        {children(data.items, { hasNextPage, moved: data.moved })}
        {isFetchNextPageError && error ? (
          <ErrorState
            message={loadError(error, what)}
            retryDisabled={waiting}
            onRetry={() => void loadMore()}
          />
        ) : data.moved && !isFetching ? (
          // The reload failed, or the list changed again during it.
          <ErrorState
            message="The list changed while it was loading."
            retryDisabled={waiting}
            onRetry={() => void refetch()}
          />
        ) : (
          hasNextPage && (
            <Button
              type="button"
              variant="secondary"
              className="relative self-start"
              disabled={waiting}
              onClick={() => void loadMore()}
            >
              <span className={cn(isFetchingNextPage && 'opacity-0')}>{more}</span>
              {isFetchingNextPage && (
                <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />
              )}
            </Button>
          )
        )}
      </div>
    )
  }
  if (!error) return <LoadingRows label="Loading…" />
  return <ErrorState message={loadError(error, what)} onRetry={() => void refetch()} />
}
