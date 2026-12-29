import { useQuery } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/user'
import { buttonClass } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { StatusBadge } from '@/shared/ui/status-badge'
import { instructorDetailQuery } from '../api/queries'

type Instructor = components['schemas']['InstructorResponse']

function Detail({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-(length:--font-size-label) text-text-muted">{label}</dt>
      <dd className="wrap-anywhere">{children}</dd>
    </div>
  )
}

function Specialties({ values }: { values: string[] }) {
  if (values.length === 0) return <>-</>
  return (
    <ul className="flex flex-wrap gap-1.5">
      {values.map((value, index) => (
        <li
          key={`${value}-${index}`}
          className="rounded-sm bg-neutral-bg px-2 py-0.5 text-(length:--font-size-label) leading-4 font-medium text-neutral-text"
        >
          {value}
        </li>
      ))}
    </ul>
  )
}

function years(count: number) {
  return `${count} ${count === 1 ? 'year' : 'years'}`
}

function Record({ instructor, action }: { instructor: Instructor; action?: ReactNode }) {
  return (
    <>
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="min-w-0 text-2xl font-semibold wrap-anywhere">
          {instructor.firstName} {instructor.lastName}
        </h1>
        <StatusBadge status={instructor.status} />
        <div className="ml-auto flex flex-wrap gap-3">
          <Link
            to={`/instructors/${instructor.userId}/edit`}
            className={buttonClass({ variant: 'secondary' })}
          >
            Edit
          </Link>
          {action}
        </div>
      </div>
      <Card>
        <dl className="grid gap-3 sm:grid-cols-3">
          <Detail label="Email">{instructor.email}</Detail>
          <Detail label="Phone">{instructor.phone || '-'}</Detail>
          <Detail label="License certificate number">{instructor.licenseCertNumber || '-'}</Detail>
          <Detail label="Years of experience">{years(instructor.yearsExperience)}</Detail>
          <Detail label="Specialties">
            <Specialties values={instructor.specialties} />
          </Detail>
          <Detail label="Vehicle assigned">{instructor.vehicleAssigned || '-'}</Detail>
        </dl>
      </Card>
    </>
  )
}

export function InstructorPage({ action }: { action?: (instructor: Instructor) => ReactNode }) {
  const { id = '' } = useParams()
  const { data, error, refetch } = useQuery(instructorDetailQuery(id))

  return (
    <main className="flex flex-col gap-8 p-4 md:p-6">
      {data ? (
        <Record key={id} instructor={data} action={action?.(data)} />
      ) : error instanceof ApiError && error.status === 404 ? (
        <div className="flex flex-col items-start gap-3">
          <h1 className="text-2xl font-semibold">Instructor not found</h1>
          <Link to="/instructors" className="text-primary underline underline-offset-4">
            Back to instructors
          </Link>
        </div>
      ) : error ? (
        <ErrorState
          message={
            error instanceof ApiError && error.status === 403
              ? 'You do not have access to this.'
              : 'The instructor was not loaded. Check your connection and try again.'
          }
          onRetry={() => void refetch()}
        />
      ) : (
        <LoadingRows label="Loading instructor…" />
      )}
    </main>
  )
}

export function Component() {
  return <InstructorPage />
}
