import { useQuery } from '@tanstack/react-query'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { Dialog } from 'radix-ui'
import { useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { toast } from 'sonner'
import { useCancelSession } from '@/features/courses/api/mutations'
import {
  batchDetailQuery,
  batchSessionsQuery,
  courseDetailQuery,
} from '@/features/courses/api/queries'
import { SessionDialog } from '@/features/courses/ui/session-dialog'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/course'
import { formatDate, formatTime } from '@/shared/lib/dates'
import { cn } from '@/shared/lib/utils'
import { Button } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { StatusBadge, type Status } from '@/shared/ui/status-badge'
import { InstructorName } from './student-record/instructor-name'
import { Field, loadError } from './student-record/section'

type Batch = components['schemas']['BatchResponse']
type Session = components['schemas']['SessionResponse']

const linkClass =
  'text-primary underline underline-offset-4 transition-colors duration-150 [@media(hover:hover)]:hover:text-primary-hover active:opacity-80'

// Under 768px each row stacks, and every value carries its column name.
const cell =
  'px-4 max-[1200px]:px-2 h-(--row-height) max-md:flex max-md:h-auto max-md:items-center max-md:justify-between max-md:gap-3 max-md:px-0 max-md:py-1 max-md:text-right max-md:before:shrink-0 max-md:before:text-text-muted max-md:before:content-[attr(data-label)]'

const columns = [
  { name: 'Date' },
  { name: 'Start time' },
  { name: 'End time' },
  { name: 'Location' },
  { name: 'Status' },
  { name: 'Actions', align: 'text-right' },
]

function SessionsTable({
  sessions,
  onMove,
  onCancel,
}: {
  sessions: Session[]
  onMove: (session: Session) => void
  onCancel: (session: Session) => void
}) {
  return (
    <div className="overflow-x-auto rounded-lg border bg-surface max-md:border-0 max-md:bg-transparent">
      {/* Explicit roles: changing the display on phones would otherwise drop them. */}
      <table role="table" aria-label="Sessions" className="w-full text-left max-md:block">
        <thead role="rowgroup" className="bg-surface-muted max-md:sr-only">
          <tr role="row">
            {columns.map(({ name, align }) => (
              <th
                key={name}
                role="columnheader"
                scope="col"
                className={`h-(--row-height) px-4 text-(length:--font-size-label) font-medium text-text-muted max-[1200px]:px-2 ${align ?? ''}`}
              >
                {name}
              </th>
            ))}
          </tr>
        </thead>
        <tbody role="rowgroup" className="max-md:flex max-md:flex-col max-md:gap-2">
          {sessions.map((session) => (
            <tr
              key={session.id}
              role="row"
              className="border-t max-md:block max-md:rounded-lg max-md:border max-md:bg-surface max-md:p-(--card-padding)"
            >
              <td role="cell" data-label="Date" className={`${cell} tabular-nums`}>
                {formatDate(session.sessionDate)}
              </td>
              <td role="cell" data-label="Start time" className={`${cell} tabular-nums`}>
                {formatTime(session.startTime)}
              </td>
              <td role="cell" data-label="End time" className={`${cell} tabular-nums`}>
                {formatTime(session.endTime)}
              </td>
              <td role="cell" data-label="Location" className={`${cell} wrap-anywhere`}>
                {session.location?.trim() || '-'}
              </td>
              <td role="cell" data-label="Status" className={cell}>
                <StatusBadge status={session.status as Status} />
              </td>
              <td
                role="cell"
                data-label={session.status === 'PLANNED' ? 'Actions' : undefined}
                className={`${cell} text-right ${session.status === 'PLANNED' ? '' : 'max-md:hidden'}`}
              >
                {session.status === 'PLANNED' && (
                  <div className="inline-flex items-center gap-1">
                    <Button
                      type="button"
                      variant="ghost"
                      aria-label={`Move session on ${formatDate(session.sessionDate)} at ${formatTime(session.startTime)}`}
                      onClick={() => onMove(session)}
                    >
                      Move
                    </Button>
                    <Button
                      type="button"
                      variant="ghost"
                      className="text-error-text hover:bg-error-bg active:bg-error-bg"
                      aria-label={`Cancel session on ${formatDate(session.sessionDate)} at ${formatTime(session.startTime)}`}
                      onClick={() => onCancel(session)}
                    >
                      Cancel
                    </Button>
                  </div>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function cancelFailureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:session-not-planned') return 'This session is no longer planned.'
  if (status === 404) return 'This session was not found.'
  if (status === 400 || status === 409 || status === 422) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The session was not cancelled. Check your connection and try again.'
}

function CancelSessionDialog({
  batchId,
  session,
  onClose,
  focusAfterCancel,
}: {
  batchId: string
  session: Session
  onClose: () => void
  focusAfterCancel: () => void
}) {
  const cancellation = useCancelSession(batchId)
  // A second confirm can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)
  const cancelled = useRef(false)
  const [opener] = useState(() => document.activeElement as HTMLElement | null)
  const pending = cancellation.isPending
  const date = formatDate(session.sessionDate)
  const start = formatTime(session.startTime)
  const end = formatTime(session.endTime)

  function close() {
    if (pending) return
    onClose()
  }

  function confirm() {
    if (sending.current) return
    sending.current = true
    cancellation.mutate(session.id, {
      onSuccess: () => {
        cancelled.current = true
        toast.success('Session cancelled.')
        onClose()
      },
      onError: () => {
        sending.current = false
      },
    })
  }

  return (
    <Dialog.Root open onOpenChange={(open) => !open && close()}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-40 bg-black/45 data-[state=open]:animate-in data-[state=open]:fade-in-0 dark:bg-black/65" />
        <Dialog.Content
          onCloseAutoFocus={(event) => {
            event.preventDefault()
            if (cancelled.current || !opener?.isConnected) focusAfterCancel()
            else opener.focus()
          }}
          className="fixed top-1/2 left-1/2 z-50 flex max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-md -translate-x-1/2 -translate-y-1/2 flex-col gap-5 overflow-y-auto overscroll-contain rounded-lg bg-popover p-6 text-popover-foreground shadow-[0_12px_32px_rgb(0_0_0/0.18)] data-[state=open]:animate-in data-[state=open]:duration-180 data-[state=open]:fade-in-0 data-[state=open]:motion-safe:zoom-in-95 dark:border dark:shadow-none"
        >
          <Dialog.Title className="text-xl font-semibold">Cancel session?</Dialog.Title>
          <Dialog.Description className="text-sm text-text-muted">
            The session on {date}, from {start} to {end}, will be cancelled. Enrolled students will
            be notified.
          </Dialog.Description>
          {cancellation.error && (
            <p
              role="alert"
              className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
            >
              <CircleAlert aria-hidden className="size-4 shrink-0" />
              {cancelFailureMessage(cancellation.error)}
            </p>
          )}
          <div className="flex justify-end gap-2" onMouseDown={(event) => event.preventDefault()}>
            <Button type="button" variant="secondary" onClick={close} disabled={pending}>
              Keep session
            </Button>
            <Button
              type="button"
              variant="destructive"
              onClick={confirm}
              disabled={pending}
              className="relative"
            >
              {/* The label stays in place, unseen, so the button keeps its width. */}
              <span className={cn(pending && 'opacity-0')}>Cancel session</span>
              {pending && (
                <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />
              )}
            </Button>
          </div>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  )
}

function Sessions({ batch }: { batch: Batch }) {
  const { data, error, refetch } = useQuery(batchSessionsQuery(batch.id))
  const [adding, setAdding] = useState(false)
  const [moving, setMoving] = useState<Session>()
  const [cancelling, setCancelling] = useState<Session>()
  const heading = useRef<HTMLHeadingElement>(null)

  return (
    <section aria-labelledby="sessions-heading" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 ref={heading} id="sessions-heading" tabIndex={-1} className="text-base font-semibold">
          Sessions
        </h2>
        <Button type="button" onClick={() => setAdding(true)}>
          Add session
        </Button>
      </div>
      {data ? (
        data.length === 0 ? (
          <p role="status">No sessions scheduled for this batch yet.</p>
        ) : (
          <SessionsTable sessions={data} onMove={setMoving} onCancel={setCancelling} />
        )
      ) : error ? (
        <ErrorState
          message={loadError(error, 'The sessions were')}
          onRetry={() => void refetch()}
        />
      ) : (
        <LoadingRows label="Loading sessions…" />
      )}
      {adding && <SessionDialog batch={batch} onClose={() => setAdding(false)} />}
      {moving && (
        <SessionDialog
          key={moving.id}
          batch={batch}
          session={moving}
          onClose={() => setMoving(undefined)}
          focusAfterClose={() => heading.current?.focus()}
        />
      )}
      {cancelling && (
        <CancelSessionDialog
          key={cancelling.id}
          batchId={batch.id}
          session={cancelling}
          onClose={() => setCancelling(undefined)}
          focusAfterCancel={() => heading.current?.focus()}
        />
      )}
    </section>
  )
}

function Detail({ batch }: { batch: Batch }) {
  const course = useQuery(courseDetailQuery(batch.courseId))
  const startLabel = formatDate(batch.startDate)
  const heading = course.data
    ? `${course.data.title}, starts ${startLabel}`
    : `Batch, starts ${startLabel}`

  return (
    <>
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="min-w-0 text-2xl font-semibold wrap-anywhere">{heading}</h1>
        <StatusBadge status={batch.status as Status} />
      </div>
      <Card>
        <dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          <Field label="Course">
            <Link to={`/courses/${batch.courseId}`} className={linkClass}>
              {course.data ? course.data.title : course.error ? 'Course not loaded' : 'Loading…'}
            </Link>
          </Field>
          <Field label="Instructor">
            <InstructorName id={batch.instructorId} />
          </Field>
          <Field label="Start date">
            <span className="tabular-nums">{startLabel}</span>
          </Field>
          <Field label="End date">
            <span className="tabular-nums">{formatDate(batch.endDate)}</span>
          </Field>
          <Field label="Capacity">
            <span className="tabular-nums">{batch.capacity}</span>
          </Field>
          <Field label="Seats left">
            <span className="tabular-nums">{batch.seatsLeft}</span>
          </Field>
        </dl>
      </Card>
      <Sessions batch={batch} />
    </>
  )
}

export function Component() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useQuery(batchDetailQuery(id))

  return (
    <main className="flex flex-col gap-6 p-4 md:p-6">
      {data ? (
        <Detail key={id} batch={data} />
      ) : error instanceof ApiError && error.status === 404 ? (
        <div className="flex flex-col items-start gap-3">
          <h1 className="text-2xl font-semibold">Batch not found</h1>
          <Link to="/courses" className={linkClass}>
            Back to courses
          </Link>
        </div>
      ) : error ? (
        <ErrorState message={loadError(error, 'The batch was')} onRetry={() => void refetch()} />
      ) : (
        <LoadingRows label="Loading batch…" />
      )}
    </main>
  )
}
