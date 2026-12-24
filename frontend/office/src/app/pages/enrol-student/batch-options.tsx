import { useId } from 'react'
import type { components } from '@/shared/api/generated/course'
import { formatDate } from '@/shared/lib/dates'
import { StatusBadge, type Status } from '@/shared/ui/status-badge'
import { InstructorName } from '../student-record/instructor-name'

type Batch = components['schemas']['BatchResponse']

// Under 768px each row stacks, and every value carries its column name.
const cell =
  'px-3 py-2 max-md:flex max-md:items-center max-md:justify-between max-md:gap-3 max-md:py-1 max-md:before:text-text-muted max-md:before:content-[attr(data-label)]'

const columns = ['Start date', 'End date', 'Instructor', 'Seats left', 'Status']

function Row({
  batch,
  selected,
  onSelect,
}: {
  batch: Batch
  selected: boolean
  onSelect: (batchId: string) => void
}) {
  const id = useId()
  const full = batch.seatsLeft <= 0

  return (
    <tr
      role="row"
      // The whole row picks the batch; the radio is what the keyboard and screen readers use.
      onClick={() => !full && onSelect(batch.id)}
      className={`h-(--row-height) border-b last:border-b-0 max-md:block max-md:h-auto max-md:py-2 ${
        full
          ? 'text-text-muted'
          : selected
            ? 'cursor-pointer bg-primary-subtle text-on-primary-subtle'
            : 'cursor-pointer hover:bg-surface-muted'
      }`}
    >
      <td role="cell" className="w-10 py-2 pl-4 max-md:block">
        <input
          type="radio"
          name="batch"
          value={batch.id}
          checked={selected && !full}
          disabled={full}
          onChange={() => onSelect(batch.id)}
          aria-labelledby={`${id}-start ${id}-end ${id}-instructor`}
          className="block size-4 accent-primary"
        />
      </td>
      <td role="cell" data-label="Start date" className={`${cell} font-medium tabular-nums`}>
        <span id={`${id}-start`}>{formatDate(batch.startDate)}</span>
      </td>
      <td role="cell" data-label="End date" className={`${cell} tabular-nums`}>
        <span id={`${id}-end`}>{formatDate(batch.endDate)}</span>
      </td>
      <td role="cell" data-label="Instructor" className={cell}>
        <span id={`${id}-instructor`} className="wrap-anywhere">
          <InstructorName id={batch.instructorId} />
        </span>
      </td>
      <td role="cell" data-label="Seats left" className={`${cell} tabular-nums md:text-right`}>
        {batch.seatsLeft}
      </td>
      <td role="cell" data-label="Status" className={`${cell} md:text-right`}>
        <StatusBadge status={full ? 'FULL' : (batch.status as Status)} />
      </td>
    </tr>
  )
}

export function BatchOptions({
  batches,
  selected,
  onSelect,
}: {
  batches: Batch[]
  selected: string | null
  onSelect: (batchId: string) => void
}) {
  return (
    <div className="overflow-hidden rounded-lg border bg-surface">
      {/* Explicit roles: changing the display on phones would otherwise drop them. */}
      <table role="table" className="w-full text-left max-md:block">
        <thead
          role="rowgroup"
          className="bg-surface-muted text-(length:--font-size-label) text-text-muted max-md:sr-only"
        >
          <tr role="row" className="border-b">
            <th role="columnheader" scope="col" className="pl-4">
              <span className="sr-only">Select</span>
            </th>
            {columns.map((name, index) => (
              <th
                key={name}
                role="columnheader"
                scope="col"
                className={`px-3 py-2 font-medium ${index > 2 ? 'text-right' : ''}`}
              >
                {name}
              </th>
            ))}
          </tr>
        </thead>
        <tbody role="rowgroup" className="max-md:block">
          {batches.map((batch) => (
            <Row
              key={batch.id}
              batch={batch}
              selected={selected === batch.id}
              onSelect={onSelect}
            />
          ))}
        </tbody>
      </table>
    </div>
  )
}
