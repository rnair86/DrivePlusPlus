import { onlineManager, useQuery, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter, useParams } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { toast, Toaster } from 'sonner'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '@/shared/api/generated/user'
import { server } from '@/shared/testing/server'
import { instructorDetailQuery } from '../api/queries'
import { Component as EditInstructorPage } from './edit-instructor-page'

const userId = '00000000-0000-0000-0000-000000000001'
const yearsMessage = 'Enter a whole number of years, 0 or more.'
const notSaved = 'The instructor was not saved. Check your connection and try again.'

type Instructor = components['schemas']['InstructorResponse']

const instructor: Instructor = {
  userId,
  email: 'hannah@school.test',
  status: 'ACTIVE',
  firstName: 'Hannah',
  lastName: 'Lindqvist',
  phone: '555-0001',
  licenseCertNumber: 'LIC-42',
  yearsExperience: 3,
  specialties: ['Category B', 'Manual'],
  vehicleAssigned: 'Car 7',
}

/** Serves the instructor read, one answer per read, the last one repeating. */
function serveInstructor(...answers: (Instructor | number)[]) {
  const reads = answers.length ? answers : [instructor]
  let next = 0
  server.use(
    http.get('*/api/v1/instructors/:id', () => {
      const answer = reads[Math.min(next++, reads.length - 1)]!
      return typeof answer === 'number'
        ? HttpResponse.json({ status: answer }, { status: answer })
        : HttpResponse.json(answer)
    }),
  )
}

/** Saves through `respond` and records each body sent. */
function serveUpdate(respond?: (body: object) => Response | Promise<Response>) {
  const bodies: object[] = []
  server.use(
    http.put('*/api/v1/instructors/:id', async ({ request }) => {
      const body = (await request.json()) as object
      bodies.push(body)
      return respond ? respond(body) : HttpResponse.json({ ...instructor, ...body })
    }),
  )
  return bodies
}

/** Stands in for the instructor page: it shows the detail query the real page reads. */
function InstructorRecord() {
  const { id = '' } = useParams()
  const { data } = useQuery(instructorDetailQuery(id))
  if (!data) return <h1>Loading instructor record</h1>
  return (
    <>
      <h1>
        {data.firstName} {data.lastName}
      </h1>
      <p>License {data.licenseCertNumber || '-'}</p>
      <p>Years {data.yearsExperience}</p>
    </>
  )
}

function open(cached?: Instructor) {
  const router = createMemoryRouter(
    [
      { path: '/instructors', Component: () => <h1>Instructors</h1> },
      { path: '/instructors/:id', Component: InstructorRecord },
      { path: '/instructors/:id/edit', Component: EditInstructorPage },
    ],
    { initialEntries: [`/instructors/${userId}/edit`] },
  )
  // As in the app, where a read stays fresh for a while.
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: 30_000 } },
  })
  if (cached) client.setQueryData(['instructors', 'detail', userId], cached)
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, client, invalidate, user: userEvent.setup() }
}

type User = ReturnType<typeof userEvent.setup>

const field = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: false })
const prefilled = () => screen.findByDisplayValue('Lindqvist')
const saveButton = () => screen.getByRole('button', { name: 'Save changes' })

async function retype(user: User, label: string, value: string) {
  await user.clear(field(label))
  await user.type(field(label), value)
}

describe('edit instructor page', () => {
  afterEach(() => vi.restoreAllMocks())

  it('opens prefilled, with the email read only and no password field', async () => {
    serveInstructor()
    open()

    await prefilled()

    expect(screen.getByRole('heading', { level: 1, name: 'Edit instructor' })).toBeTruthy()
    expect(field('First name').value).toBe('Hannah')
    expect(field('Last name').value).toBe('Lindqvist')
    expect(field('Email').value).toBe('hannah@school.test')
    expect(field('Email').readOnly).toBe(true)
    expect(field('Phone').value).toBe('555-0001')
    expect(field('License certificate number').value).toBe('LIC-42')
    expect(field('Years of experience').value).toBe('3')
    expect(field('Specialties').value).toBe('Category B, Manual')
    expect(field('Vehicle assigned').value).toBe('Car 7')
    expect(screen.queryByLabelText(/Temporary password/)).toBeNull()
    expect(document.querySelector('input[type="password"]')).toBeNull()
  })

  it('shows blank optional fields and keeps zero years', async () => {
    serveInstructor({
      ...instructor,
      phone: null,
      licenseCertNumber: null,
      yearsExperience: 0,
      specialties: [],
      vehicleAssigned: null,
    })
    open()

    await prefilled()

    expect(field('Phone').value).toBe('')
    expect(field('License certificate number').value).toBe('')
    expect(field('Years of experience').value).toBe('0')
    expect(field('Specialties').value).toBe('')
    expect(field('Vehicle assigned').value).toBe('')
  })

  it('reads the instructor again on opening, however fresh the cached copy', async () => {
    serveInstructor({ ...instructor, phone: '555-0009' })
    open(instructor)

    await waitFor(() => expect(field('Phone').value).toBe('555-0009'))
  })

  it('offers no form from a cached copy when the instructor cannot be read again', async () => {
    serveInstructor(500)
    open(instructor)

    expect(await screen.findByRole('button', { name: 'Try again' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Save changes' })).toBeNull()
  })

  it('reads the instructor again each time the screen is opened', async () => {
    serveInstructor(instructor, { ...instructor, phone: '555-0009' })
    const { router } = open(instructor)
    await prefilled()

    await act(() => router.navigate(`/instructors/${userId}`))
    await screen.findByRole('heading', { name: 'Hannah Lindqvist' })
    await act(() => router.navigate(`/instructors/${userId}/edit`))

    await waitFor(() => expect(field('Phone').value).toBe('555-0009'))
  })

  it('shows that the instructor is loading', async () => {
    server.use(http.get('*/api/v1/instructors/:id', () => new Promise<never>(() => {})))
    open()

    expect(await screen.findByText('Loading instructor…')).toBeTruthy()
  })

  it('says so when reading the instructor is not allowed', async () => {
    serveInstructor(403)
    open()

    expect(await screen.findByText('You do not have access to this.')).toBeTruthy()
  })

  it('says an unknown instructor was not found, with a way back', async () => {
    serveInstructor(404)
    open()

    expect(await screen.findByRole('heading', { name: 'Instructor not found' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Back to instructors' }).getAttribute('href')).toBe(
      '/instructors',
    )
  })

  it('offers to try again when the instructor does not load', async () => {
    serveInstructor(500, instructor)
    const { user } = open()

    await user.click(await screen.findByRole('button', { name: 'Try again' }))

    expect(await prefilled()).toBeTruthy()
  })

  it('saves changed license and years, refreshes instructors and shows them on the instructor page', async () => {
    serveInstructor(instructor, {
      ...instructor,
      licenseCertNumber: 'LIC-99',
      yearsExperience: 12,
    })
    const bodies = serveUpdate()
    const { router, invalidate, user } = open(instructor)
    const toasted = vi.spyOn(toast, 'success')
    await prefilled()

    await retype(user, 'License certificate number', 'LIC-99')
    await retype(user, 'Years of experience', '12')
    await user.click(saveButton())

    expect(await screen.findByRole('heading', { name: 'Hannah Lindqvist' })).toBeTruthy()
    expect(toasted).toHaveBeenCalledWith('Instructor details saved.')
    await waitFor(() => expect(screen.getByText('License LIC-99')).toBeTruthy())
    expect(screen.getByText('Years 12')).toBeTruthy()
    expect(bodies).toEqual([
      {
        firstName: 'Hannah',
        lastName: 'Lindqvist',
        phone: '555-0001',
        specialties: ['Category B', 'Manual'],
        vehicleAssigned: 'Car 7',
        licenseCertNumber: 'LIC-99',
        yearsExperience: 12,
      },
    ])
    expect(bodies[0]).not.toHaveProperty('email')
    expect(bodies[0]).not.toHaveProperty('password')
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['instructors'] })
    expect(router.state.location.pathname).toBe(`/instructors/${userId}`)
  })

  it('sends an empty string to clear a blank license number', async () => {
    serveInstructor(instructor, { ...instructor, licenseCertNumber: null })
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()

    await user.clear(field('License certificate number'))
    await user.click(saveButton())

    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ licenseCertNumber: '' })
  })

  it('trims values, sends blank optional fields as null and splits specialties', async () => {
    serveInstructor()
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()

    await retype(user, 'First name', '  Hannah  ')
    await user.clear(field('Phone'))
    await user.type(field('Phone'), '   ')
    await retype(user, 'Specialties', 'Manual, Category B, Manual')
    await user.clear(field('Vehicle assigned'))
    await user.click(saveButton())

    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies).toEqual([
      {
        firstName: 'Hannah',
        lastName: 'Lindqvist',
        phone: null,
        specialties: ['Manual', 'Category B'],
        vehicleAssigned: null,
        licenseCertNumber: 'LIC-42',
        yearsExperience: 3,
      },
    ])
  })

  it('shows field errors for missing names and negative years, focuses the first and sends nothing', async () => {
    serveInstructor()
    const bodies = serveUpdate()
    const { router, user } = open()
    await prefilled()

    await user.clear(field('First name'))
    await retype(user, 'Years of experience', '-1')
    await user.click(saveButton())

    expect(await screen.findByText('Enter a first name.')).toBeTruthy()
    expect(screen.getByText(yearsMessage)).toBeTruthy()
    expect(document.activeElement).toBe(field('First name'))
    expect(field('Years of experience').getAttribute('aria-invalid')).toBe('true')
    expect(bodies).toEqual([])
    expect(router.state.location.pathname).toBe(`/instructors/${userId}/edit`)
  })

  it('refuses negative years even when every other field is valid', async () => {
    serveInstructor()
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()

    await retype(user, 'Years of experience', '-1')
    await user.click(saveButton())

    expect(await screen.findByText(yearsMessage)).toBeTruthy()
    expect(document.activeElement).toBe(field('Years of experience'))
    expect(bodies).toEqual([])
  })

  it('refuses oversized years or specialty without calling the API', async () => {
    serveInstructor()
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()

    await retype(user, 'Years of experience', '2147483648')
    await retype(user, 'Specialties', 'a'.repeat(51))
    await user.click(saveButton())

    expect(await screen.findByText(yearsMessage)).toBeTruthy()
    expect(screen.getByText('Use at most 50 characters per specialty.')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it.each([
    [400, undefined, 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [422, undefined, 'Something went wrong. Try again.'],
    [500, undefined, notSaved],
  ])('keeps what was typed after a %i', async (status, type, message) => {
    serveInstructor()
    serveUpdate(() => HttpResponse.json({ status, type, detail: `secret ${userId}` }, { status }))
    const { router, user } = open()
    await prefilled()

    await retype(user, 'First name', 'Jo')
    await user.click(saveButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(field('First name').value).toBe('Jo')
    expect(document.body.textContent).not.toContain('secret')
    expect(router.state.location.pathname).toBe(`/instructors/${userId}/edit`)
  })

  it('says the instructor was not saved when the network fails', async () => {
    serveInstructor()
    serveUpdate(() => HttpResponse.error())
    const { user } = open()
    await prefilled()

    await user.click(saveButton())

    expect((await screen.findByRole('alert')).textContent).toBe(notSaved)
  })

  it('reports the failure at once when the browser is offline', async () => {
    serveInstructor()
    serveUpdate(() => HttpResponse.error())
    const { user } = open()
    await prefilled()
    onlineManager.setOnline(false)

    try {
      await user.click(saveButton())

      expect((await screen.findByRole('alert')).textContent).toBe(notSaved)
    } finally {
      onlineManager.setOnline(true)
    }
  })

  it('locks the fields while saving and ignores repeat submits', async () => {
    serveInstructor()
    let finish = () => {}
    const held = new Promise<void>((resolve) => (finish = resolve))
    const bodies = serveUpdate(async () => {
      await held
      return HttpResponse.json(instructor)
    })
    const { user } = open()
    await prefilled()
    await retype(user, 'First name', 'Jo')

    await user.dblClick(saveButton())
    await user.type(field('First name'), '{Enter}')

    await waitFor(() => expect(saveButton()).toHaveProperty('disabled', true))
    for (const label of ['First name', 'License certificate number', 'Years of experience']) {
      expect(field(label).closest('fieldset')).toHaveProperty('disabled', true)
    }
    finish()
    expect(await screen.findByRole('heading', { name: 'Hannah Lindqvist' })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('can be submitted again after a failed save', async () => {
    serveInstructor(instructor, { ...instructor, firstName: 'Jo' })
    let attempts = 0
    const bodies = serveUpdate(() =>
      ++attempts === 1
        ? HttpResponse.json({ status: 500 }, { status: 500 })
        : HttpResponse.json({ ...instructor, firstName: 'Jo' }),
    )
    const { router, user } = open()
    await prefilled()
    await retype(user, 'First name', 'Jo')

    await user.click(saveButton())
    await screen.findByRole('alert')
    await waitFor(() => expect(field('First name')).toHaveProperty('disabled', false))
    await user.click(saveButton())

    expect(await screen.findByRole('heading', { name: 'Jo Lindqvist' })).toBeTruthy()
    expect(bodies).toHaveLength(2)
    expect(router.state.location.pathname).toBe(`/instructors/${userId}`)
  })

  it('sends one save when submitted twice before the button can disable', async () => {
    serveInstructor()
    const bodies = serveUpdate()
    const { router, user } = open()
    await prefilled()
    await retype(user, 'First name', 'Jo')

    const form = saveButton().closest('form')!
    form.requestSubmit()
    form.requestSubmit()

    await waitFor(() => expect(router.state.location.pathname).toBe(`/instructors/${userId}`))
    expect(bodies).toHaveLength(1)
  })

  it('goes back to the instructor on cancel', async () => {
    serveInstructor()
    const { router, user } = open()
    await prefilled()

    const cancel = screen.getByRole('link', { name: 'Cancel' })
    expect(cancel.getAttribute('href')).toBe(`/instructors/${userId}`)
    await user.click(cancel)

    expect(await screen.findByRole('heading', { name: 'Hannah Lindqvist' })).toBeTruthy()
    expect(router.state.location.pathname).toBe(`/instructors/${userId}`)
  })
})
