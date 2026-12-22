import createClient from 'openapi-fetch'
import type { paths } from './generated/user'
import { queryClient, resetApp } from './query-client'
import { unwrap } from './unwrap'

export type AuthSession = { token: string; userId: string; role: string; email?: string }

type Announcement = { type: 'signed-out' } | { type: 'signed-in'; userId: string }

export class WrongRoleError extends Error {}

// No authFetch here: these calls authenticate with the cookie, never with a bearer token.
const authApi = createClient<paths>({
  baseUrl: window.location.origin,
  credentials: 'include',
  fetch: (request: Request) => fetch(request),
})
// The browser sends the cookie itself; the generated type still asks for it.
const csrf = { header: { 'X-DPP-CSRF': '1' }, cookie: { dpp_refresh: null } }

let current: AuthSession | null = null

const channel = new BroadcastChannel('dpp-office-session')
const announce = (message: Announcement) => channel.postMessage(message)

channel.onmessage = ({ data }: MessageEvent<Announcement>) => {
  if (!current || (data.type === 'signed-in' && data.userId === current.userId)) return
  current = null
  resetApp()
}

// One cookie serves every tab, and the server ends the session if a refresh token is used twice.
const locked = async <T>(run: () => Promise<T>): Promise<T> =>
  await navigator.locks.request('dpp-session', run)

/** Claims are read for display and routing only; the services verify the token. */
function fromToken(token: string, email?: string): AuthSession {
  const payload = token.split('.')[1].replaceAll('-', '+').replaceAll('_', '/')
  const { sub, groups } = JSON.parse(atob(payload)) as { sub: string; groups: string[] }
  return { token, userId: sub, role: groups.includes('ADMIN') ? 'ADMIN' : groups[0], email }
}

async function endSession() {
  unwrap(await authApi.POST('/api/v1/auth/logout', { params: csrf }))
  current = null
  queryClient.clear()
  announce({ type: 'signed-out' })
}

/** Returns null when the server refuses the cookie, and throws when it cannot answer. */
function refresh(staleToken: string | null): Promise<AuthSession | null> {
  return locked(async () => {
    if ((current?.token ?? null) !== staleToken) return current
    const result = await authApi.POST('/api/v1/auth/refresh', { params: csrf })
    const { status } = result.response
    if (status === 401 || status === 403) return (current = null)
    const next = fromToken(unwrap(result).token)
    if (next.userId === current?.userId) next.email = current.email
    return (current = next)
  })
}

export const session = {
  current: () => current,
  refresh,
  logout: () => locked(endSession),

  login(email: string, password: string): Promise<void> {
    return locked(async () => {
      const result = await authApi.POST('/api/v1/auth/login', { body: { email, password } })
      const next = fromToken(unwrap(result).token, email)
      if (next.role !== 'ADMIN') {
        // The cookie now belongs to this account. Not logout(): the lock is not reentrant.
        await endSession().catch(() => {})
        current = null
        throw new WrongRoleError()
      }
      queryClient.clear()
      current = next
      announce({ type: 'signed-in', userId: next.userId })
    })
  },

  /** True when the signed-in user has the role, refreshing once if memory is empty. */
  async ensure(role: string): Promise<boolean> {
    if (!current) await refresh(null).catch(() => null)
    return current?.role === role
  },
}
