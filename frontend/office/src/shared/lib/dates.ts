import { TZDate } from '@date-fns/tz'
import { format, parseISO } from 'date-fns'

export const schoolTimeZone = import.meta.env.VITE_SCHOOL_TIME_ZONE || 'America/New_York'

const DATE = 'd MMM yyyy'

/** The school's calendar date now, as YYYY-MM-DD. */
export function today(): string {
  return format(new TZDate(Date.now(), schoolTimeZone), 'yyyy-MM-dd')
}

/** A calendar date such as 2026-07-12. parseISO reads it as local midnight, so the day holds. */
export function formatDate(date: string): string {
  return format(parseISO(date), DATE)
}

/** A school wall-clock time such as 09:30:00, shown in the reader's locale. */
export function formatTime(time: string): string {
  const [hours, minutes] = time.split(':').map(Number)
  return new Intl.DateTimeFormat(undefined, { timeStyle: 'short', timeZone: 'UTC' }).format(
    Date.UTC(2000, 0, 1, hours, minutes),
  )
}

/** An instant such as 2026-07-12T13:30:00Z, shown in the school time zone. */
export function formatInstant(instant: string): string {
  const day = format(new TZDate(instant, schoolTimeZone), DATE)
  const time = new Intl.DateTimeFormat(undefined, {
    timeStyle: 'short',
    timeZone: schoolTimeZone,
  }).format(Date.parse(instant))
  return `${day}, ${time}`
}
