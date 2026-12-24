import { useQuery } from '@tanstack/react-query'
import { studentTestsQuery } from '@/features/tests/api/queries'
import { formatInstant } from '@/shared/lib/dates'
import { StatusBadge, type Status } from '@/shared/ui/status-badge'
import { ListBody, Section } from './section'

/** MOCK_THEORY reads as "Mock theory". */
const words = (value: string) => value.charAt(0) + value.slice(1).toLowerCase().replaceAll('_', ' ')

export function TestsCard({ studentId }: { studentId: string }) {
  const query = useQuery(studentTestsQuery(studentId))

  return (
    <Section title="Tests">
      <ListBody query={query} what="The tests were" empty={<p>No tests scheduled yet.</p>}>
        {(tests) => (
          <ul className="flex flex-col gap-3">
            {tests
              .toSorted((a, b) => Date.parse(a.scheduledAt) - Date.parse(b.scheduledAt))
              .map((test) => (
                <li
                  key={test.id}
                  className="flex items-start gap-3 border-t pt-3 first:border-t-0 first:pt-0"
                >
                  <div className="min-w-0 flex-1">
                    <p className="font-medium">{words(test.testType)}</p>
                    <p className="text-text-muted">{formatInstant(test.scheduledAt)}</p>
                  </div>
                  {/* A decided result says more than "Completed". */}
                  <StatusBadge
                    status={
                      (test.result === 'PASS' || test.result === 'FAIL'
                        ? test.result
                        : test.status) as Status
                    }
                  />
                </li>
              ))}
          </ul>
        )}
      </ListBody>
    </Section>
  )
}
