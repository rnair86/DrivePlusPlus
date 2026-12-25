import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { rejected, serveAuth, signedIn, signedOut, token } from '@/shared/testing/auth'
import { installLocks } from '@/shared/testing/locks'

beforeEach(() => {
  installLocks()
  localStorage.clear()
})

async function open() {
  serveAuth('refresh', signedIn(token('u1')))
  vi.resetModules()
  const { routes } = await import('./router')
  const { Providers } = await import('./providers')
  const router = createMemoryRouter(routes, { initialEntries: ['/students'] })
  render(
    <Providers>
      <RouterProvider router={router} />
    </Providers>,
  )
  await screen.findByRole('heading', { name: 'Students' }, { timeout: 5000 })
  return { router, user: userEvent.setup() }
}

describe('Shell', () => {
  it('offers only the screens that exist', async () => {
    await open()

    const links = within(screen.getByRole('navigation', { name: 'Main' })).getAllByRole('link')

    expect(links.map((link) => link.textContent)).toEqual(['Students', 'Instructors', 'Courses'])
    expect(links[0].getAttribute('aria-current')).toBe('page')
  })

  it('closes the drawer after a screen is chosen', async () => {
    const { user } = await open()

    await user.click(screen.getByRole('button', { name: 'Open navigation' }))
    await user.click(within(screen.getByRole('dialog')).getByRole('link', { name: 'Students' }))

    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('switches the colour mode and remembers it', async () => {
    const { user } = await open()

    await user.click(screen.getByRole('button', { name: 'Colour mode' }))
    await user.click(screen.getByRole('menuitemradio', { name: 'Dark' }))

    expect(document.documentElement.dataset.mode).toBe('dark')
    expect(localStorage.getItem('dpp-mode')).toBe('dark')
  })

  it('signs out and returns to sign-in', async () => {
    const { router, user } = await open()
    const logouts = serveAuth('logout', signedOut)

    await user.click(screen.getByRole('button', { name: 'Account' }))
    await user.click(screen.getByRole('menuitem', { name: 'Sign out' }))

    await screen.findByRole('heading', { name: 'Sign in' }, { timeout: 5000 })
    expect(router.state.location.pathname).toBe('/sign-in')
    expect(logouts).toHaveLength(1)
  })

  it('stays signed in and says so when sign-out fails', async () => {
    const { router, user } = await open()
    serveAuth('logout', rejected(503))

    await user.click(screen.getByRole('button', { name: 'Account' }))
    await user.click(screen.getByRole('menuitem', { name: 'Sign out' }))

    expect((await screen.findByRole('alert')).textContent).toContain('You are still signed in')
    expect(router.state.location.pathname).toBe('/students')
  })
})
