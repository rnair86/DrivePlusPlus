import { zodResolver } from '@hookform/resolvers/zod'
import { LoaderCircle } from 'lucide-react'
import type { FormEvent, ReactNode } from 'react'
import { useForm, type FieldErrors, type UseFormRegisterReturn } from 'react-hook-form'
import { Link } from 'react-router'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { Field } from '@/shared/ui/field'
import {
  editInstructorSchema,
  instructorSchema,
  type InstructorProfileValues,
  type InstructorValues,
} from '../model/instructor'

const blankInstructor: InstructorValues = {
  email: '',
  password: '',
  firstName: '',
  lastName: '',
  phone: '',
  licenseCertNumber: '',
  yearsExperience: '0',
  specialties: '',
  vehicleAssigned: '',
}

type CommonProps = {
  submitLabel: string
  cancelTo: string
  pending: boolean
  failure?: ReactNode
}

type RegisterFormProps = CommonProps & {
  mode?: 'register'
  defaultValues?: InstructorValues
  onSubmit: (values: InstructorValues) => void
}

type EditFormProps = CommonProps & {
  mode: 'edit'
  email: string
  defaultValues: InstructorProfileValues
  onSubmit: (values: InstructorProfileValues) => void
}

export type InstructorFormProps = RegisterFormProps | EditFormProps

function FormLayout({
  submitLabel,
  cancelTo,
  pending,
  failure,
  onSubmit,
  children,
}: CommonProps & {
  onSubmit: (event: FormEvent<HTMLFormElement>) => void
  children: ReactNode
}) {
  return (
    <Card>
      <form noValidate onSubmit={onSubmit} className="flex flex-col gap-3">
        {/* The save already has its values, so anything typed now would be lost. */}
        <fieldset disabled={pending} className="flex min-w-0 flex-col gap-3">
          {children}
        </fieldset>
        {failure}
        {/* Keeps focus in the field: an error shown on blur would move these mid-click. */}
        <div className="flex gap-3 pt-2" onMouseDown={(event) => event.preventDefault()}>
          <Button type="submit" disabled={pending} className="relative">
            {/* The label stays in place, unseen, so the button keeps its width. */}
            <span className={cn(pending && 'opacity-0')}>{submitLabel}</span>
            {pending && <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />}
          </Button>
          <Link to={cancelTo} className={buttonClass({ variant: 'secondary' })}>
            Cancel
          </Link>
        </div>
      </form>
    </Card>
  )
}

function ProfileFields({
  register,
  errors,
}: {
  register: (name: keyof InstructorProfileValues) => UseFormRegisterReturn
  errors: FieldErrors<InstructorProfileValues>
}) {
  return (
    <>
      <Field
        label="First name"
        maxLength={100}
        error={errors.firstName}
        {...register('firstName')}
      />
      <Field label="Last name" maxLength={100} error={errors.lastName} {...register('lastName')} />
      <Field
        label="Phone"
        optional
        type="tel"
        maxLength={30}
        error={errors.phone}
        {...register('phone')}
      />
      <Field
        label="License certificate number"
        optional
        spellCheck={false}
        maxLength={50}
        error={errors.licenseCertNumber}
        {...register('licenseCertNumber')}
      />
      <Field
        label="Years of experience"
        inputMode="numeric"
        error={errors.yearsExperience}
        {...register('yearsExperience')}
      />
      <Field
        label="Specialties"
        hint="Separate with commas"
        error={errors.specialties}
        {...register('specialties')}
      />
      <Field
        label="Vehicle assigned"
        optional
        maxLength={50}
        error={errors.vehicleAssigned}
        {...register('vehicleAssigned')}
      />
    </>
  )
}

function RegisterForm({
  submitLabel,
  cancelTo,
  pending,
  failure,
  defaultValues = blankInstructor,
  onSubmit,
}: RegisterFormProps) {
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<InstructorValues>({
    resolver: zodResolver(instructorSchema),
    mode: 'onTouched',
    defaultValues,
  })

  return (
    <FormLayout
      submitLabel={submitLabel}
      cancelTo={cancelTo}
      pending={pending}
      failure={failure}
      onSubmit={(event) => void handleSubmit(onSubmit)(event)}
    >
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
      <ProfileFields register={register} errors={errors} />
    </FormLayout>
  )
}

function EditForm({
  email,
  submitLabel,
  cancelTo,
  pending,
  failure,
  defaultValues,
  onSubmit,
}: EditFormProps) {
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<InstructorProfileValues>({
    resolver: zodResolver(editInstructorSchema),
    mode: 'onTouched',
    defaultValues,
  })

  return (
    <FormLayout
      submitLabel={submitLabel}
      cancelTo={cancelTo}
      pending={pending}
      failure={failure}
      onSubmit={(event) => void handleSubmit(onSubmit)(event)}
    >
      <Field
        label="Email"
        name="email"
        type="email"
        spellCheck={false}
        value={email}
        readOnly
        className="bg-surface-muted"
      />
      <ProfileFields register={register} errors={errors} />
    </FormLayout>
  )
}

export function InstructorForm(props: InstructorFormProps) {
  return props.mode === 'edit' ? <EditForm {...props} /> : <RegisterForm {...props} />
}
