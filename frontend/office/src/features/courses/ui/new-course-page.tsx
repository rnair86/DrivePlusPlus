import { CircleAlert } from 'lucide-react'
import { useRef } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import { useCreateCourse } from '../api/mutations'
import { toCreateCoursePayload } from '../model/course'
import { CourseForm } from './course-form'

function failureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:invalid-course') {
    return 'The course was not accepted. Check the values and try again.'
  }
  if (status === 400) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The course was not saved. Check your connection and try again.'
}

export function Component() {
  const navigate = useNavigate()
  const creation = useCreateCourse()
  // A second submit can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)

  return (
    <main className="p-4 md:p-6">
      <div className="flex max-w-140 flex-col gap-6">
        <h1 className="text-2xl font-semibold">New course</h1>
        <CourseForm
          submitLabel="Create course"
          cancelTo="/courses"
          pending={creation.isPending}
          failure={
            creation.error && (
              <p
                role="alert"
                className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
              >
                <CircleAlert aria-hidden className="size-4 shrink-0" />
                {failureMessage(creation.error)}
              </p>
            )
          }
          onSubmit={(values) => {
            if (sending.current) return
            sending.current = true
            creation.mutate(toCreateCoursePayload(values), {
              onSuccess: ({ id }) => {
                toast.success('Course created.')
                void navigate(`/courses/${id}`)
              },
              onError: () => {
                sending.current = false
              },
            })
          }}
        />
      </div>
    </main>
  )
}
