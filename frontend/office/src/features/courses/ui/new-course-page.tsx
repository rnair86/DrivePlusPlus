import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import { useCreateCourse } from '../api/mutations'
import { toCreateCoursePayload } from '../model/course'
import { CourseForm } from './course-form'

export function Component() {
  const navigate = useNavigate()
  const creation = useCreateCourse()

  return (
    <main className="p-4 md:p-6">
      <div className="flex max-w-140 flex-col gap-6">
        <h1 className="text-2xl font-semibold">New course</h1>
        <CourseForm
          submitLabel="Create course"
          cancelTo="/courses"
          pending={creation.isPending}
          onSubmit={(values) =>
            creation.mutate(toCreateCoursePayload(values), {
              onSuccess: ({ id }) => {
                toast.success('Course created.')
                void navigate(`/courses/${id}`)
              },
            })
          }
        />
      </div>
    </main>
  )
}
