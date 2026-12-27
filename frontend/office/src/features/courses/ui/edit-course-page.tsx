import { useQuery } from '@tanstack/react-query'
import { CircleAlert } from 'lucide-react'
import { useRef } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/course'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { useUpdateCourse } from '../api/mutations'
import { courseDetailQuery } from '../api/queries'
import { toCreateCoursePayload, toEditCourseValues } from '../model/course'
import { CourseForm } from './course-form'
import { saveFailureMessage } from './save-failure'

type Course = components['schemas']['CourseResponse']

function EditCourseForm({ course }: { course: Course }) {
  const navigate = useNavigate()
  const update = useUpdateCourse(course.id)
  // A second submit can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)

  return (
    <CourseForm
      submitLabel="Save changes"
      cancelTo={`/courses/${course.id}`}
      defaultValues={toEditCourseValues(course)}
      pending={update.isPending}
      failure={
        update.error && (
          <p
            role="alert"
            className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
          >
            <CircleAlert aria-hidden className="size-4 shrink-0" />
            {saveFailureMessage(update.error)}
          </p>
        )
      }
      onSubmit={(values) => {
        if (sending.current) return
        sending.current = true
        update.mutate(toCreateCoursePayload(values), {
          onSuccess: () => {
            toast.success('Course saved.')
            void navigate(`/courses/${course.id}`)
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
  const detail = courseDetailQuery(id)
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
            <h1 className="text-2xl font-semibold">Edit course</h1>
            <EditCourseForm key={id} course={data} />
          </>
        ) : error instanceof ApiError && error.status === 404 ? (
          <div className="flex flex-col items-start gap-3">
            <h1 className="text-2xl font-semibold">Course not found</h1>
            <Link to="/courses" className="text-primary underline underline-offset-4">
              Back to courses
            </Link>
          </div>
        ) : error ? (
          <ErrorState
            message={
              error instanceof ApiError && error.status === 403
                ? 'You do not have access to this.'
                : 'The course was not loaded. Check your connection and try again.'
            }
            onRetry={() => void refetch()}
          />
        ) : (
          <LoadingRows label="Loading course…" />
        )}
      </div>
    </main>
  )
}
