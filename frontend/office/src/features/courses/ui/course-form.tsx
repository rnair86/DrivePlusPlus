import { zodResolver } from '@hookform/resolvers/zod'
import { LoaderCircle } from 'lucide-react'
import type { ReactNode } from 'react'
import { useForm } from 'react-hook-form'
import { Link } from 'react-router'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { Field } from '@/shared/ui/field'
import { Label } from '@/shared/ui/label'
import { courseSchema, courseTypes, type CourseValues } from '../model/course'
import { typeName } from '../model/type-name'

const control =
  'w-full rounded-md border border-input bg-surface text-base text-foreground md:text-sm'

const blankCourse: CourseValues = {
  title: '',
  description: '',
  courseType: 'THEORY',
  durationHours: '',
  price: '',
}

export function CourseForm({
  submitLabel,
  cancelTo,
  pending,
  failure,
  defaultValues = blankCourse,
  onSubmit,
}: {
  submitLabel: string
  cancelTo: string
  pending: boolean
  failure?: ReactNode
  defaultValues?: CourseValues
  onSubmit: (values: CourseValues) => void
}) {
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<CourseValues>({
    resolver: zodResolver(courseSchema, undefined, { raw: true }),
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
          <Field label="Title" required error={errors.title} {...register('title')} />
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="description">
              Description
              <span className="font-normal text-text-muted">(optional)</span>
            </Label>
            <textarea
              id="description"
              rows={4}
              className={cn(control, 'field-sizing-content min-h-24 px-3 py-2')}
              {...register('description')}
            />
          </div>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="courseType">Course type</Label>
            <select
              id="courseType"
              className={cn(control, 'h-(--control-height) px-2')}
              {...register('courseType')}
            >
              {courseTypes.map((type) => (
                <option key={type} value={type}>
                  {typeName(type)}
                </option>
              ))}
            </select>
          </div>
          <Field
            label="Duration in hours"
            required
            inputMode="numeric"
            placeholder="20"
            error={errors.durationHours}
            {...register('durationHours')}
          />
          <Field
            label="Price"
            required
            inputMode="decimal"
            placeholder="650.00"
            error={errors.price}
            {...register('price')}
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
