import { CircleAlert } from 'lucide-react'
import type { ComponentProps } from 'react'
import type { FieldError } from 'react-hook-form'
import { cn } from '@/shared/lib/utils'
import { Input } from './input'
import { Label } from './label'

export function Field({
  label,
  optional,
  hint,
  error,
  ...input
}: ComponentProps<'input'> & {
  name: string
  label: string
  optional?: boolean
  hint?: string
  error?: FieldError
}) {
  const hintId = `${input.name}-hint`
  const errorId = `${input.name}-error`
  return (
    <div className="flex flex-col gap-1.5">
      <Label htmlFor={input.name}>
        {label}
        {optional && <span className="font-normal text-text-muted">(optional)</span>}
      </Label>
      <Input
        id={input.name}
        autoComplete="off"
        aria-invalid={Boolean(error)}
        aria-describedby={cn(error && errorId, hint && hintId) || undefined}
        {...input}
      />
      <div aria-live="polite" className="empty:-mt-1.5">
        {error && (
          <p id={errorId} className="flex items-center gap-1.5 text-xs text-error-text">
            <CircleAlert aria-hidden className="size-3.5 shrink-0" />
            {error.message}
          </p>
        )}
      </div>
      {hint && (
        <p id={hintId} className="text-xs text-text-muted">
          {hint}
        </p>
      )}
    </div>
  )
}
