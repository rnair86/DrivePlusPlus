import { zodResolver } from '@hookform/resolvers/zod'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { useForm } from 'react-hook-form'
import { Link, useNavigate } from 'react-router'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import { today } from '@/shared/lib/dates'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { Field } from '@/shared/ui/field'
import { StepIndicator } from '@/shared/ui/step-indicator'
import { useRegisterStudent } from '../api/mutations'
import {
  registerStudentSchema,
  toRegisterStudentPayload,
  type RegisterStudentValues,
} from '../model/register'
import { useDateOfBirth } from './use-date-of-birth'

const guardianMissing = 'Enter a guardian contact. Students under 18 need one.'

function failureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:email-already-registered') {
    return 'A user with this email already exists.'
  }
  if (problem?.type === 'urn:dpp:minor-missing-guardian') return guardianMissing
  if (status === 400) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The student was not saved. Check your connection and try again.'
}

export function Component() {
  const navigate = useNavigate()
  const registration = useRegisterStudent()
  const dateOfBirth = useDateOfBirth<RegisterStudentValues>()
  const date = today()

  const form = useForm<RegisterStudentValues>({
    resolver: dateOfBirth.checked(zodResolver(registerStudentSchema(date))),
    mode: 'onTouched',
    defaultValues: {
      firstName: '',
      lastName: '',
      email: '',
      password: '',
      phone: '',
      dateOfBirth: '',
      guardianContact: '',
    },
  })
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = form
  const busy = isSubmitting || registration.isPending

  const submit = handleSubmit((values) => {
    registration.mutate(toRegisterStudentPayload(values), {
      onSuccess: ({ userId }) => {
        const studentName = `${values.firstName} ${values.lastName}`
        toast.success(`${studentName} registered.`)
        void navigate(`/students/${userId}/enrol`, {
          state: { fromRegister: true, studentName },
        })
      },
    })
  })

  return (
    <main className="p-4 md:p-6">
      <div className="flex max-w-140 flex-col gap-6">
        <h1 className="text-2xl font-semibold">Register student</h1>
        <StepIndicator
          label="Registration steps"
          steps={['Student details', 'Enrol in a course']}
          current={1}
        />
        <Card>
          <form noValidate onSubmit={(event) => void submit(event)} className="flex flex-col gap-3">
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
              type="email"
              spellCheck={false}
              maxLength={255}
              error={errors.email}
              {...register('email')}
            />
            <Field
              label="Temporary password"
              type="password"
              autoComplete="new-password"
              error={errors.password}
              {...register('password')}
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
              optional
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
            {registration.error && (
              <p
                role="alert"
                className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
              >
                <CircleAlert aria-hidden className="size-4 shrink-0" />
                {failureMessage(registration.error)}
              </p>
            )}
            {/* Keeps focus in the field: an error shown on blur would move these mid-click. */}
            <div className="flex gap-3 pt-2" onMouseDown={(event) => event.preventDefault()}>
              <Button type="submit" disabled={busy} className="relative">
                {/* The label stays in place, unseen, so the button keeps its width. */}
                <span className={cn(busy && 'opacity-0')}>Register student</span>
                {busy && <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />}
              </Button>
              <Link to="/students" className={buttonClass({ variant: 'secondary' })}>
                Cancel
              </Link>
            </div>
          </form>
        </Card>
      </div>
    </main>
  )
}
