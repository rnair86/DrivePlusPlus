import { useQuery } from '@tanstack/react-query'
import { CircleAlert } from 'lucide-react'
import { useRef } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/user'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { useUpdateInstructor } from '../api/mutations'
import { instructorDetailQuery } from '../api/queries'
import { toEditInstructorValues, toUpdateInstructorPayload } from '../model/instructor'
import { InstructorForm } from './instructor-form'

type Instructor = components['schemas']['InstructorResponse']

function failureMessage(error: Error) {
  const { status } = error instanceof ApiError ? error : {}
  if (status === 400 || status === 422) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The instructor was not saved. Check your connection and try again.'
}

function EditInstructorForm({ instructor }: { instructor: Instructor }) {
  const navigate = useNavigate()
  const update = useUpdateInstructor(instructor.userId)
  // A second submit can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)
  const record = `/instructors/${instructor.userId}`

  return (
    <InstructorForm
      mode="edit"
      email={instructor.email}
      submitLabel="Save changes"
      cancelTo={record}
      defaultValues={toEditInstructorValues(instructor)}
      pending={update.isPending}
      failure={
        update.error && (
          <p
            role="alert"
            className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
          >
            <CircleAlert aria-hidden className="size-4 shrink-0" />
            {failureMessage(update.error)}
          </p>
        )
      }
      onSubmit={(values) => {
        if (sending.current) return
        sending.current = true
        update.mutate(toUpdateInstructorPayload(values), {
          onSuccess: () => {
            toast.success('Instructor details saved.')
            void navigate(record)
          },
          onError: () => {
            sending.current = false
          },
        })
      }}
    />
  )
}

export function Component() {
  const { id = '' } = useParams()
  // The save sends every field, so the form never starts from a cached copy: this read has its
  // own key and is dropped on leaving. A later failed read leaves the form as it is.
  const detail = instructorDetailQuery(id)
  const { data, error, refetch } = useQuery({
    ...detail,
    queryKey: [...detail.queryKey, 'edit'],
    gcTime: 0,
  })

  return (
    <main className="p-4 md:p-6">
      <div className="flex max-w-140 flex-col gap-6">
        {data ? (
          <>
            <h1 className="text-2xl font-semibold">Edit instructor</h1>
            <EditInstructorForm key={id} instructor={data} />
          </>
        ) : error instanceof ApiError && error.status === 404 ? (
          <div className="flex flex-col items-start gap-3">
            <h1 className="text-2xl font-semibold">Instructor not found</h1>
            <Link to="/instructors" className="text-primary underline underline-offset-4">
              Back to instructors
            </Link>
          </div>
        ) : error ? (
          <ErrorState
            message={
              error instanceof ApiError && error.status === 403
                ? 'You do not have access to this.'
                : 'The instructor was not loaded. Check your connection and try again.'
            }
            onRetry={() => void refetch()}
          />
        ) : (
          <LoadingRows label="Loading instructor…" />
        )}
      </div>
    </main>
  )
}
