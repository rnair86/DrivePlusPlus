import { afterEach, describe, expect, it, vi } from 'vitest'
import { formatMoney } from './money'

afterEach(() => {
  vi.unstubAllEnvs()
  vi.resetModules()
})

describe('formatMoney', () => {
  it('shows the symbol and two decimals', () => {
    expect(formatMoney(250)).toBe('$250.00')
    expect(formatMoney(1234.5)).toBe('$1,234.50')
  })

  it('uses VITE_CURRENCY and keeps two decimals', async () => {
    vi.stubEnv('VITE_CURRENCY', 'JPY')
    vi.resetModules()
    const yen = await import('./money')
    expect(yen.formatMoney(250)).toBe('¥250.00')
  })
})
