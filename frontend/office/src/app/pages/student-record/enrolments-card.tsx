import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { batchDetailQuery, courseDetailQuery } from '@/features/courses/api/queries'
import { studentEnrolmentsQuery } from '@/features/enrolment/api/queries'
import type { components } from '@/shared/api/generated/course'
import { formatDate } from '@/shared/lib/dates'
import { StatusBadge, type Status } from '@/shared/ui/status-badge'
import { InstructorName } from './instructor-name'
import { Field, ListBody, Section } from './section'

type Enrolment = components['schemas']['EnrollmentResponse']

function Entry({ enrolment }: { enrolment: Enrolment }) {
  const batch = useQuery(batchDetailQuery(enrolment.batchId))
  const courseId = batch.data?.courseId
  const course = useQuery({ ...courseDetailQuery(courseId ?? ''), enabled: !!courseId })
  const unresolved = batch.error || course.error ? 'Not loaded' : 'Loading…'

  return (
    <li className="flex items-start gap-3 border-t pt-4 first:border-t-0 first:pt-0">
      <dl className="grid min-w-0 flex-1 gap-4 sm:grid-cols-2">
        <Field label="Course" className="sm:col-span-2">
          <span className="font-medium">{course.data?.title ?? unresolved}</span>
        </Field>
        <Field label="Batch dates">
          {batch.data
            ? `${formatDate(batch.data.startDate)} – ${formatDate(batch.data.endDate)}`
            : unresolved}
        </Field>
        <Field label="Instructor">
          {batch.data ? <InstructorName id={batch.data.instructorId} /> : unresolved}
        </Field>
      </dl>
      <StatusBadge status={enrolment.status as Status} />
    </li>
  )
}

export function EnrolmentsCard({ studentId }: { studentId: string }) {
  const query = useQuery(studentEnrolmentsQuery(studentId))

  return (
    <Section title="Enrolments">
      <ListBody
        query={query}
        what="The enrolments were"
        empty={
          <div className="flex flex-col items-start gap-2">
            <p>Not enrolled in any course yet.</p>
            <Link
              to={`/students/${studentId}/enrol`}
              className="text-primary underline underline-offset-4"
            >
              Enrol in a course
            </Link>
          </div>
        }
      >
        {(enrolments) => (
          <ul className="flex flex-col gap-4">
            {enrolments
              .toSorted((a, b) => Date.parse(b.enrolledAt) - Date.parse(a.enrolledAt))
              .map((enrolment) => (
                <Entry key={enrolment.id} enrolment={enrolment} />
              ))}
          </ul>
        )}
      </ListBody>
    </Section>
  )
}
