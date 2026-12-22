import * as React from 'react'
import { cn } from '@/shared/lib/utils'

function Card({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot="card"
      className={cn(
        'flex flex-col rounded-lg border bg-card p-(--card-padding) text-card-foreground',
        className,
      )}
      {...props}
    />
  )
}

export { Card }
