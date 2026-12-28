import { zodResolver } from '@hookform/resolvers/zod'
import { LoaderCircle } from 'lucide-react'
import type { ReactNode } from 'react'
import { useForm } from 'react-hook-form'
import { Link } from 'react-router'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { Field } from '@/shared/ui/field'
import { instructorSchema, type InstructorValues } from '../model/instructor'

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

export function InstructorForm({
  submitLabel,
  cancelTo,
  pending,
  failure,
  defaultValues = blankInstructor,
  onSubmit,
}: {
  submitLabel: string
  cancelTo: string
  pending: boolean
  failure?: ReactNode
  defaultValues?: InstructorValues
  onSubmit: (values: InstructorValues) => void
}) {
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
    <Card>
      <form
        noValidate
        onSubmit={(event) => void handleSubmit(onSubmit)(event)}
        className="flex flex-col gap-3"
      >
        {/* The save already has its values, so anything typed now would be lost. */}
        <fieldset disabled={pending} className="flex min-w-0 flex-col gap-3">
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
