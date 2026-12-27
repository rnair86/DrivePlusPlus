import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { CircleAlert, LoaderCircle, Plus } from 'lucide-react'
import { useRef } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'
import { useSetCourseStatus } from '@/features/courses/api/mutations'
import { batchInfiniteQuery, courseDetailQuery } from '@/features/courses/api/queries'
import { TypeChip } from '@/features/courses/ui/type-chip'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/course'
import { formatDate } from '@/shared/lib/dates'
import { formatMoney } from '@/shared/lib/money'
import { opensRow } from '@/shared/lib/row-click'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { StatusBadge, type Status } from '@/shared/ui/status-badge'
import { InfiniteList } from './infinite-list'
import { InstructorName } from './student-record/instructor-name'
import { Field, loadError } from './student-record/section'

type Course = components['schemas']['CourseResponse']
type Batch = components['schemas']['BatchResponse']

// Under 768px each row stacks, and every value carries its column name.
const cell =
  'px-4 max-[1200px]:px-2 h-(--row-height) max-md:flex max-md:h-auto max-md:items-center max-md:justify-between max-md:gap-3 max-md:px-0 max-md:py-1 max-md:text-right max-md:before:shrink-0 max-md:before:text-text-muted max-md:before:content-[attr(data-label)]'

const columns = [
  { name: 'Start date' },
  { name: 'End date' },
  { name: 'Instructor' },
  { name: 'Capacity', numeric: true },
  { name: 'Seats left', numeric: true },
  { name: 'Status' },
]

function BatchTable({ batches }: { batches: Batch[] }) {
  const navigate = useNavigate()

  return (
    <div className="overflow-x-auto rounded-lg border bg-surface max-md:border-0 max-md:bg-transparent">
      {/* Explicit roles: changing the display on phones would otherwise drop them. */}
      <table role="table" aria-label="Batches" className="w-full text-left max-md:block">
        <thead role="rowgroup" className="bg-surface-muted max-md:sr-only">
          <tr role="row">
            {columns.map(({ name, numeric }) => (
              <th
                key={name}
                role="columnheader"
                scope="col"
                className={`h-(--row-height) px-4 text-(length:--font-size-label) font-medium text-text-muted max-[1200px]:px-2 ${numeric ? 'text-right whitespace-nowrap' : ''}`}
              >
                {name}
              </th>
            ))}
          </tr>
        </thead>
        <tbody role="rowgroup" className="max-md:flex max-md:flex-col max-md:gap-2">
          {batches.map((batch) => (
            <tr
              key={batch.id}
              role="row"
              onClick={(event) => opensRow(event) && void navigate(`/batches/${batch.id}`)}
              className="cursor-pointer border-t hover:bg-surface-muted max-md:block max-md:rounded-lg max-md:border max-md:bg-surface max-md:p-(--card-padding)"
            >
              <td role="cell" data-label="Start date" className={`${cell} tabular-nums`}>
                <Link
                  to={`/batches/${batch.id}`}
                  className="font-medium text-primary underline underline-offset-4"
                >
                  {formatDate(batch.startDate)}
                </Link>
              </td>
              <td role="cell" data-label="End date" className={`${cell} tabular-nums`}>
                {formatDate(batch.endDate)}
              </td>
              <td role="cell" data-label="Instructor" className={`${cell} wrap-anywhere`}>
                <InstructorName id={batch.instructorId} />
              </td>
              <td role="cell" data-label="Capacity" className={`${cell} text-right tabular-nums`}>
                {batch.capacity}
              </td>
              <td role="cell" data-label="Seats left" className={`${cell} text-right tabular-nums`}>
                {batch.seatsLeft}
              </td>
              <td role="cell" data-label="Status" className={cell}>
                <StatusBadge status={batch.status as Status} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function Batches({ courseId }: { courseId: string }) {
  const query = useInfiniteQuery(batchInfiniteQuery({ courseId }))

  return (
    <section aria-labelledby="batches-heading" className="flex flex-col gap-3">
      <h2 id="batches-heading" className="text-base font-semibold">
        Batches
      </h2>
      <InfiniteList
        query={query}
        what="The batches were"
        empty="No batches for this course yet."
        more="Show more batches"
      >
        {(batches) => <BatchTable batches={batches} />}
      </InfiniteList>
    </section>
  )
}

function Header({ course }: { course: Course }) {
  const change = useSetCourseStatus(course.id)
  // A second click can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)

  return (
    <div className="flex flex-col items-start gap-3">
      <div className="flex w-full flex-wrap items-center gap-3">
        <div className="flex min-w-0 flex-wrap items-center gap-3">
          <h1 className="min-w-0 text-2xl font-semibold wrap-anywhere">{course.title}</h1>
          <StatusBadge status={course.active ? 'ACTIVE' : 'INACTIVE'} />
        </div>
        <div className="ml-auto flex flex-wrap items-center gap-2">
          {course.active && (
            <Link to={`/courses/${course.id}/batches/new`} className={buttonClass()}>
              <Plus aria-hidden />
              New batch
            </Link>
          )}
          <Link to={`/courses/${course.id}/edit`} className={buttonClass({ variant: 'secondary' })}>
            Edit
          </Link>
          <Button
            variant="secondary"
            className="relative"
            disabled={change.isPending}
            onClick={() => {
              if (sending.current) return
              sending.current = true
              change.mutate(!course.active, {
                onSuccess: ({ active }) => {
                  toast.success(active ? 'Course activated.' : 'Course deactivated.')
                },
                onSettled: () => (sending.current = false),
              })
            }}
          >
            {/* The label stays in place, unseen, so the button keeps its width. */}
            <span className={cn(change.isPending && 'opacity-0')}>
              {course.active ? 'Deactivate course' : 'Activate course'}
            </span>
            {change.isPending && (
              <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />
            )}
          </Button>
        </div>
      </div>
      {change.error && (
        <p
          role="alert"
          className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
        >
          <CircleAlert aria-hidden className="size-4 shrink-0" />
          {change.error instanceof ApiError && change.error.status === 403
            ? 'You do not have access to this.'
            : 'The course was not changed. Check your connection and try again.'}
        </p>
      )}
    </div>
  )
}

function Detail({ course }: { course: Course }) {
  return (
    <>
      <Header course={course} />
      <Card>
        <dl className="grid gap-4 sm:grid-cols-3">
          <Field label="Type">
            <TypeChip type={course.courseType} />
          </Field>
          <Field label="Duration">
            {course.durationHours} {course.durationHours === 1 ? 'hour' : 'hours'}
          </Field>
          <Field label="Price">{formatMoney(course.price)}</Field>
          <Field label="Description" className="border-t pt-4 sm:col-span-3">
            {course.description || '-'}
          </Field>
        </dl>
      </Card>
      <Batches courseId={course.id} />
    </>
  )
}

export function Component() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useQuery(courseDetailQuery(id))

  return (
    <main className="flex flex-col gap-6 p-4 md:p-6">
      {data ? (
        <Detail key={id} course={data} />
      ) : error instanceof ApiError && error.status === 404 ? (
        <div className="flex flex-col items-start gap-3">
          <h1 className="text-2xl font-semibold">Course not found</h1>
          <Link to="/courses" className="text-primary underline underline-offset-4">
            Back to courses
          </Link>
        </div>
      ) : error ? (
        <ErrorState message={loadError(error, 'The course was')} onRetry={() => void refetch()} />
      ) : (
        <LoadingRows label="Loading course…" />
      )}
    </main>
  )
}
