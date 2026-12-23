import * as React from 'react'
import { cva, type VariantProps } from 'class-variance-authority'
import { cn } from '@/shared/lib/utils'

// The four styles of DESIGN.md: primary, secondary, quiet and danger.
const buttonVariants = cva(
  "inline-flex h-(--control-height) shrink-0 items-center justify-center gap-2 rounded-md border border-transparent px-3 text-sm font-medium whitespace-nowrap transition-colors select-none disabled:pointer-events-none disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
  {
    variants: {
      variant: {
        default:
          'bg-primary text-primary-foreground hover:bg-primary-hover active:bg-primary-hover/85',
        secondary:
          'border-input bg-surface text-foreground hover:bg-surface-muted active:bg-border',
        ghost: 'text-primary hover:bg-surface-muted active:bg-border',
        destructive: 'bg-danger text-on-danger hover:bg-danger/90 active:bg-danger/80',
      },
    },
    defaultVariants: { variant: 'default' },
  },
)

/** The button look for a link: merged, so a variant's border beats the base one. */
const buttonClass = (props?: Parameters<typeof buttonVariants>[0]) => cn(buttonVariants(props))

function Button({
  className,
  variant,
  ...props
}: React.ComponentProps<'button'> & VariantProps<typeof buttonVariants>) {
  return (
    <button data-slot="button" className={cn(buttonVariants({ variant }), className)} {...props} />
  )
}

export { Button, buttonClass }
