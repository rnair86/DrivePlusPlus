import {
  createColumnHelper,
  tableFeatures,
  useTable,
  type RowData,
  type TableOptions,
} from '@tanstack/react-table'
import { ChevronLeft, ChevronRight } from 'lucide-react'
import type { MouseEvent } from 'react'
import { Link } from 'react-router'
import { cn } from '@/shared/lib/utils'
import { Button, buttonClass } from './button'

/** `numeric` right-aligns a column's header and cells. */
const features = tableFeatures({ columnMeta: {} as { numeric?: boolean } })

export const columnHelper = <Row extends RowData>() => createColumnHelper<typeof features, Row>()

/** What a server list answers, with how to address each page. */
type Pagination = {
  page: number
  size: number
  totalElements: number
  noun: string
  /** Counted from 1, like the address. */
  pageHref: (page: number) => string
}

const pageButton = buttonClass({ variant: 'secondary' })

// First, last and the current page with its neighbours.
function pageNumbers(current: number, last: number) {
  const middle = Math.min(Math.max(current, 2), last - 1)
  const shown = [...new Set([1, middle - 1, middle, middle + 1, last])]
    .filter((page) => page >= 1 && page <= last)
    .sort((a, b) => a - b)
  return shown.flatMap((page, i) => (i > 0 && page - shown[i - 1] > 1 ? [null, page] : [page]))
}

function Step({ to, children }: { to?: string; children: React.ReactNode }) {
  return to ? (
    <Link to={to} className={pageButton}>
      {children}
    </Link>
  ) : (
    <Button variant="secondary" disabled>
      {children}
    </Button>
  )
}

function Pages({ page, size, totalElements, noun, pageHref }: Pagination) {
  const current = page + 1
  const last = Math.ceil(totalElements / size)
  return (
    <div className="flex flex-wrap items-center justify-between gap-3">
      <p className="text-text-muted tabular-nums">
        Showing {page * size + 1}–{Math.min(current * size, totalElements)} of {totalElements}{' '}
        {noun}
      </p>
      <nav aria-label="Pagination">
        <ul className="flex flex-wrap gap-1">
          <li>
            <Step to={current > 1 ? pageHref(current - 1) : undefined}>
              <ChevronLeft aria-hidden />
              Previous
            </Step>
          </li>
          {pageNumbers(current, last).map((number, i) => (
            <li key={number ?? `gap-${i}`}>
              {number === null ? (
                <span className="inline-flex h-(--control-height) items-center px-2">…</span>
              ) : (
                <Link
                  to={pageHref(number)}
                  aria-label={`Page ${number}`}
                  aria-current={number === current ? 'page' : undefined}
                  className={buttonClass({
                    variant: 'secondary',
                    className:
                      'min-w-(--control-height) tabular-nums aria-[current=page]:bg-primary-subtle aria-[current=page]:text-on-primary-subtle',
                  })}
                >
                  {number}
                </Link>
              )}
            </li>
          ))}
          <li>
            <Step to={current < last ? pageHref(current + 1) : undefined}>
              Next
              <ChevronRight aria-hidden />
            </Step>
          </li>
        </ul>
      </nav>
    </div>
  )
}

type Props<Row extends RowData> = {
  label: string
  columns: TableOptions<typeof features, Row>['columns']
  rows: Row[]
  getRowId: (row: Row) => string
  onRowClick: (row: Row) => void
  pagination: Pagination
}

// Under 768px the same table is restyled into cards, so the roles are spelled out:
// some browsers drop them when a table's display changes.
export function DataTable<Row extends RowData>({
  label,
  columns,
  rows,
  getRowId,
  onRowClick,
  pagination,
}: Props<Row>) {
  const table = useTable({ features, columns, data: rows, getRowId })

  // A click on a link acts on its own, and selecting text is not opening.
  const open = (event: MouseEvent, row: Row) => {
    if ((event.target as Element).closest('a, button')) return
    // Meant for a new tab or a range: the name link does that, the row must not navigate here.
    if (event.ctrlKey || event.metaKey || event.shiftKey) return
    if (window.getSelection()?.toString()) return
    onRowClick(row)
  }

  return (
    <>
      <div className="overflow-x-auto rounded-lg border bg-surface max-md:border-0 max-md:bg-transparent">
        <table role="table" aria-label={label} className="w-full text-left max-md:block">
          <thead role="rowgroup" className="bg-surface-muted max-md:sr-only">
            {table.getHeaderGroups().map((group) => (
              <tr key={group.id} role="row">
                {group.headers.map((header) => (
                  <th
                    key={header.id}
                    role="columnheader"
                    scope="col"
                    className={cn(
                      'h-(--row-height) px-4 max-[1200px]:px-2 text-(length:--font-size-label) font-medium text-text-muted',
                      header.column.columnDef.meta?.numeric && 'text-right whitespace-nowrap',
                    )}
                  >
                    <table.FlexRender header={header} />
                  </th>
                ))}
              </tr>
            ))}
          </thead>
          <tbody role="rowgroup" className="max-md:flex max-md:flex-col max-md:gap-2">
            {table.getRowModel().rows.map((row) => (
              <tr
                key={row.id}
                role="row"
                onClick={(event) => open(event, row.original)}
                className="cursor-pointer border-t hover:bg-surface-muted max-md:block max-md:rounded-lg max-md:border max-md:bg-surface max-md:p-(--card-padding)"
              >
                {row.getAllCells().map((cell) => {
                  const { header, meta } = cell.column.columnDef
                  return (
                    <td
                      key={cell.id}
                      role="cell"
                      data-label={typeof header === 'string' ? header : undefined}
                      className={cn(
                        'h-(--row-height) px-4 max-[1200px]:px-2 max-md:flex max-md:h-auto max-md:min-h-6 max-md:items-center max-md:justify-between max-md:gap-3 max-md:px-0 max-md:py-1 max-md:text-right max-md:wrap-anywhere max-md:before:shrink-0 max-md:before:text-left max-md:before:text-text-muted max-md:before:content-[attr(data-label)]',
                        meta?.numeric && 'text-right tabular-nums',
                      )}
                    >
                      <table.FlexRender cell={cell} />
                    </td>
                  )
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <Pages {...pagination} />
    </>
  )
}
