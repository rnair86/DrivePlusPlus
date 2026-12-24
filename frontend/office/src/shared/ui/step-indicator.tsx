import { Check } from 'lucide-react'
import { cn } from '@/shared/lib/utils'

/** Numbered steps of a multi-step task. `current` counts from 1. */
export function StepIndicator({
  label,
  steps,
  current,
}: {
  label: string
  steps: string[]
  current: number
}) {
  return (
    <ol aria-label={label} className="flex flex-wrap items-center gap-x-3 gap-y-2">
      {steps.map((step, index) => {
        const number = index + 1
        const done = number < current
        const isCurrent = number === current
        return (
          <li
            key={step}
            aria-current={isCurrent ? 'step' : undefined}
            className="flex items-center gap-3"
          >
            {index > 0 && <span aria-hidden className="h-px w-8 bg-border" />}
            <span className="flex items-center gap-2">
              <span
                aria-hidden
                className={cn(
                  'flex size-6 items-center justify-center rounded-full border text-xs font-semibold tabular-nums',
                  isCurrent
                    ? 'border-primary bg-primary text-primary-foreground'
                    : 'border-input text-text-muted',
                )}
              >
                {done ? <Check className="size-3.5" /> : number}
              </span>
              <span className={cn('font-medium', !isCurrent && 'text-text-muted')}>{step}</span>
              {done && <span className="sr-only">(done)</span>}
            </span>
          </li>
        )
      })}
    </ol>
  )
}
