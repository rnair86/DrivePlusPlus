import { useQuery } from '@tanstack/react-query'
import { Plus } from 'lucide-react'
import { useRef } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import type { components } from '@/shared/api/generated/user'
import { ApiError } from '@/shared/api/errors'
import { parseSearch } from '@/shared/lib/search'
import { Button, buttonClass } from '@/shared/ui/button'
import { columnHelper, DataTable } from '@/shared/ui/data-table'
import { SearchBox } from '@/shared/ui/search-box'
import { EmptyState, ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { StatusBadge } from '@/shared/ui/status-badge'
import { instructorListQuery } from '../api/queries'
import { instructorListSearch, type InstructorListSearch } from '../model/search'

type Instructor = components['schemas']['InstructorResponse']

const detailPath = (instructor: Instructor) => `/instructors/${instructor.userId}`

const column = columnHelper<Instructor>()
const columns = column.columns([
  column.display({
    id: 'name',
    header: 'Name',
    cell: ({ row: { original } }) => (
      <Link to={detailPath(original)} className="font-medium hover:underline md:whitespace-nowrap">
        {original.firstName} {original.lastName}
      </Link>
    ),
  }),
  column.accessor('email', {
    header: 'Email',
    cell: (info) => <span className="wrap-anywhere">{info.getValue()}</span>,
  }),
  column.accessor('phone', {
    header: 'Phone',
    cell: (info) => (
      <span className="whitespace-nowrap tabular-nums">{info.getValue() || '-'}</span>
    ),
  }),
  column.accessor('vehicleAssigned', {
    header: 'Vehicle',
    cell: (info) => info.getValue() || '-',
  }),
  column.accessor('status', {
    header: 'Account status',
    cell: (info) => <StatusBadge status={info.getValue()} />,
  }),
])

const listHref = (q: string, page: number) => `?${new URLSearchParams({ q, page: String(page) })}`

function RegisterLink({ variant }: { variant?: 'secondary' }) {
  return (
    <Link to="/instructors/new" className={buttonClass({ variant })}>
      <Plus aria-hidden />
      Register instructor
    </Link>
  )
}

function Results({ search, onClear }: { search: InstructorListSearch; onClear: () => void }) {
  const navigate = useNavigate()
  const { data, error, isPlaceholderData, refetch } = useQuery(instructorListQuery(search))
  const loading = <LoadingRows label="Loading instructors…" />

  if (!data) {
    if (!error) return loading
    const message =
      error instanceof ApiError && error.status === 403
        ? 'You do not have access to this.'
        : 'The instructors were not loaded. Check your connection and try again.'
    return <ErrorState message={message} onRetry={() => void refetch()} />
  }

  if (data.items.length === 0) {
    // An empty answer to the previous search says nothing about this one.
    if (isPlaceholderData) return loading
    if (data.totalElements > 0) {
      return (
        <EmptyState message="No instructors on this page.">
          <Link to={listHref(search.q, 1)} className={buttonClass({ variant: 'secondary' })}>
            Go to the first page
          </Link>
        </EmptyState>
      )
    }
    if (search.q) {
      return (
        <EmptyState message={`No instructors match "${search.q}".`}>
          <Button variant="secondary" onClick={onClear}>
            Clear search
          </Button>
        </EmptyState>
      )
    }
    return (
      <EmptyState message="No instructors yet.">
        <RegisterLink variant="secondary" />
      </EmptyState>
    )
  }

  return (
    <DataTable
      label="Instructors"
      columns={columns}
      rows={data.items}
      getRowId={(instructor) => instructor.userId}
      onRowClick={(instructor) => void navigate(detailPath(instructor))}
      pagination={{
        page: data.page,
        size: data.size,
        totalElements: data.totalElements,
        noun: 'instructors',
        pageHref: (page) => listHref(search.q, page),
      }}
    />
  )
}

export function Component() {
  const [params] = useSearchParams()
  const search = parseSearch(instructorListSearch, params)
  const navigate = useNavigate()
  const searchInput = useRef<HTMLInputElement>(null)

  const clearSearch = () => {
    void navigate(listHref('', 1))
    searchInput.current?.focus()
  }

  return (
    <main className="flex flex-col gap-4 p-4 md:p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-semibold">Instructors</h1>
        <RegisterLink />
      </div>
      <SearchBox
        q={search.q}
        input={searchInput}
        label="Search by name"
        href={(q) => listHref(q, 1)}
      />
      <Results search={search} onClear={clearSearch} />
    </main>
  )
}
