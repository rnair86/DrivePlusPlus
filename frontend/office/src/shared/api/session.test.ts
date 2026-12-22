import { http, HttpResponse } from 'msw/http'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { rejected, serveAuth, signedIn, signedOut, token } from '../testing/auth'
import { installLocks } from '../testing/locks'
import { server } from '../testing/server'

vi.mock('../lib/reload', () => ({ reload: vi.fn() }))

const channels: BroadcastChannel[] = []

/** A fresh module graph, as a new tab would have. */
async function openTab() {
  vi.resetModules()
  const { session, WrongRoleError } = await import('./session')
  const { reload } = await import('../lib/reload')
  const { queryClient } = await import('./query-client')
  return { session, WrongRoleError, reload: vi.mocked(reload), queryClient }
}

function listen() {
  const messages: unknown[] = []
  const channel = new BroadcastChannel('dpp-office-session')
  channel.onmessage = (event) => messages.push(event.data)
  channels.push(channel)
  return messages
}

const settle = () => new Promise((resolve) => setTimeout(resolve, 50))

beforeEach(() => {
  installLocks()
  vi.restoreAllMocks()
  vi.clearAllMocks()
})
afterEach(() => channels.splice(0).forEach((channel) => channel.close()))

describe('login', () => {
  it('holds the session in memory and announces the user', async () => {
    const calls = serveAuth('login', signedIn(token('u1')))
    const messages = listen()
    const setItem = vi.spyOn(Storage.prototype, 'setItem')
    const sent = vi.spyOn(globalThis, 'fetch')
    const { session } = await openTab()

    await session.login('ada@school.test', 'secret')

    expect(session.current()).toEqual({
      token: token('u1'),
      userId: 'u1',
      role: 'ADMIN',
      email: 'ada@school.test',
    })
    expect(await calls[0].json()).toEqual({ email: 'ada@school.test', password: 'secret' })
    // MSW drops the credentials mode, so read it from the request handed to fetch.
    expect((sent.mock.calls[0][0] as Request).credentials).toBe('include')
    expect(setItem).not.toHaveBeenCalled()
    await vi.waitFor(() => expect(messages).toEqual([{ type: 'signed-in', userId: 'u1' }]))
  })

  it('admits an account that lists ADMIN after another group', async () => {
    const claims = btoa(JSON.stringify({ sub: 'u1', groups: ['INSTRUCTOR', 'ADMIN'] }))
    serveAuth('login', signedIn(`header.${claims}.sig`))
    const { session } = await openTab()

    await session.login('a@school.test', 'x')

    expect(session.current()?.role).toBe('ADMIN')
  })

  it('empties the cache filled before the sign-in', async () => {
    serveAuth('login', signedIn(token('u1')))
    const { session, queryClient } = await openTab()
    queryClient.setQueryData(['students'], [1])

    await session.login('a@school.test', 'x')

    expect(queryClient.getQueryData(['students'])).toBeUndefined()
  })

  it.each(['STUDENT', 'INSTRUCTOR'])('signs a %s out again and keeps nothing', async (role) => {
    serveAuth('login', signedIn(token('u2', role)))
    const logouts = serveAuth('logout', signedOut)
    const { session, WrongRoleError } = await openTab()

    await expect(session.login('s@school.test', 'secret')).rejects.toBeInstanceOf(WrongRoleError)

    expect(logouts).toHaveLength(1)
    expect(logouts[0].headers.get('X-DPP-CSRF')).toBe('1')
    expect(logouts[0].headers.has('Authorization')).toBe(false)
    expect(session.current()).toBeNull()
  })

  it('still reports the wrong role when the logout call fails', async () => {
    serveAuth('login', signedIn(token('u2', 'STUDENT')))
    serveAuth('logout', rejected(500))
    const { session, WrongRoleError } = await openTab()
    await expect(session.login('s@school.test', 'x')).rejects.toBeInstanceOf(WrongRoleError)
  })

  it('throws the status for bad credentials', async () => {
    serveAuth('login', rejected(422))
    const { session } = await openTab()
    await expect(session.login('a@school.test', 'x')).rejects.toMatchObject({ status: 422 })
    expect(session.current()).toBeNull()
  })
})

describe('refresh', () => {
  it('sends the CSRF header and no Authorization header', async () => {
    const calls = serveAuth('refresh', signedIn(token('u1')))
    const sent = vi.spyOn(globalThis, 'fetch')
    const { session } = await openTab()

    expect(await session.refresh(null)).toMatchObject({ userId: 'u1', role: 'ADMIN' })

    expect(calls[0].headers.get('X-DPP-CSRF')).toBe('1')
    expect(calls[0].headers.has('Authorization')).toBe(false)
    expect((sent.mock.calls[0][0] as Request).credentials).toBe('include')
  })

  it('calls the server once for callers holding the same stale token', async () => {
    const calls = serveAuth('refresh', signedIn(token('u1')))
    const { session } = await openTab()

    const [first, second] = await Promise.all([session.refresh(null), session.refresh(null)])

    expect(calls).toHaveLength(1)
    expect(second).toEqual(first)
  })

  it.each([401, 403])('drops the session on %i', async (status) => {
    serveAuth('login', signedIn(token('u1')))
    serveAuth('refresh', rejected(status))
    const { session } = await openTab()
    await session.login('a@school.test', 'x')

    expect(await session.refresh(token('u1'))).toBeNull()
    expect(session.current()).toBeNull()
  })

  it.each([
    ['the same user', 'u1', 'a@school.test'],
    ['another user', 'u9', undefined],
  ])('keeps the email only for %s', async (_name, userId, email) => {
    serveAuth('login', signedIn(token('u1')))
    serveAuth('refresh', signedIn(token(userId, 'ADMIN', 2)))
    const { session } = await openTab()
    await session.login('a@school.test', 'x')

    await session.refresh(token('u1'))

    expect(session.current()?.email).toBe(email)
  })

  it('keeps the session when the server fails', async () => {
    serveAuth('login', signedIn(token('u1')))
    serveAuth('refresh', rejected(503))
    const { session } = await openTab()
    await session.login('a@school.test', 'x')

    await expect(session.refresh(token('u1'))).rejects.toMatchObject({ status: 503 })
    expect(session.current()?.userId).toBe('u1')
  })
})

describe('ensure', () => {
  it('refreshes once when memory is empty', async () => {
    const calls = serveAuth('refresh', signedIn(token('u1')))
    const { session } = await openTab()
    expect(await session.ensure('ADMIN')).toBe(true)
    expect(await session.ensure('ADMIN')).toBe(true)
    expect(calls).toHaveLength(1)
  })

  it.each([
    ['there is no cookie', rejected(401)],
    ['the server fails', rejected(500)],
    ['the role differs', signedIn(token('u2', 'STUDENT'))],
  ])('is false when %s', async (_name, respond) => {
    serveAuth('refresh', respond)
    const { session } = await openTab()
    expect(await session.ensure('ADMIN')).toBe(false)
  })
})

describe('the session lock', () => {
  it.each(['login', 'logout'] as const)('holds %s back until a refresh ends', async (name) => {
    let release = () => {}
    const held = new Promise<void>((resolve) => (release = resolve))
    server.use(
      http.post('*/api/v1/auth/refresh', async () => {
        await held
        return HttpResponse.json({ token: token('u1') })
      }),
    )
    const calls = serveAuth(name, name === 'login' ? signedIn(token('u1')) : signedOut)
    const { session } = await openTab()

    const refreshing = session.refresh(null)
    const next = name === 'login' ? session.login('a@school.test', 'x') : session.logout()
    await settle()
    expect(calls).toHaveLength(0)
    release()
    await Promise.all([refreshing, next])

    expect(calls).toHaveLength(1)
  })
})

describe('logout and other tabs', () => {
  it('empties the cache of the tab that signs out', async () => {
    serveAuth('logout', signedOut)
    const { session, queryClient } = await openTab()
    queryClient.setQueryData(['students'], [1])

    await session.logout()

    expect(queryClient.getQueryData(['students'])).toBeUndefined()
  })

  it('logs out with the CSRF header, clears memory and announces it', async () => {
    serveAuth('login', signedIn(token('u1')))
    const logouts = serveAuth('logout', signedOut)
    const messages = listen()
    const { session } = await openTab()
    await session.login('a@school.test', 'x')

    await session.logout()

    expect(logouts[0].headers.get('X-DPP-CSRF')).toBe('1')
    expect(logouts[0].headers.has('Authorization')).toBe(false)
    expect(session.current()).toBeNull()
    await vi.waitFor(() => expect(messages.at(-1)).toEqual({ type: 'signed-out' }))
  })

  it.each([
    ['signs out', { type: 'signed-out' }],
    ['signs in as someone else', { type: 'signed-in', userId: 'u9' }],
  ])('clears the cache and reloads when another tab %s', async (_name, message) => {
    serveAuth('login', signedIn(token('u1')))
    const { session, reload, queryClient } = await openTab()
    await session.login('a@school.test', 'x')
    queryClient.setQueryData(['students'], [1])
    const other = new BroadcastChannel('dpp-office-session')
    channels.push(other)

    other.postMessage(message)

    await vi.waitFor(() => expect(reload).toHaveBeenCalled())
    expect(queryClient.getQueryData(['students'])).toBeUndefined()
  })

  it('ignores the same user, and everything while signed out', async () => {
    serveAuth('login', signedIn(token('u1')))
    const { session, reload } = await openTab()
    const other = new BroadcastChannel('dpp-office-session')
    channels.push(other)

    other.postMessage({ type: 'signed-out' })
    await settle()
    await session.login('a@school.test', 'x')
    other.postMessage({ type: 'signed-in', userId: 'u1' })
    await settle()

    expect(reload).not.toHaveBeenCalled()
  })
})
