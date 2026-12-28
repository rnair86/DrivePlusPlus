import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import { AccountStatusAction } from '@/features/accounts/ui/account-status-dialog'
import { RecordPaymentDialog } from '@/features/invoices/ui/record-payment-dialog'
import { studentDetailQuery } from '@/features/students/api/queries'
import { ApiError } from '@/shared/api/errors'
import type { components as payments } from '@/shared/api/generated/payment'
import type { components } from '@/shared/api/generated/user'
import { formatDate } from '@/shared/lib/dates'
import { buttonClass } from '@/shared/ui/button'
import { ErrorState, LoadingRows } from '@/shared/ui/state-blocks'
import { StatusBadge } from '@/shared/ui/status-badge'
import { AppointmentsCard } from './student-record/appointments-card'
import { EnrolmentsCard } from './student-record/enrolments-card'
import { InvoicesCard } from './student-record/invoices-card'
import { LateInvoiceBanner } from './student-record/late-invoice-banner'
import { Field, loadError, Section } from './student-record/section'
import { TestsCard } from './student-record/tests-card'

type Student = components['schemas']['StudentResponse']
type Invoice = payments['schemas']['InvoiceResponse']

function Profile({ student }: { student: Student }) {
  return (
    <Section title="Profile">
      <dl className="grid gap-3 sm:grid-cols-2">
        <Field label="Email">{student.email}</Field>
        <Field label="Phone">{student.phone || '-'}</Field>
        <Field label="Date of birth">
          {student.dateOfBirth ? formatDate(student.dateOfBirth) : '-'}
        </Field>
        <Field label="Guardian contact">{student.guardianContact || '-'}</Field>
      </dl>
    </Section>
  )
}

function Record({ student }: { student: Student }) {
  // Set by the page that enrols the student, so it is history state and not ours to trust.
  const state = useLocation().state as { awaitingInvoiceForEnrollmentId?: unknown } | null
  const awaited = state?.awaitingInvoiceForEnrollmentId
  // The invoice as it was when the dialog opened: a refetch must not change what a retry sends.
  const [paying, setPaying] = useState<Invoice>()

  return (
    <>
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="min-w-0 text-2xl font-semibold wrap-anywhere">
          {student.firstName} {student.lastName}
        </h1>
        <StatusBadge status={student.status} />
        <StatusBadge status={student.licenseStage} />
        <div className="ml-auto flex flex-wrap gap-3">
          <Link
            to={`/students/${student.userId}/edit`}
            className={buttonClass({ variant: 'secondary' })}
          >
            Edit
          </Link>
          <Link
            to={`/students/${student.userId}/enrol`}
            className={buttonClass({ variant: 'secondary' })}
          >
            Enrol in a course
          </Link>
          <AccountStatusAction
            userId={student.userId}
            name={`${student.firstName} ${student.lastName}`}
            status={student.status}
            queryKey={['students']}
          />
        </div>
      </div>
      {typeof awaited === 'string' && (
        <LateInvoiceBanner key={awaited} studentId={student.userId} enrollmentId={awaited} />
      )}
      <div className="grid items-start gap-8 lg:grid-cols-2">
        <Profile student={student} />
        <EnrolmentsCard studentId={student.userId} />
        <div className="min-w-0 lg:col-span-2">
          <InvoicesCard studentId={student.userId} onRecordPayment={setPaying} />
        </div>
        <AppointmentsCard studentId={student.userId} />
        <TestsCard studentId={student.userId} />
      </div>
      {paying && <RecordPaymentDialog invoice={paying} onClose={() => setPaying(undefined)} />}
    </>
  )
}

export function Component() {
  const { id = '' } = useParams()
  const { data, error, refetch } = useQuery(studentDetailQuery(id))

  return (
    <main className="flex flex-col gap-8 p-4 md:p-6">
      {data ? (
        <Record key={id} student={data} />
      ) : error instanceof ApiError && error.status === 404 ? (
        <div className="flex flex-col items-start gap-3">
          <h1 className="text-2xl font-semibold">Student not found</h1>
          <Link to="/students" className="text-primary underline underline-offset-4">
            Back to students
          </Link>
        </div>
      ) : error ? (
        <ErrorState message={loadError(error, 'The student was')} onRetry={() => void refetch()} />
      ) : (
        <LoadingRows label="Loading student…" />
      )}
    </main>
  )
}
