import { z } from 'zod'

// The sessions location column is VARCHAR(200).
const maxLocation = 200

const isoDate = z.iso.date()
const isoTime = z.iso.time()

// Wall-clock times as seconds, so optional and fractional seconds compare without Date.
function timeSeconds(time: string) {
  const [clock, fraction = ''] = time.split('.')
  const [hours, minutes, seconds = '0'] = clock.split(':')
  return (
    Number(hours) * 3600 +
    Number(minutes) * 60 +
    Number(seconds) +
    (fraction ? Number(`0.${fraction}`) : 0)
  )
}

export type SessionBatch = { startDate: string; endDate: string }

const sessionFields = (batch: SessionBatch) =>
  z
    .object({
      sessionDate: z
        .string()
        .trim()
        .min(1, { error: 'Enter a date.', abort: true })
        .pipe(z.iso.date({ error: 'Enter a valid date.' })),
      startTime: z
        .string()
        .trim()
        .min(1, { error: 'Enter a start time.', abort: true })
        .pipe(z.iso.time({ error: 'Enter a valid start time.' })),
      endTime: z
        .string()
        .trim()
        .min(1, { error: 'Enter an end time.', abort: true })
        .pipe(z.iso.time({ error: 'Enter a valid end time.' })),
    })
    .refine(
      (session) =>
        !isoDate.safeParse(session.sessionDate).success ||
        (session.sessionDate >= batch.startDate && session.sessionDate <= batch.endDate),
      {
        path: ['sessionDate'],
        error: 'Date must be within the batch dates.',
        when: () => true,
      },
    )
    .refine(
      (session) =>
        !isoTime.safeParse(session.startTime).success ||
        !isoTime.safeParse(session.endTime).success ||
        timeSeconds(session.endTime) > timeSeconds(session.startTime),
      {
        path: ['endTime'],
        error: 'End time must be after the start time.',
        when: () => true,
      },
    )

export const sessionSchema = (batch: SessionBatch) =>
  sessionFields(batch).extend({
    location: z.string().trim().max(maxLocation, `Use at most ${maxLocation} characters.`),
  })

// Location is read only and not sent when moving, so a stored value is not validated here.
export const moveSessionSchema = (batch: SessionBatch) =>
  sessionFields(batch).extend({ location: z.string() })

export type SessionValues = z.input<ReturnType<typeof sessionSchema>>

export function toAddSessionPayload(batch: SessionBatch, values: SessionValues) {
  const session = sessionSchema(batch).parse(values)
  return {
    sessionDate: session.sessionDate,
    startTime: session.startTime,
    endTime: session.endTime,
    location: session.location || null,
  }
}

export function toMoveSessionPayload(batch: SessionBatch, values: SessionValues) {
  const session = moveSessionSchema(batch).parse(values)
  return {
    sessionDate: session.sessionDate,
    startTime: session.startTime,
    endTime: session.endTime,
  }
}
