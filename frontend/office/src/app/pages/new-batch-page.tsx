import { zodResolver } from '@hookform/resolvers/zod'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { useRef } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'
import { useCreateBatch } from '@/features/courses/api/mutations'
import { courseDetailQuery } from '@/features/courses/api/queries'
import { batchSchema, toCreateBatchPayload, type BatchValues } from '@/features/courses/model/batch'
import { instructorInfiniteQuery } from '@/features/instructors/api/queries'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/course'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { Field } from '@/shared/ui/field'
import { Input } from '@/shared/ui/input'
import { Label } from '@/shared/ui/label'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { loadError } from './student-record/section'

type Course = components['schemas']['CourseResponse']

const control =
  'w-full rounded-md border border-input bg-surface text-base text-foreground disabled:pointer-events-none disabled:cursor-not-allowed disabled:bg-surface-muted disabled:opacity-50 aria-invalid:border-error-text md:text-sm'

function failureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:inactive-course') {
    return 'This course is inactive. Activate it before creating a batch.'
  }
  if (problem?.type === 'urn:dpp:invalid-batch') {
    return 'The batch was not accepted. Check the values and try again.'
  }
  if (status === 404) return 'This course was not found.'
  if (status === 400) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The batch was not saved. Check your connection and try again.'
}

function NewBatchForm({ course }: { course: Course }) {
  const navigate = useNavigate()
  const creation = useCreateBatch()
  const instructors = useInfiniteQuery(instructorInfiniteQuery())
  // A second submit can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)
  const busy = creation.isPending

  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<BatchValues>({
    resolver: zodResolver(batchSchema, undefined, { raw: true }),
    mode: 'onTouched',
    defaultValues: {
      instructorId: '',
      startDate: '',
      endDate: '',
      capacity: '20',
    },
  })

  const activeInstructors = instructors.data?.items.filter((item) => item.status === 'ACTIVE') ?? []
  const noActiveInstructors = Boolean(
    instructors.data &&
    activeInstructors.length === 0 &&
    !instructors.hasNextPage &&
    !instructors.data.moved,
  )
  const waitingInstructors = busy || instructors.isFetching
  const loadMore = async () => {
    const next = await instructors.fetchNextPage()
    if (next.data?.moved) await instructors.refetch()
  }

  const onSubmit = (values: BatchValues) => {
    if (sending.current || noActiveInstructors) return
    sending.current = true
    creation.mutate(toCreateBatchPayload(course.id, values), {
      onSuccess: () => {
        toast.success('Batch created.')
        void navigate(`/courses/${course.id}`)
      },
      onError: () => {
        sending.current = false
      },
    })
  }

  return (
    <div className="flex max-w-140 flex-col gap-6">
      <h1 className="text-2xl font-semibold">New batch</h1>
      <Card>
        <form
          noValidate
          onSubmit={(event) => void handleSubmit(onSubmit)(event)}
          className="flex flex-col gap-3"
        >
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="course">Course</Label>
            <Input
              id="course"
              name="course"
              readOnly
              value={course.title}
              className="cursor-default bg-surface-muted text-text-muted"
            />
          </div>

          <div className="flex flex-col gap-1.5">
            <Label htmlFor="instructorId">Instructor</Label>
            {instructors.data ? (
              noActiveInstructors ? (
                <p role="status" className="text-sm text-text-muted">
                  No active instructors are available.
                </p>
              ) : (
                <div className="flex flex-col gap-2">
                  <select
                    id="instructorId"
                    required
                    disabled={busy}
                    aria-invalid={Boolean(errors.instructorId)}
                    aria-describedby={errors.instructorId ? 'instructorId-error' : undefined}
                    className={cn(control, 'h-(--control-height) px-2')}
                    {...register('instructorId')}
                  >
                    <option value="">Choose an instructor</option>
                    {activeInstructors.map((instructor) => (
                      <option key={instructor.userId} value={instructor.userId}>
                        {instructor.firstName} {instructor.lastName}
                      </option>
                    ))}
                  </select>
                  <div aria-live="polite" className="empty:-mt-2">
                    {errors.instructorId && (
                      <p
                        id="instructorId-error"
                        className="flex items-center gap-1.5 text-xs text-error-text"
                      >
                        <CircleAlert aria-hidden className="size-3.5 shrink-0" />
                        {errors.instructorId.message}
                      </p>
                    )}
                  </div>
                  {activeInstructors.length === 0 && instructors.hasNextPage && (
                    <p role="status" className="text-xs text-text-muted">
                      No active instructors on the loaded pages yet.
                    </p>
                  )}
                  {instructors.isFetchNextPageError && instructors.error ? (
                    <ErrorState
                      message={loadError(instructors.error, 'The instructors were')}
                      retryDisabled={waitingInstructors}
                      onRetry={() => void loadMore()}
                    />
                  ) : instructors.data.moved && !instructors.isFetching ? (
                    <ErrorState
                      message="The list changed while it was loading."
                      retryDisabled={waitingInstructors}
                      onRetry={() => void instructors.refetch()}
                    />
                  ) : (
                    instructors.hasNextPage && (
                      <Button
                        type="button"
                        variant="secondary"
                        className="relative self-start"
                        disabled={waitingInstructors}
                        onClick={() => void loadMore()}
                      >
                        <span className={cn(instructors.isFetchingNextPage && 'opacity-0')}>
                          Show more instructors
                        </span>
                        {instructors.isFetchingNextPage && (
                          <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />
                        )}
                      </Button>
                    )
                  )}
                </div>
              )
            ) : instructors.error ? (
              <ErrorState
                message={loadError(instructors.error, 'The instructors were')}
                onRetry={() => void instructors.refetch()}
              />
            ) : (
              <LoadingRows label="Loading instructors…" />
            )}
          </div>

          <Field
            label="Start date"
            type="date"
            required
            error={errors.startDate}
            {...register('startDate')}
          />
          <Field
            label="End date"
            type="date"
            required
            error={errors.endDate}
            {...register('endDate')}
          />
          <Field
            label="Capacity"
            required
            inputMode="numeric"
            error={errors.capacity}
            {...register('capacity')}
          />

          {creation.error && (
            <p
              role="alert"
              className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
            >
              <CircleAlert aria-hidden className="size-4 shrink-0" />
              {failureMessage(creation.error)}
            </p>
          )}

          {/* Keeps focus in the field: an error shown on blur would move these mid-click. */}
          <div className="flex gap-3 pt-2" onMouseDown={(event) => event.preventDefault()}>
            <Button
              type="submit"
              disabled={busy || !instructors.data || noActiveInstructors}
              className="relative"
            >
              {/* The label stays in place, unseen, so the button keeps its width. */}
              <span className={cn(busy && 'opacity-0')}>Create batch</span>
              {busy && <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />}
            </Button>
            <Link to={`/courses/${course.id}`} className={buttonClass({ variant: 'secondary' })}>
              Cancel
            </Link>
          </div>
        </form>
      </Card>
    </div>
  )
}

export function Component() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useQuery(courseDetailQuery(id))

  return (
    <main className="p-4 md:p-6">
      {data ? (
        <NewBatchForm key={id} course={data} />
      ) : error instanceof ApiError && error.status === 404 ? (
        <div className="flex flex-col items-start gap-3">
          <h1 className="text-2xl font-semibold">Course not found</h1>
          <Link
            to="/courses"
            className="text-primary underline underline-offset-4 hover:text-primary-hover"
          >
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
