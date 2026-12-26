import { zodResolver } from '@hookform/resolvers/zod'
import { useQuery } from '@tanstack/react-query'
import { useForm } from 'react-hook-form'
import { Link, useParams } from 'react-router'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/user'
import { today } from '@/shared/lib/dates'
import { Card } from '@/shared/ui/card'
import { Field } from '@/shared/ui/field'
import { Label } from '@/shared/ui/label'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { studentDetailQuery } from '../api/queries'
import { editStudentSchema, toEditStudentValues, type EditStudentValues } from '../model/edit'
import { useDateOfBirth } from './use-date-of-birth'

const licenseStages = [
  { value: 'LEARNER', label: 'Learner' },
  { value: 'PROVISIONAL', label: 'Provisional' },
  { value: 'FULL', label: 'Full' },
]

function EditStudentForm({ student }: { student: components['schemas']['StudentResponse'] }) {
  const dateOfBirth = useDateOfBirth<EditStudentValues>()
  const date = today()
  const form = useForm<EditStudentValues>({
    resolver: dateOfBirth.checked(zodResolver(editStudentSchema(date, student.dateOfBirth))),
    mode: 'onTouched',
    values: toEditStudentValues(student),
    // A refetch updates the fields nobody has typed in, so a save does not undo newer data.
    resetOptions: { keepDirtyValues: true },
  })
  const {
    register,
    formState: { errors },
  } = form

  return (
    <Card>
      <form noValidate className="flex flex-col gap-3">
        <Field
          label="First name"
          maxLength={100}
          error={errors.firstName}
          {...register('firstName')}
        />
        <Field
          label="Last name"
          maxLength={100}
          error={errors.lastName}
          {...register('lastName')}
        />
        <Field
          label="Email"
          name="email"
          type="email"
          value={student.email}
          readOnly
          className="bg-surface-muted"
        />
        <Field
          label="Phone"
          optional
          type="tel"
          maxLength={30}
          error={errors.phone}
          {...register('phone')}
        />
        <Field
          label="Date of birth"
          optional={!student.dateOfBirth}
          type="date"
          // A two-digit year arrives as 0012, which would pass as an adult.
          min="1900-01-01"
          max={date}
          error={errors.dateOfBirth}
          {...dateOfBirth.register(form)}
        />
        <Field
          label="Guardian contact"
          hint="Required for students under 18"
          maxLength={100}
          error={errors.guardianContact}
          {...register('guardianContact')}
        />
        <div className="flex flex-col gap-1.5">
          <Label htmlFor="licenseStage">License stage</Label>
          <select
            id="licenseStage"
            className="h-(--control-height) w-full rounded-md border border-input bg-surface px-2 text-base text-foreground md:text-sm"
            {...register('licenseStage')}
          >
            {licenseStages.map(({ value, label }) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </div>
      </form>
    </Card>
  )
}

export function Component() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useQuery(studentDetailQuery(id))

  return (
    <main className="p-4 md:p-6">
      <div className="flex max-w-140 flex-col gap-6">
        {data ? (
          <>
            <h1 className="text-2xl font-semibold">Edit student</h1>
            <EditStudentForm key={id} student={data} />
          </>
        ) : error instanceof ApiError && error.status === 404 ? (
          <div className="flex flex-col items-start gap-3">
            <h1 className="text-2xl font-semibold">Student not found</h1>
            <Link to="/students" className="text-primary underline underline-offset-4">
              Back to students
            </Link>
          </div>
        ) : error ? (
          <ErrorState
            message={
              error instanceof ApiError && error.status === 403
                ? 'You do not have access to this.'
                : 'The student was not loaded. Check your connection and try again.'
            }
            onRetry={() => void refetch()}
          />
        ) : (
          <LoadingRows label="Loading student…" />
        )}
      </div>
    </main>
  )
}
