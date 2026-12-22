import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { reload } from '@/shared/lib/reload'
import { Button } from '@/shared/ui/button'

function Block({ title, children }: { title: string; children: ReactNode }) {
  return (
    <main className="flex flex-col items-start gap-3 p-4 md:p-6">
      <h1 className="text-2xl font-semibold">{title}</h1>
      {children}
    </main>
  )
}

// Never shows the error itself: it can carry server text and IDs.
export function RouteError() {
  return (
    <Block title="Something went wrong">
      <Button onClick={reload}>Try again</Button>
    </Block>
  )
}

export function NotFound() {
  return (
    <Block title="Page not found">
      <Link to="/students" className="text-primary underline underline-offset-4">
        Go to students
      </Link>
    </Block>
  )
}
