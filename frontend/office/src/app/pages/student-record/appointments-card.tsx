import { useQuery } from '@tanstack/react-query'
import { studentAppointmentsQuery } from '@/features/appointments/api/queries'
import { formatInstant } from '@/shared/lib/dates'
import { StatusBadge, type Status } from '@/shared/ui/status-badge'
import { InstructorName } from './instructor-name'
import { ListBody, Section } from './section'

export function AppointmentsCard({ studentId }: { studentId: string }) {
  const query = useQuery(studentAppointmentsQuery(studentId))

  return (
    <Section title="Appointments">
      <ListBody query={query} what="The appointments were" empty={<p>No appointments yet.</p>}>
        {(appointments) => (
          <ul className="flex flex-col gap-3">
            {appointments
              .toSorted((a, b) => Date.parse(a.startAt) - Date.parse(b.startAt))
              .map((appointment) => (
                <li
                  key={appointment.id}
                  className="flex items-start gap-3 border-t pt-3 first:border-t-0 first:pt-0"
                >
                  <div className="min-w-0 flex-1">
                    <p className="font-medium">{formatInstant(appointment.startAt)}</p>
                    <p className="wrap-anywhere text-text-muted">
                      <InstructorName id={appointment.instructorId} />
                    </p>
                  </div>
                  <StatusBadge status={appointment.status as Status} />
                </li>
              ))}
          </ul>
        )}
      </ListBody>
    </Section>
  )
}
