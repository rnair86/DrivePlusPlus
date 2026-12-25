const tones = {
  success: 'bg-success-bg text-success-text',
  info: 'bg-info-bg text-info-text',
  warning: 'bg-warning-bg text-warning-text',
  error: 'bg-error-bg text-error-text',
  neutral: 'bg-neutral-bg text-neutral-text',
}

// Every status word in DESIGN.md, spelled as the services send it.
const statuses = {
  ACTIVE: 'success',
  PAID: 'success',
  PASS: 'success',
  HELD: 'success',
  SENT: 'success',
  CONFIRMED: 'info',
  RESCHEDULED: 'info',
  SCHEDULED: 'info',
  IN_PROGRESS: 'info',
  PLANNED: 'info',
  PENDING: 'warning',
  SUSPENDED: 'warning',
  NO_SHOW: 'warning',
  DEFERRED: 'warning',
  UNCERTAIN: 'warning',
  OVERDUE: 'error',
  FAIL: 'error',
  FAILED: 'error',
  COMPLETED: 'neutral',
  CANCELLED: 'neutral',
  WITHDRAWN: 'neutral',
  ARCHIVED: 'neutral',
  SUPPRESSED: 'neutral',
  EXPIRED: 'neutral',
  CLAIMED: 'neutral',
  LEARNER: 'neutral',
  PROVISIONAL: 'neutral',
  FULL: 'neutral',
  INACTIVE: 'neutral',
} as const satisfies Record<string, keyof typeof tones>

export type Status = keyof typeof statuses

export function StatusBadge({ status }: { status: Status }) {
  const word = status.charAt(0) + status.slice(1).toLowerCase().replaceAll('_', ' ')
  return (
    <span
      className={`inline-flex rounded-sm px-2 py-0.5 text-(length:--font-size-label) leading-4 font-medium whitespace-nowrap ${tones[statuses[status]]}`}
    >
      {word}
    </span>
  )
}
