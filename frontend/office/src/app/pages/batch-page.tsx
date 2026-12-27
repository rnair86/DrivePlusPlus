import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import {
  batchDetailQuery,
  batchSessionsQuery,
  courseDetailQuery,
} from '@/features/courses/api/queries'
import { AddSessionDialog } from '@/features/courses/ui/session-dialog'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/course'
import { formatDate, formatTime } from '@/shared/lib/dates'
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

const columns = ['Date', 'Start time', 'End time', 'Location', 'Status']

function SessionsTable({ sessions }: { sessions: Session[] }) {
  return (
    <div className="overflow-x-auto rounded-lg border bg-surface max-md:border-0 max-md:bg-transparent">
      {/* Explicit roles: changing the display on phones would otherwise drop them. */}
      <table role="table" aria-label="Sessions" className="w-full text-left max-md:block">
        <thead role="rowgroup" className="bg-surface-muted max-md:sr-only">
          <tr role="row">
            {columns.map((name) => (
              <th
                key={name}
                role="columnheader"
                scope="col"
                className="h-(--row-height) px-4 text-(length:--font-size-label) font-medium text-text-muted max-[1200px]:px-2"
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
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function Sessions({ batch }: { batch: Batch }) {
  const { data, error, refetch } = useQuery(batchSessionsQuery(batch.id))
  const [adding, setAdding] = useState(false)

  return (
    <section aria-labelledby="sessions-heading" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="sessions-heading" className="text-base font-semibold">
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
          <SessionsTable sessions={data} />
        )
      ) : error ? (
        <ErrorState
          message={loadError(error, 'The sessions were')}
          onRetry={() => void refetch()}
        />
      ) : (
        <LoadingRows label="Loading sessions…" />
      )}
      {adding && <AddSessionDialog batch={batch} onClose={() => setAdding(false)} />}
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
