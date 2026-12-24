import { useQuery } from '@tanstack/react-query'
import { Info } from 'lucide-react'
import { useEffect, useState } from 'react'
import { studentInvoicesQuery } from '@/features/invoices/api/queries'
import { Button } from '@/shared/ui/button'

const EVERY = 2_000
const GIVE_UP_AFTER = 30_000

/** The invoice is made from a message, so it can arrive after the enrolment does. */
export function LateInvoiceBanner({
  studentId,
  enrollmentId,
}: {
  studentId: string
  enrollmentId: string
}) {
  const [timedOut, setTimedOut] = useState(false)
  useEffect(() => {
    const timer = setTimeout(() => setTimedOut(true), GIVE_UP_AFTER)
    return () => clearTimeout(timer)
  }, [])

  const invoices = studentInvoicesQuery(studentId)
  const arrived = (data?: { enrollmentId: string | null }[]) =>
    !!data?.some((invoice) => invoice.enrollmentId === enrollmentId)
  const { data, refetch } = useQuery({
    ...invoices,
    refetchInterval: (query) => (timedOut || arrived(query.state.data) ? false : EVERY),
  })

  if (arrived(data)) return null

  return (
    <div
      role="status"
      className="flex flex-wrap items-center gap-2 rounded-md bg-info-bg px-4 py-3 text-info-text"
    >
      <Info aria-hidden className="size-4 shrink-0" />
      <p>{timedOut ? 'No invoice yet. Free courses have none.' : 'Invoice is being created'}</p>
      {timedOut && (
        <Button variant="secondary" className="ml-auto" onClick={() => void refetch()}>
          Refresh
        </Button>
      )}
    </div>
  )
}
