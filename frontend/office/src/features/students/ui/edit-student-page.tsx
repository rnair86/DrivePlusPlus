import { zodResolver } from '@hookform/resolvers/zod'
import { useQuery } from '@tanstack/react-query'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { useForm } from 'react-hook-form'
import { Link, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/user'
import { today } from '@/shared/lib/dates'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { Field } from '@/shared/ui/field'
import { Label } from '@/shared/ui/label'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { useUpdateStudent } from '../api/mutations'
import { studentDetailQuery } from '../api/queries'
import {
  editStudentSchema,
  toEditStudentValues,
  toUpdateStudentPayload,
  type EditStudentValues,
} from '../model/edit'
import { saveFailureMessage } from './save-failure'
import { useDateOfBirth } from './use-date-of-birth'

const licenseStages = [
  { value: 'LEARNER', label: 'Learner' },
  { value: 'PROVISIONAL', label: 'Provisional' },
  { value: 'FULL', label: 'Full' },
]

function EditStudentForm({ student }: { student: components['schemas']['StudentResponse'] }) {
  const navigate = useNavigate()
  const update = useUpdateStudent(student.userId)
  const record = `/students/${student.userId}`
  const dateOfBirth = useDateOfBirth<EditStudentValues>()
  const date = today()
  const form = useForm<EditStudentValues>({
    resolver: dateOfBirth.checked(zodResolver(editStudentSchema(date, student.dateOfBirth))),
    mode: 'onTouched',
    values: toEditStudentValues(student),
    // A refetch updates the fields nobody has typed in, so a save does not undo newer data.
    resetOptions: { keepDirtyValues: true, keepErrors: true, keepTouched: true },
  })
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = form
  const busy = isSubmitting || update.isPending

  const submit = handleSubmit((values) => {
    update.mutate(toUpdateStudentPayload(values), {
      onSuccess: () => {
        toast.success('Student details saved.')
        void navigate(record)
      },
    })
  })

  return (
    <Card>
      <form noValidate onSubmit={(event) => void submit(event)} className="flex flex-col gap-3">
        {/* The save already has its values, so anything typed now would be lost. */}
        <fieldset disabled={busy} className="flex min-w-0 flex-col gap-3">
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
        </fieldset>
        {update.error && (
          <p
            role="alert"
            className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
          >
            <CircleAlert aria-hidden className="size-4 shrink-0" />
            {saveFailureMessage(update.error)}
          </p>
        )}
        {/* Keeps focus in the field: an error shown on blur would move these mid-click. */}
        <div className="flex gap-3 pt-2" onMouseDown={(event) => event.preventDefault()}>
          <Button type="submit" disabled={busy} className="relative">
            {/* The label stays in place, unseen, so the button keeps its width. */}
            <span className={cn(busy && 'opacity-0')}>Save changes</span>
            {busy && <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />}
          </Button>
          <Link to={record} className={buttonClass({ variant: 'secondary' })}>
            Cancel
          </Link>
        </div>
      </form>
    </Card>
  )
}

export function Component() {
  const { id = '' } = useParams()
  // The save sends every field, so the form never starts from a cached copy: this read has its
  // own key and is dropped on leaving. A later failed read leaves the form as it is.
  const detail = studentDetailQuery(id)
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
