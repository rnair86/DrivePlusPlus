import { useQuery } from '@tanstack/react-query'
import { studentInvoicesQuery } from '@/features/invoices/api/queries'
import type { components } from '@/shared/api/generated/payment'
import { formatDate } from '@/shared/lib/dates'
import { formatMoney } from '@/shared/lib/money'
import { Button } from '@/shared/ui/button'
import { StatusBadge, type Status } from '@/shared/ui/status-badge'
import { ListBody, Section } from './section'

type Invoice = components['schemas']['InvoiceResponse']

// Under 768px each row stacks, and every value carries its column name.
const cell =
  'px-3 py-2 whitespace-nowrap max-md:flex max-md:items-center max-md:justify-between max-md:gap-3 max-md:px-0 max-md:py-1 max-md:before:text-text-muted max-md:before:content-[attr(data-label)]'
const money = `${cell} text-right tabular-nums`

const columns = [
  ['Amount', money],
  ['Paid', money],
  ['Balance', money],
  ['Due date', cell],
  ['Status', cell],
  ['Action', `${cell} text-right`],
] as const

export function InvoicesCard({
  studentId,
  onRecordPayment,
}: {
  studentId: string
  onRecordPayment?: (invoice: Invoice) => void
}) {
  const query = useQuery(studentInvoicesQuery(studentId))

  return (
    <Section title="Invoices">
      <ListBody query={query} what="The invoices were" empty={<p>No invoices yet.</p>}>
        {(invoices) => (
          // Focusable so a keyboard can scroll the columns when they do not fit.
          <div role="region" aria-label="Invoice table" tabIndex={0} className="overflow-x-auto">
            {/* Explicit roles: changing the display on phones would otherwise drop them. */}
            <table role="table" className="w-full text-left max-md:block">
              <thead
                role="rowgroup"
                className="bg-surface-muted text-(length:--font-size-label) text-text-muted max-md:sr-only"
              >
                <tr role="row" className="border-b">
                  {columns.map(([name, align]) => (
                    <th
                      key={name}
                      role="columnheader"
                      scope="col"
                      className={`${align} font-medium`}
                    >
                      {name}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody role="rowgroup" className="max-md:block">
                {invoices
                  .toSorted((a, b) => a.dueDate.localeCompare(b.dueDate))
                  .map((invoice) => (
                    <tr
                      key={invoice.id}
                      role="row"
                      className="h-(--row-height) border-b last:border-b-0 max-md:block max-md:h-auto max-md:py-2"
                    >
                      <td role="cell" data-label="Amount" className={money}>
                        {formatMoney(invoice.amount)}
                      </td>
                      <td role="cell" data-label="Paid" className={money}>
                        {formatMoney(invoice.amountPaid)}
                      </td>
                      <td role="cell" data-label="Balance" className={money}>
                        {formatMoney(invoice.balance)}
                      </td>
                      <td role="cell" data-label="Due date" className={cell}>
                        {formatDate(invoice.dueDate)}
                      </td>
                      <td role="cell" data-label="Status" className={cell}>
                        <StatusBadge status={invoice.status as Status} />
                      </td>
                      <td role="cell" className={`${cell} text-right max-md:justify-end`}>
                        {invoice.status !== 'PAID' && invoice.status !== 'CANCELLED' && (
                          <Button
                            variant="ghost"
                            aria-label={`Record payment for the invoice due ${formatDate(invoice.dueDate)}`}
                            onClick={() => onRecordPayment?.(invoice)}
                          >
                            Record payment
                          </Button>
                        )}
                      </td>
                    </tr>
                  ))}
              </tbody>
            </table>
          </div>
        )}
      </ListBody>
    </Section>
  )
}
