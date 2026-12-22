import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { beforeEach, describe, expect, it } from 'vitest'
import { rejected, serveAuth, signedIn, signedOut, token } from '@/shared/testing/auth'
import { installLocks } from '@/shared/testing/locks'
import { server } from '@/shared/testing/server'
import { Component as SignInPage } from './sign-in-page'

beforeEach(installLocks)

function open(path = '/sign-in') {
  const router = createMemoryRouter(
    [
      { path: '/sign-in', Component: SignInPage },
      { path: '*', Component: () => <h1>Signed in</h1> },
    ],
    { initialEntries: [path] },
  )
  render(<RouterProvider router={router} />)
  const user = userEvent.setup()
  return {
    router,
    user,
    email: screen.getByLabelText('Email'),
    password: screen.getByLabelText('Password'),
    button: screen.getByRole('button', { name: 'Sign in' }),
    async submit() {
      await user.type(this.email, 'ada@school.test')
      await user.type(this.password, 'secret')
      await user.click(this.button)
    },
  }
}

const landedOn = async (router: ReturnType<typeof open>['router'], expected: string) =>
  waitFor(() => {
    const { pathname, search } = router.state.location
    expect(pathname + search).toBe(expected)
  })

describe('sign-in page', () => {
  it('is labelled for people and password managers', () => {
    const page = open()
    expect(screen.getByRole('heading', { level: 1, name: 'Sign in' })).toBeDefined()
    expect(page.email.getAttribute('autocomplete')).toBe('username')
    expect(page.password.getAttribute('autocomplete')).toBe('current-password')
    expect(page.password.getAttribute('type')).toBe('password')
  })

  it.each([
    ['/sign-in', '/students'],
    ['/sign-in?next=%2Finvoices%3Fstatus%3Doverdue', '/invoices?status=overdue'],
    ['/sign-in?next=https%3A%2F%2Fevil.example', '/students'],
  ])('signs an admin in from %s and opens %s', async (from, to) => {
    const calls = serveAuth('login', signedIn(token('u1')))
    const page = open(from)

    await page.submit()

    await landedOn(page.router, to)
    expect(await calls[0].json()).toEqual({ email: 'ada@school.test', password: 'secret' })
  })

  it('sends nothing for invalid fields and focuses the first one', async () => {
    const page = open()

    await page.user.click(page.button)

    expect(await screen.findByText('Enter a valid email address.')).toBeDefined()
    expect(screen.getByText('Enter your password.')).toBeDefined()
    expect(document.activeElement).toBe(page.email)
    expect(page.email.getAttribute('aria-invalid')).toBe('true')
    expect(page.email.getAttribute('aria-describedby')).toBe('email-error')
  })

  it.each([
    ['bad credentials', rejected(422), 'Invalid email or password.'],
    ['a server failure', rejected(500), 'Could not sign in. Check your connection and try again.'],
    ['a network error', () => HttpResponse.error(), 'Could not sign in. Check your connection'],
  ])('keeps the form and explains %s', async (_name, respond, message) => {
    serveAuth('login', respond)
    const page = open()

    await page.submit()

    expect((await screen.findByRole('alert')).textContent).toContain(message)
    expect(page.email).toHaveProperty('value', 'ada@school.test')
    expect(page.password).toHaveProperty('value', 'secret')
    expect(page.button).toHaveProperty('disabled', false)
  })

  it('refuses another role after signing it out', async () => {
    serveAuth('login', signedIn(token('u2', 'STUDENT')))
    const logouts = serveAuth('logout', signedOut)
    const page = open()

    await page.submit()

    expect((await screen.findByRole('alert')).textContent).toBe('This account cannot use this app.')
    expect(logouts).toHaveLength(1)
    expect(page.router.state.location.pathname).toBe('/sign-in')
  })

  it('ignores repeat clicks and Enter while signing in', async () => {
    let calls = 0
    // The answer is held back until the test has finished clicking.
    let answer = () => {}
    const held = new Promise<void>((resolve) => (answer = resolve))
    server.use(
      http.post('*/api/v1/auth/login', async () => {
        calls += 1
        await held
        return HttpResponse.json({ token: token('u1') })
      }),
    )
    const page = open()

    await page.submit()
    await page.user.click(page.button)
    await page.user.type(page.password, '{Enter}')

    expect(page.button).toHaveProperty('disabled', true)
    answer()
    await landedOn(page.router, '/students')
    expect(calls).toBe(1)
  })
})
