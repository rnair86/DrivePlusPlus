import { readFileSync } from 'node:fs'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { getMode, setMode, watchSystemMode } from './theme'

let systemIsDark = false
const query = new EventTarget()
const root = document.documentElement

function changeSystem(dark: boolean) {
  systemIsDark = dark
  query.dispatchEvent(new Event('change'))
}

beforeEach(() => {
  systemIsDark = false
  localStorage.clear()
  root.removeAttribute('data-mode')
  vi.stubGlobal('matchMedia', () =>
    Object.defineProperty(query, 'matches', { get: () => systemIsDark, configurable: true }),
  )
})

describe('theme mode', () => {
  it('defaults to system', () => {
    expect(getMode()).toBe('system')
  })

  it('persists an explicit choice and removes it for system', () => {
    setMode('dark')
    expect(localStorage.getItem('dpp-mode')).toBe('dark')
    expect(getMode()).toBe('dark')
    expect(root.dataset.mode).toBe('dark')

    setMode('system')
    expect(localStorage.getItem('dpp-mode')).toBeNull()
    expect(root.dataset.mode).toBe('light')
  })

  it('follows system changes only while on system', () => {
    const stop = watchSystemMode()
    changeSystem(true)
    expect(root.dataset.mode).toBe('dark')
    setMode('light')
    changeSystem(true)
    expect(root.dataset.mode).toBe('light')
    stop()
  })

  it('applies a choice made in another tab', () => {
    const stop = watchSystemMode()
    localStorage.setItem('dpp-mode', 'dark')
    window.dispatchEvent(new StorageEvent('storage'))
    expect(root.dataset.mode).toBe('dark')
    stop()
  })
})

describe('pre-paint script in index.html', () => {
  const script = readFileSync('index.html', 'utf8').match(/<script>([\s\S]*?)<\/script>/)![1]!

  it.each([
    [null, false, 'light'],
    [null, true, 'dark'],
    ['dark', false, 'dark'],
    ['light', true, 'light'],
    ['nonsense', true, 'dark'],
  ])('saved %s with system dark %s gives %s', (saved, dark, expected) => {
    systemIsDark = dark
    if (saved) localStorage.setItem('dpp-mode', saved)

    new Function(script)()

    expect({ ...root.dataset }).toEqual({ mode: expected, theme: 'default', density: 'compact' })
  })
})
