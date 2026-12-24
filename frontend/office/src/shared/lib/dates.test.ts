import { afterEach, describe, expect, it, vi } from 'vitest'
import { formatDate, formatInstant, formatTime, schoolTimeZone, today } from './dates'

const zone = process.env.TZ
afterEach(() => {
  process.env.TZ = zone
  vi.unstubAllEnvs()
  vi.resetModules()
})

describe('dates', () => {
  it.each(['Pacific/Auckland', 'America/Los_Angeles', 'Pacific/Kiritimati', 'Pacific/Pago_Pago'])(
    'keeps the calendar day and the school zone when the browser is in %s',
    (browserZone) => {
      process.env.TZ = browserZone
      expect(Intl.DateTimeFormat().resolvedOptions().timeZone).toBe(browserZone)
      expect(formatDate('2026-07-12')).toBe('12 Jul 2026')
      expect(formatInstant('2026-07-12T13:30:00Z')).toMatch(/^12 Jul 2026, 9:30\sAM$/)
      expect(formatTime('09:30:00')).toMatch(/^9:30\sAM$/)
    },
  )

  it('takes today from the school zone', () => {
    vi.useFakeTimers({ now: new Date('2026-07-12T02:00:00Z') })
    expect(today()).toBe('2026-07-11')
    vi.useRealTimers()
  })

  it('moves the day when the school zone does', () => {
    expect(formatInstant('2026-07-12T02:00:00Z')).toMatch(/^11 Jul 2026, 10:00\sPM$/)
  })

  it('uses America/New_York unless VITE_SCHOOL_TIME_ZONE says otherwise', async () => {
    expect(schoolTimeZone).toBe('America/New_York')
    vi.stubEnv('VITE_SCHOOL_TIME_ZONE', 'Europe/London')
    vi.resetModules()
    const london = await import('./dates')
    expect(london.formatInstant('2026-07-12T13:30:00Z')).toMatch(/^12 Jul 2026, 2:30\sPM$/)
  })
})
