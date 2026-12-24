import { useInfiniteQuery, useQuery, type UseInfiniteQueryResult } from '@tanstack/react-query'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { useState, type ReactNode } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'
import { batchInfiniteQuery, courseInfiniteQuery } from '@/features/courses/api/queries'
import { useEnrollStudent } from '@/features/enrolment/api/mutations'
import { studentDetailQuery } from '@/features/students/api/queries'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/user'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { StepIndicator } from '@/shared/ui/step-indicator'
import { BatchOptions } from './enrol-student/batch-options'
import { CourseOptions } from './enrol-student/course-options'
import { loadError } from './student-record/section'

type Student = components['schemas']['StudentResponse']

const closed = 'This batch is no longer open for enrolment.'

// A Map, so a type such as "toString" finds nothing.
const refusals = new Map([
  ['urn:dpp:batch-full', 'This batch is full. Choose another batch.'],
  ['urn:dpp:already-enrolled', 'This student is already enrolled in this batch.'],
  ['urn:dpp:batch-not-scheduled', closed],
  ['urn:dpp:inactive-course', 'This course is no longer active.'],
])

function failureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  const refusal = refusals.get(problem?.type ?? '')
  if (refusal) return refusal
  if (status === 409) return 'This batch is full or the student is already in it.'
  if (status === 404) return closed
  if (status === 400) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The enrolment was not saved. Check your connection and try again.'
}

/** One step's list: loading, failed, empty or shown. A failed refetch keeps what is on screen. */
function Choices<T>({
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
  /** An enrolment is being sent. */
  busy: boolean
  children: (items: T[]) => ReactNode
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
        {children(data.items)}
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

function Step({ title, hint, children }: { title: string; hint?: string; children: ReactNode }) {
  return (
    <fieldset className="min-w-0">
      <legend className="text-base font-semibold">{title}</legend>
      <p className="mb-3 text-xs text-text-muted empty:mb-0 empty:h-3">{hint}</p>
      {children}
    </fieldset>
  )
}

function Enrol({ student }: { student: Student }) {
  // Set by the register page. History state, so not ours to trust.
  const state = useLocation().state as { fromRegister?: unknown } | null
  const fromRegister = state?.fromRegister === true

  const navigate = useNavigate()
  const enrolment = useEnrollStudent(student.userId)
  const busy = enrolment.isPending

  const [courseId, setCourseId] = useState<string | null>(null)
  const [batchId, setBatchId] = useState<string | null>(null)
  const courses = useInfiniteQuery(courseInfiniteQuery({ activeOnly: true }))
  const batches = useInfiniteQuery({
    ...batchInfiniteQuery({ courseId: courseId ?? '', status: 'SCHEDULED' }),
    enabled: courseId !== null,
  })
  const course = courses.data?.items.find((item) => item.id === courseId)
  // Looked up each time: a batch that filled up or left the list can no longer be sent.
  const chosen = batches.data?.items.find((batch) => batch.id === batchId && batch.seatsLeft > 0)

  // Nothing moves while saving: resetting then would drop the answer to what was sent.
  const selectCourse = (id: string) => {
    if (busy) return
    enrolment.reset()
    setCourseId(id)
    setBatchId(null)
  }
  const selectBatch = (id: string) => {
    if (busy) return
    enrolment.reset()
    setBatchId(id)
  }

  const submit = () => {
    if (!chosen || busy) return
    enrolment.mutate(chosen.id, {
      onSuccess: ({ id }) => {
        toast.success(`${student.firstName} ${student.lastName} enrolled.`)
        void navigate(`/students/${student.userId}`, {
          state: { awaitingInvoiceForEnrollmentId: id },
        })
      },
    })
  }

  return (
    <div className="flex max-w-5xl flex-col gap-6">
      <h1 className="text-2xl font-semibold wrap-anywhere">
        Enrol {student.firstName} {student.lastName}
      </h1>
      {fromRegister && (
        <StepIndicator
          label="Registration steps"
          steps={['Student details', 'Enrol in a course']}
          current={2}
        />
      )}
      <form
        className="flex flex-col gap-8"
        onSubmit={(event) => {
          event.preventDefault()
          submit()
        }}
      >
        <Step title="Choose a course" hint="Select one course to view available batches">
          <Choices
            query={courses}
            what="The courses were"
            empty="There are no active courses."
            more="Show more courses"
            busy={busy}
          >
            {(items) => (
              <CourseOptions courses={items} selected={courseId} onSelect={selectCourse} />
            )}
          </Choices>
        </Step>
        <Step title="Choose a batch" hint={course && `Upcoming batches for ${course.title}`}>
          {courseId === null ? (
            <p className="text-text-muted">Select a course to see its batches.</p>
          ) : (
            <Choices
              key={courseId}
              query={batches}
              what="The batches were"
              empty="No scheduled batches for this course."
              more="Show more batches"
              busy={busy}
            >
              {(items) => (
                <BatchOptions batches={items} selected={batchId} onSelect={selectBatch} />
              )}
            </Choices>
          )}
        </Step>
        <p className="text-xs text-text-muted">
          An invoice is created automatically, due in 14 days.
        </p>
        {enrolment.error && (
          <p
            role="alert"
            className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
          >
            <CircleAlert aria-hidden className="size-4 shrink-0" />
            {failureMessage(enrolment.error)}
          </p>
        )}
        <div className="flex gap-3">
          <Button type="submit" disabled={!chosen || busy} className="relative">
            {/* The label stays in place, unseen, so the button keeps its width. */}
            <span className={cn(busy && 'opacity-0')}>Enrol student</span>
            {busy && <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />}
          </Button>
          <Link
            to={`/students/${student.userId}`}
            className={buttonClass({ variant: 'secondary' })}
          >
            {fromRegister ? 'Skip for now' : 'Cancel'}
          </Link>
        </div>
      </form>
    </div>
  )
}

export function Component() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useQuery(studentDetailQuery(id))

  return (
    <main className="p-4 md:p-6">
      {data ? (
        <Enrol key={id} student={data} />
      ) : error instanceof ApiError && error.status === 404 ? (
        <div className="flex flex-col items-start gap-3">
          <h1 className="text-2xl font-semibold">Student not found</h1>
          <Link to="/students" className="text-primary underline underline-offset-4">
            Back to students
          </Link>
        </div>
      ) : error ? (
        <ErrorState message={loadError(error, 'The student was')} onRetry={() => void refetch()} />
      ) : (
        <LoadingRows label="Loading student…" />
      )}
    </main>
  )
}
