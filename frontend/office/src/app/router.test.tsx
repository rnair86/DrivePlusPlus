import { render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { rejected, serveAuth, signedIn, token } from '@/shared/testing/auth'
import { installLocks } from '@/shared/testing/locks'

beforeEach(installLocks)

async function open(path: string) {
  vi.resetModules()
  const { routes } = await import('./router')
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(<RouterProvider router={router} />)
  return router
}

describe('requireAdmin', () => {
  it('sends a visitor to sign-in and remembers the address', async () => {
    serveAuth('refresh', rejected(401))
    const router = await open('/students?q=ada')

    // The first lazy load of the page compiles it, which can take more than a second.
    const heading = await screen.findByRole('heading', { name: 'Sign in' }, { timeout: 5000 })
    expect(heading).toBeDefined()
    expect(router.state.location.search).toBe('?next=%2Fstudents%3Fq%3Dada')
  })

  it('restores the session with the cookie and opens students from the root', async () => {
    const refreshes = serveAuth('refresh', signedIn(token('u1')))
    const router = await open('/')

    expect(await screen.findByRole('heading', { name: 'Students' })).toBeDefined()
    await waitFor(() => expect(router.state.location.pathname).toBe('/students'))
    expect(refreshes).toHaveLength(1)
  })

  it('refuses a session that is not an admin', async () => {
    serveAuth('refresh', signedIn(token('u2', 'INSTRUCTOR')))
    await open('/students')
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeDefined()
  })
})
