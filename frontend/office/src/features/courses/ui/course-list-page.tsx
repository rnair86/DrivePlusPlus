import { useQuery } from '@tanstack/react-query'
import { Plus } from 'lucide-react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import type { components } from '@/shared/api/generated/course'
import { ApiError } from '@/shared/api/errors'
import { formatMoney } from '@/shared/lib/money'
import { parseSearch } from '@/shared/lib/search'
import { buttonClass } from '@/shared/ui/button'
import { columnHelper, DataTable } from '@/shared/ui/data-table'
import { EmptyState, ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { StatusBadge } from '@/shared/ui/status-badge'
import { courseListQuery } from '../api/queries'
import { courseListSearch, type CourseListSearch } from '../model/search'
import { TypeChip } from './type-chip'

type Course = components['schemas']['CourseResponse']

const detailPath = (course: Course) => `/courses/${course.id}`

const column = columnHelper<Course>()
const columns = column.columns([
  column.accessor('title', {
    header: 'Title',
    cell: ({ row: { original } }) => (
      <Link to={detailPath(original)} className="font-medium wrap-anywhere hover:underline">
        {original.title}
      </Link>
    ),
  }),
  column.accessor('courseType', {
    header: 'Type',
    cell: (info) => <TypeChip type={info.getValue()} />,
  }),
  column.accessor('durationHours', { header: 'Duration (hours)', meta: { numeric: true } }),
  column.accessor('price', {
    header: 'Price',
    meta: { numeric: true },
    cell: (info) => formatMoney(info.getValue()),
  }),
  column.accessor('active', {
    header: 'Status',
    cell: (info) => <StatusBadge status={info.getValue() ? 'ACTIVE' : 'INACTIVE'} />,
  }),
])

const listHref = (page: number) => `?${new URLSearchParams({ page: String(page) })}`

function NewCourseLink({ variant }: { variant?: 'secondary' }) {
  return (
    <Link to="/courses/new" className={buttonClass({ variant })}>
      <Plus aria-hidden />
      New course
    </Link>
  )
}

function Results({ search }: { search: CourseListSearch }) {
  const navigate = useNavigate()
  const { data, error, isPlaceholderData, refetch } = useQuery(courseListQuery(search))
  const loading = <LoadingRows label="Loading courses…" />

  if (!data) {
    if (!error) return loading
    const message =
      error instanceof ApiError && error.status === 403
        ? 'You do not have access to this.'
        : 'The courses were not loaded. Check your connection and try again.'
    return <ErrorState message={message} onRetry={() => void refetch()} />
  }

  if (data.items.length === 0) {
    // An empty answer for the previous page says nothing about this one.
    if (isPlaceholderData) return loading
    if (data.totalElements > 0) {
      return (
        <EmptyState message="No courses on this page.">
          <Link to={listHref(1)} className={buttonClass({ variant: 'secondary' })}>
            Go to the first page
          </Link>
        </EmptyState>
      )
    }
    return (
      <EmptyState message="No courses yet.">
        <NewCourseLink variant="secondary" />
      </EmptyState>
    )
  }

  return (
    <DataTable
      label="Courses"
      columns={columns}
      rows={data.items}
      getRowId={(course) => course.id}
      onRowClick={(course) => void navigate(detailPath(course))}
      pagination={{
        page: data.page,
        size: data.size,
        totalElements: data.totalElements,
        noun: 'courses',
        pageHref: listHref,
      }}
    />
  )
}

export function Component() {
  const [params] = useSearchParams()

  return (
    <main className="flex flex-col gap-4 p-4 md:p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-semibold">Courses</h1>
        <NewCourseLink />
      </div>
      <Results search={parseSearch(courseListSearch, params)} />
    </main>
  )
}
