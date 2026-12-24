import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as RegisterStudentPage } from './register-student-page'

const userId = '00000000-0000-0000-0000-000000000001'
const guardianMessage = 'Enter a guardian contact. Students under 18 need one.'
const created = () => HttpResponse.json({ userId }, { status: 201 })
const problem = (status: number, type?: string) => () =>
  HttpResponse.json({ status, type, detail: `secret ${userId}` }, { status })

/** Serves registration from `respond` and records each body sent. */
function serveRegistration(respond: () => Response | Promise<Response> = created) {
  const bodies: unknown[] = []
  server.use(
    http.post('*/api/v1/students', async ({ request }) => {
      bodies.push(await request.json())
      return respond()
    }),
  )
  return bodies
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/students', Component: () => <h1>Students</h1> },
      { path: '/students/new', Component: RegisterStudentPage },
      { path: '/students/:id/enrol', Component: () => <h1>Enrol</h1> },
    ],
    { initialEntries: ['/students/new'] },
  )
  const client = new QueryClient()
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, invalidate, user: userEvent.setup() }
}

type User = ReturnType<typeof userEvent.setup>

const field = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: false })
const submitButton = () => screen.getByRole('button', { name: 'Register student' })

async function fillRequired(user: User) {
  await user.type(field('First name'), 'Ana')
  await user.type(field('Last name'), 'Silva')
  await user.type(field('Email'), 'ana@school.test')
  await user.type(field('Temporary password'), 'temp-pass')
}

describe('register student page', () => {
  it('registers, refreshes the list and moves on to enrolment', async () => {
    const bodies = serveRegistration()
    const { router, invalidate, user } = open()

    await fillRequired(user)
    await user.click(submitButton())

    expect(await screen.findByRole('heading', { name: 'Enrol' })).toBeTruthy()
    expect(await screen.findByText('Ana Silva registered.')).toBeTruthy()
    expect(bodies).toEqual([
      {
        firstName: 'Ana',
        lastName: 'Silva',
        email: 'ana@school.test',
        password: 'temp-pass',
        phone: null,
        dateOfBirth: null,
        guardianContact: null,
      },
    ])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['students'] })
    expect(router.state.location.pathname).toBe(`/students/${userId}/enrol`)
    expect(router.state.location.state).toEqual({ fromRegister: true, studentName: 'Ana Silva' })
  })

  it('asks a minor for a guardian on blur and submit, without calling the API', async () => {
    const bodies = serveRegistration()
    const { user } = open()

    await user.type(field('Date of birth'), '2020-01-01')
    await user.click(field('Guardian contact'))
    await user.tab()
    expect(await screen.findByText(guardianMessage)).toBeTruthy()

    await fillRequired(user)
    await user.click(submitButton())

    expect(screen.getByText(guardianMessage)).toBeTruthy()
    expect(document.activeElement).toBe(field('Guardian contact'))
    expect(bodies).toEqual([])
  })

  it('focuses the first invalid field in page order', async () => {
    const { user } = open()

    await user.type(field('Date of birth'), '2999-01-01')
    await user.click(submitButton())

    expect(await screen.findByText('Enter a first name.')).toBeTruthy()
    expect(document.activeElement).toBe(field('First name'))
  })

  it('drops the guardian error once the date of birth is an adult one', async () => {
    const { user } = open()

    await user.type(field('Date of birth'), '2020-01-01')
    await user.click(field('Guardian contact'))
    await user.tab()
    expect(await screen.findByText(guardianMessage)).toBeTruthy()
    await user.clear(field('Date of birth'))
    await user.type(field('Date of birth'), '1990-01-01')

    expect(screen.queryByText(guardianMessage)).toBeNull()
  })

  it('drops a guardian error that submit raised once the date is an adult one', async () => {
    const { user } = open()

    await user.type(field('Date of birth'), '2020-01-01')
    await user.click(submitButton())
    expect(await screen.findByText(guardianMessage)).toBeTruthy()
    await user.clear(field('Date of birth'))
    await user.type(field('Date of birth'), '1990-01-01')

    expect(screen.queryByText(guardianMessage)).toBeNull()
  })

  it.each(['2999-01-01', '0012-03-04'])('refuses %s as a date of birth', async (dateOfBirth) => {
    const bodies = serveRegistration()
    const { user } = open()

    await fillRequired(user)
    await user.type(field('Date of birth'), dateOfBirth)
    await user.type(field('Guardian contact'), 'Mum')
    await user.click(submitButton())

    expect(await screen.findByText('Enter a valid date of birth.')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it.each([
    [409, 'urn:dpp:email-already-registered', 'A user with this email already exists.'],
    [422, 'urn:dpp:minor-missing-guardian', guardianMessage],
    [400, undefined, 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, 'The student was not saved. Check your connection and try again.'],
  ])('keeps what was typed after a %i', async (status, type, message) => {
    serveRegistration(problem(status, type))
    const { user } = open()

    await fillRequired(user)
    await user.click(submitButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(field('First name').value).toBe('Ana')
    expect(field('Email').value).toBe('ana@school.test')
    expect(field('Temporary password').value).toBe('temp-pass')
    expect(document.body.textContent).not.toContain('secret')
  })

  it('says the student was not saved when the network fails', async () => {
    serveRegistration(() => HttpResponse.error())
    const { user } = open()

    await fillRequired(user)
    await user.click(submitButton())

    expect((await screen.findByRole('alert')).textContent).toBe(
      'The student was not saved. Check your connection and try again.',
    )
  })

  it('reports the failure at once when the browser is offline', async () => {
    serveRegistration(() => HttpResponse.error())
    const { user } = open()
    await fillRequired(user)
    onlineManager.setOnline(false)

    try {
      await user.click(submitButton())

      expect((await screen.findByRole('alert')).textContent).toBe(
        'The student was not saved. Check your connection and try again.',
      )
    } finally {
      onlineManager.setOnline(true)
    }
  })

  it('ignores repeat clicks while saving', async () => {
    let finish = () => {}
    const held = new Promise<void>((resolve) => (finish = resolve))
    const bodies = serveRegistration(async () => {
      await held
      return created()
    })
    const { user } = open()

    await fillRequired(user)
    await user.dblClick(submitButton())
    await user.click(submitButton())
    await user.type(field('First name'), '{Enter}')

    expect(submitButton()).toHaveProperty('disabled', true)
    finish()
    expect(await screen.findByRole('heading', { name: 'Enrol' })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })
})
