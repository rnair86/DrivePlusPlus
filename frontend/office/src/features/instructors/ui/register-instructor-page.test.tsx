import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter, useParams } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as RegisterInstructorPage } from './register-instructor-page'

const userId = '00000000-0000-0000-0000-000000000001'
const yearsMessage = 'Enter a whole number of years, 0 or more.'
const created = () => HttpResponse.json({ userId }, { status: 201 })
const problem = (status: number, type?: string) => () =>
  HttpResponse.json({ status, type, detail: `secret ${userId}` }, { status })

/** Serves registration from `respond` and records each body sent. */
function serveRegistration(respond: () => Response | Promise<Response> = created) {
  const bodies: unknown[] = []
  server.use(
    http.post('*/api/v1/instructors', async ({ request }) => {
      bodies.push(await request.json())
      return respond()
    }),
  )
  return bodies
}

function InstructorPage() {
  return <h1>Instructor {useParams().id}</h1>
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/instructors', Component: () => <h1>Instructors</h1> },
      { path: '/instructors/new', Component: RegisterInstructorPage },
      { path: '/instructors/:id', Component: InstructorPage },
    ],
    { initialEntries: ['/instructors/new'] },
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
const submitButton = () => screen.getByRole('button', { name: 'Register instructor' })

async function fillRequired(user: User) {
  await user.type(field('Email'), 'hannah@school.test')
  await user.type(field('Temporary password'), 'temp-pass')
  await user.type(field('First name'), 'Hannah')
  await user.type(field('Last name'), 'Lindqvist')
}

describe('register instructor page', () => {
  it('registers, refreshes the instructor queries and opens the new instructor', async () => {
    const bodies = serveRegistration()
    const { router, invalidate, user } = open()

    await fillRequired(user)
    await user.type(field('Phone'), '555-0100')
    await user.type(field('License certificate number'), 'LIC-42')
    await user.clear(field('Years of experience'))
    await user.type(field('Years of experience'), '7')
    await user.type(field('Specialties'), 'Category B, , Manual, Category B ')
    await user.type(field('Vehicle assigned'), 'Car 7')
    await user.click(submitButton())

    expect(await screen.findByRole('heading', { name: `Instructor ${userId}` })).toBeTruthy()
    expect(await screen.findByText('Hannah Lindqvist registered.')).toBeTruthy()
    expect(bodies).toEqual([
      {
        email: 'hannah@school.test',
        password: 'temp-pass',
        firstName: 'Hannah',
        lastName: 'Lindqvist',
        phone: '555-0100',
        licenseCertNumber: 'LIC-42',
        yearsExperience: 7,
        specialties: ['Category B', 'Manual'],
        vehicleAssigned: 'Car 7',
      },
    ])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['instructors'] })
    expect(router.state.location.pathname).toBe(`/instructors/${userId}`)
  })

  it('sends zero years and an empty specialties list when they are blank', async () => {
    const bodies = serveRegistration()
    const { user } = open()

    await fillRequired(user)
    await user.click(submitButton())

    expect(await screen.findByRole('heading', { name: `Instructor ${userId}` })).toBeTruthy()
    expect(bodies).toEqual([
      {
        email: 'hannah@school.test',
        password: 'temp-pass',
        firstName: 'Hannah',
        lastName: 'Lindqvist',
        phone: null,
        licenseCertNumber: null,
        yearsExperience: 0,
        specialties: [],
        vehicleAssigned: null,
      },
    ])
  })

  it('shows field errors for missing names and negative years, focuses the first and sends nothing', async () => {
    const bodies = serveRegistration()
    const { user } = open()

    await user.type(field('Email'), 'hannah@school.test')
    await user.type(field('Temporary password'), 'temp-pass')
    await user.clear(field('Years of experience'))
    await user.type(field('Years of experience'), '-1')
    await user.click(submitButton())

    expect(await screen.findByText('Enter a first name.')).toBeTruthy()
    expect(screen.getByText('Enter a last name.')).toBeTruthy()
    expect(screen.getByText(yearsMessage)).toBeTruthy()
    expect(document.activeElement).toBe(field('First name'))
    expect(field('Years of experience').getAttribute('aria-invalid')).toBe('true')
    expect(bodies).toEqual([])
  })

  it('refuses negative years even when every other field is valid', async () => {
    const bodies = serveRegistration()
    const { user } = open()

    await fillRequired(user)
    await user.clear(field('Years of experience'))
    await user.type(field('Years of experience'), '-1')
    await user.click(submitButton())

    expect(await screen.findByText(yearsMessage)).toBeTruthy()
    expect(document.activeElement).toBe(field('Years of experience'))
    expect(bodies).toEqual([])
  })

  it('refuses an oversized password or specialty without calling the API', async () => {
    const bodies = serveRegistration()
    const { user } = open()

    await fillRequired(user)
    await user.clear(field('Temporary password'))
    await user.click(field('Temporary password'))
    await user.paste('a'.repeat(129))
    await user.type(field('Specialties'), 'a'.repeat(51))
    await user.click(submitButton())

    expect(await screen.findByText('Use at most 128 characters.')).toBeTruthy()
    expect(screen.getByText('Use at most 50 characters per specialty.')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it.each([
    [409, 'urn:dpp:email-already-registered', 'A user with this email already exists.'],
    [400, undefined, 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, 'The instructor was not saved. Check your connection and try again.'],
  ])('keeps what was typed after a %i', async (status, type, message) => {
    serveRegistration(problem(status, type))
    const { router, user } = open()

    await fillRequired(user)
    await user.type(field('Phone'), '555-0100')
    await user.type(field('Specialties'), 'Manual')
    await user.click(submitButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(field('First name').value).toBe('Hannah')
    expect(field('Last name').value).toBe('Lindqvist')
    expect(field('Email').value).toBe('hannah@school.test')
    expect(field('Temporary password').value).toBe('temp-pass')
    expect(field('Phone').value).toBe('555-0100')
    expect(field('Specialties').value).toBe('Manual')
    expect(field('Years of experience').value).toBe('0')
    expect(document.body.textContent).not.toContain('secret')
    expect(router.state.location.pathname).toBe('/instructors/new')
  })

  it('says the instructor was not saved when the network fails', async () => {
    serveRegistration(() => HttpResponse.error())
    const { user } = open()

    await fillRequired(user)
    await user.click(submitButton())

    expect((await screen.findByRole('alert')).textContent).toBe(
      'The instructor was not saved. Check your connection and try again.',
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
        'The instructor was not saved. Check your connection and try again.',
      )
    } finally {
      onlineManager.setOnline(true)
    }
  })

  it('locks the fields while saving and ignores repeat submits', async () => {
    let finish = () => {}
    const held = new Promise<void>((resolve) => (finish = resolve))
    const bodies = serveRegistration(async () => {
      await held
      return created()
    })
    const { user } = open()

    await fillRequired(user)
    await user.dblClick(submitButton())
    await user.type(field('First name'), '{Enter}')

    await vi.waitFor(() => expect(submitButton()).toHaveProperty('disabled', true))
    expect(field('First name').closest('fieldset')).toHaveProperty('disabled', true)
    finish()
    expect(await screen.findByRole('heading', { name: `Instructor ${userId}` })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('creates one instructor when submitted twice before the button can disable', async () => {
    const bodies = serveRegistration()
    const { user } = open()
    await fillRequired(user)

    const form = submitButton().closest('form')!
    form.requestSubmit()
    form.requestSubmit()

    expect(await screen.findByRole('heading', { name: `Instructor ${userId}` })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('can be submitted again after a failed save', async () => {
    let attempts = 0
    const bodies = serveRegistration(() =>
      ++attempts === 1 ? new HttpResponse(null, { status: 500 }) : created(),
    )
    const { user } = open()
    await fillRequired(user)

    await user.click(submitButton())
    await screen.findByRole('alert')
    await vi.waitFor(() => expect(field('First name')).toHaveProperty('disabled', false))
    await user.click(submitButton())

    expect(await screen.findByRole('heading', { name: `Instructor ${userId}` })).toBeTruthy()
    expect(bodies).toHaveLength(2)
  })

  it('returns to the instructors list on Cancel', async () => {
    const { router, user } = open()

    await user.click(screen.getByRole('link', { name: 'Cancel' }))

    expect(await screen.findByRole('heading', { name: 'Instructors' })).toBeTruthy()
    expect(router.state.location.pathname).toBe('/instructors')
  })
})
