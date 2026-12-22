export type Mode = 'light' | 'dark' | 'system'

const KEY = 'dpp-mode'

// The choice when storage refuses it: it lasts until reload.
let unsaved: Mode | undefined

const systemDark = () => window.matchMedia('(prefers-color-scheme: dark)')

export function getMode(): Mode {
  if (unsaved) return unsaved
  try {
    const saved = localStorage.getItem(KEY)
    return saved === 'light' || saved === 'dark' ? saved : 'system'
  } catch {
    return 'system'
  }
}

function apply(mode: Mode) {
  const dark = mode === 'dark' || (mode === 'system' && systemDark().matches)
  document.documentElement.dataset.mode = dark ? 'dark' : 'light'
}

export function setMode(mode: Mode) {
  try {
    if (mode === 'system') localStorage.removeItem(KEY)
    else localStorage.setItem(KEY, mode)
    unsaved = undefined
  } catch {
    unsaved = mode
  }
  apply(mode)
}

/** Follows system changes and choices made in other tabs. Returns the cleanup. */
export function watchMode(): () => void {
  const query = systemDark()
  const sync = () => apply(getMode())
  query.addEventListener('change', sync)
  window.addEventListener('storage', sync)
  return () => {
    query.removeEventListener('change', sync)
    window.removeEventListener('storage', sync)
  }
}
