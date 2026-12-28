import { describe, expect, it } from 'vitest'
import {
  sessionSchema,
  toAddSessionPayload,
  toMoveSessionPayload,
  type SessionValues,
} from './session'

const batch = { startDate: '2026-05-12', endDate: '2026-06-20' }

const valid: SessionValues = {
  sessionDate: '2026-05-20',
  startTime: '09:00',
  endTime: '11:00',
  location: '',
}

function messageFor(patch: Partial<SessionValues>) {
  const result = sessionSchema(batch).safeParse({ ...valid, ...patch })
  return result.success ? undefined : result.error.issues[0]?.message
}

describe('session schema', () => {
  it.each([
    [{ sessionDate: '' }, 'Enter a date.'],
    [{ sessionDate: '2026-02-30' }, 'Enter a valid date.'],
    [{ sessionDate: '2026-05-11' }, 'Date must be within the batch dates.'],
    [{ sessionDate: '2026-06-21' }, 'Date must be within the batch dates.'],
    [{ startTime: '' }, 'Enter a start time.'],
    [{ startTime: '9:00' }, 'Enter a valid start time.'],
    [{ startTime: '24:00' }, 'Enter a valid start time.'],
    [{ endTime: '' }, 'Enter an end time.'],
    [{ endTime: '25:00' }, 'Enter a valid end time.'],
    [{ startTime: '11:00', endTime: '11:00' }, 'End time must be after the start time.'],
    [{ startTime: '11:00', endTime: '10:59' }, 'End time must be after the start time.'],
    [{ startTime: '09:00:00.5', endTime: '09:00:00.50' }, 'End time must be after the start time.'],
    [{ startTime: '09:00', endTime: '09:00:00.0' }, 'End time must be after the start time.'],
    [{ location: 'a'.repeat(201) }, 'Use at most 200 characters.'],
  ] as const)('refuses %o', (patch, message) => {
    expect(messageFor(patch)).toBe(message)
  })

  it.each([
    { sessionDate: '2026-05-12' },
    { sessionDate: '2026-06-20' },
    { startTime: '09:00', endTime: '09:01' },
    { startTime: '09:00', endTime: '09:00:01' },
    { startTime: '09:00:00.5', endTime: '09:00:00.75' },
    { location: 'a'.repeat(200) },
    { location: '   ' },
  ])('accepts %o', (patch) => {
    expect(messageFor(patch)).toBeUndefined()
  })

  it('sends only the entered date and times when moving a session', () => {
    expect(toMoveSessionPayload(batch, { ...valid, location: 'Training Yard A' })).toEqual({
      sessionDate: '2026-05-20',
      startTime: '09:00',
      endTime: '11:00',
    })
    expect(
      toMoveSessionPayload(batch, {
        sessionDate: '2026-06-20',
        startTime: '23:30',
        endTime: '23:45:30',
        location: '  Highway Loop  ',
      }),
    ).toEqual({
      sessionDate: '2026-06-20',
      startTime: '23:30',
      endTime: '23:45:30',
    })
  })

  it('applies the add validation when moving a session', () => {
    expect(() => toMoveSessionPayload(batch, { ...valid, sessionDate: '2026-06-21' })).toThrow()
    expect(() =>
      toMoveSessionPayload(batch, { ...valid, startTime: '11:00', endTime: '11:00' }),
    ).toThrow()
    expect(() => toMoveSessionPayload(batch, { ...valid, sessionDate: '' })).toThrow()
  })

  it('ignores the stored location length when moving a session', () => {
    const longLocation = 'a'.repeat(201)
    expect(messageFor({ location: longLocation })).toBe('Use at most 200 characters.')
    expect(toMoveSessionPayload(batch, { ...valid, location: longLocation })).toEqual({
      sessionDate: '2026-05-20',
      startTime: '09:00',
      endTime: '11:00',
    })
  })

  it('sends the entered date and times unchanged, with a blank location as null', () => {
    expect(toAddSessionPayload(batch, valid)).toEqual({
      sessionDate: '2026-05-20',
      startTime: '09:00',
      endTime: '11:00',
      location: null,
    })
    expect(
      toAddSessionPayload(batch, {
        sessionDate: '2026-06-20',
        startTime: '23:30',
        endTime: '23:45:30',
        location: '  Training Yard A  ',
      }),
    ).toEqual({
      sessionDate: '2026-06-20',
      startTime: '23:30',
      endTime: '23:45:30',
      location: 'Training Yard A',
    })
  })
})
