import { http, HttpResponse } from 'msw/http'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { rejected, serveAuth, signedIn, token } from '../testing/auth'
import { installLocks } from '../testing/locks'
import { server } from '../testing/server'

vi.mock('../lib/reload', () => ({ reload: vi.fn() }))

const stale = token('u1', 'ADMIN', 1)
const fresh = token('u1', 'ADMIN', 2)

/** Signs in with the stale token, which the API then answers with 401. */
async function openTab() {
  vi.resetModules()
  const { session } = await import('./session')
  const { userApi } = await import('./clients')
  const { reload } = await import('../lib/reload')
  const { queryClient } = await import('./query-client')
  serveAuth('login', signedIn(stale))
  await session.login('a@school.test', 'x')
  const students = () => userApi.GET('/api/v1/students', {})
  return { session, students, reload: vi.mocked(reload), queryClient }
}

/** The students endpoint; only the listed tokens are accepted. */
function serveStudents(...accepted: string[]) {
  const sent: (string | null)[] = []
  server.use(
    http.get('*/api/v1/students', ({ request }) => {
      const header = request.headers.get('Authorization')
      sent.push(header)
      return accepted.some((value) => header === `Bearer ${value}`)
        ? HttpResponse.json({ items: [] })
        : new HttpResponse(null, { status: 401 })
    }),
  )
  return sent
}

beforeEach(() => {
  installLocks()
  vi.clearAllMocks()
})

describe('authFetch', () => {
  it('sends the bearer token', async () => {
    const sent = serveStudents(stale)
    const { students } = await openTab()
    expect((await students()).response.status).toBe(200)
    expect(sent).toEqual([`Bearer ${stale}`])
  })

  it('refreshes once for two simultaneous 401s and retries both', async () => {
    const sent = serveStudents(fresh)
    const { students } = await openTab()
    const refreshes = serveAuth('refresh', signedIn(fresh))

    const results = await Promise.all([students(), students()])

    expect(results.map((result) => result.response.status)).toEqual([200, 200])
    expect(refreshes).toHaveLength(1)
    expect(refreshes[0].headers.get('X-DPP-CSRF')).toBe('1')
    expect(refreshes[0].headers.has('Authorization')).toBe(false)
    expect(sent.filter((header) => header === `Bearer ${fresh}`)).toHaveLength(2)
  })

  it('retries only once', async () => {
    const sent = serveStudents()
    const { students } = await openTab()
    serveAuth('refresh', signedIn(fresh))
    expect((await students()).response.status).toBe(401)
    expect(sent).toHaveLength(2)
  })

  it('resends the body on the retry', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post('*/api/v1/students', async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: bodies.length === 1 ? 401 : 201 })
      }),
    )
    await openTab()
    serveAuth('refresh', signedIn(fresh))
    const { authFetch } = await import('./auth-fetch')

    const response = await authFetch(
      new Request(`${window.location.origin}/api/v1/students`, {
        method: 'POST',
        body: JSON.stringify({ name: 'Ada' }),
      }),
    )

    expect(response.status).toBe(201)
    expect(bodies).toEqual([{ name: 'Ada' }, { name: 'Ada' }])
  })

  it('does not retry as a different user, and reloads with an empty cache', async () => {
    const other = token('u9')
    const sent = serveStudents(other)
    const { students, reload, queryClient } = await openTab()
    queryClient.setQueryData(['students'], [1])
    serveAuth('refresh', signedIn(other))

    expect((await students()).response.status).toBe(401)

    expect(sent).toHaveLength(1)
    expect(reload).toHaveBeenCalled()
    expect(queryClient.getQueryData(['students'])).toBeUndefined()
  })

  it('reloads to sign-in when the refresh is refused', async () => {
    serveStudents()
    const { students, reload } = await openTab()
    serveAuth('refresh', rejected(401))
    expect((await students()).response.status).toBe(401)
    expect(reload).toHaveBeenCalled()
  })

  it('fails the request, without reloading, when the refresh cannot be answered', async () => {
    serveStudents()
    const { students, reload } = await openTab()
    serveAuth('refresh', rejected(503))
    await expect(students()).rejects.toMatchObject({ status: 503 })
    expect(reload).not.toHaveBeenCalled()
  })

  it('leaves a 401 alone when there is no session', async () => {
    serveStudents()
    vi.resetModules()
    const { userApi } = await import('./clients')
    // An unhandled refresh request would fail this test.
    expect((await userApi.GET('/api/v1/students', {})).response.status).toBe(401)
  })
})
