import { cleanup, render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { StatusBadge, type Status } from './status-badge'

const tones: Record<string, Status[]> = {
  success: ['ACTIVE', 'PAID', 'PASS', 'HELD', 'SENT'],
  info: ['CONFIRMED', 'RESCHEDULED', 'SCHEDULED', 'IN_PROGRESS', 'PLANNED'],
  warning: ['PENDING', 'SUSPENDED', 'NO_SHOW', 'DEFERRED', 'UNCERTAIN'],
  error: ['OVERDUE', 'FAIL', 'FAILED'],
  neutral: [
    'COMPLETED',
    'CANCELLED',
    'WITHDRAWN',
    'ARCHIVED',
    'SUPPRESSED',
    'EXPIRED',
    'CLAIMED',
    'LEARNER',
    'PROVISIONAL',
    'FULL',
    'INACTIVE',
  ],
}

describe('StatusBadge', () => {
  it.each(Object.entries(tones))('uses the %s token pair', (tone, statuses) => {
    for (const status of statuses) {
      const { container } = render(<StatusBadge status={status} />)
      expect(container.firstElementChild?.className).toContain(`bg-${tone}-bg`)
      expect(container.firstElementChild?.className).toContain(`text-${tone}-text`)
      cleanup()
    }
  })

  it('shows the word in sentence case', () => {
    render(<StatusBadge status="NO_SHOW" />)

    expect(screen.getByText('No show')).toBeDefined()
  })
})
