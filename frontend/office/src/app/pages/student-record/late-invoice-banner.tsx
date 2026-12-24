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
  const { data, isError, refetch } = useQuery({
    ...invoices,
    refetchInterval: (query) => (timedOut || arrived(query.state.data) ? false : EVERY),
    // The 30 seconds run in a hidden tab too, so the asking has to.
    refetchIntervalInBackground: true,
  })

  if (arrived(data)) return null

  let message = 'Invoice is being created'
  // A failed request says nothing about whether there is an invoice.
  if (timedOut) {
    // Only an answer lets the page say there is none.
    message =
      isError || !data
        ? 'The invoice could not be checked. Check your connection and refresh.'
        : 'No invoice yet. Free courses have none.'
  }

  return (
    <div
      role="status"
      className="flex flex-wrap items-center gap-2 rounded-md bg-info-bg px-4 py-3 text-info-text"
    >
      <Info aria-hidden className="size-4 shrink-0" />
      <p>{message}</p>
      {timedOut && (
        <Button variant="secondary" className="ml-auto" onClick={() => void refetch()}>
          Refresh
        </Button>
      )}
    </div>
  )
}
