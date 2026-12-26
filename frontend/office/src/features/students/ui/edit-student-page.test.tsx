import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as EditStudentPage } from './edit-student-page'

const userId = '00000000-0000-0000-0000-000000000001'
const student = {
  userId,
  email: 'ada@school.test',
  status: 'ACTIVE',
  firstName: 'Ada',
  lastName: 'Lovelace',
  phone: '555-0001',
  dateOfBirth: '1990-07-12',
  guardianContact: null as string | null,
  licenseStage: 'PROVISIONAL',
}

/** Serves the student, one answer per read, the last one repeating. */
function serveStudent(...answers: (typeof student | number)[]) {
  const reads = answers.length ? answers : [student]
  let next = 0
  server.use(
    http.get('*/api/v1/students/:id', () => {
      const answer = reads[Math.min(next++, reads.length - 1)]!
      return typeof answer === 'number'
        ? HttpResponse.json({ status: answer }, { status: answer })
        : HttpResponse.json(answer)
    }),
  )
}

function open(cached?: typeof student) {
  const router = createMemoryRouter(
    [
      { path: '/students', Component: () => <h1>Students</h1> },
      { path: '/students/:id', Component: () => <h1>Record</h1> },
      { path: '/students/:id/edit', Component: EditStudentPage },
    ],
    { initialEntries: [`/students/${userId}/edit`] },
  )
  // As in the app, where a read stays fresh for a while.
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: 30_000 } },
  })
  if (cached) client.setQueryData(['students', 'detail', userId], cached)
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, client, invalidate, user: userEvent.setup() }
}

const guardianMessage = 'Enter a guardian contact. Students under 18 need one.'
const notSaved = 'The student was not saved. Check your connection and try again.'

/** Saves through `respond` and records each body sent. */
function serveUpdate(respond?: () => Response | Promise<Response>) {
  const bodies: object[] = []
  server.use(
    http.put('*/api/v1/students/:id', async ({ request }) => {
      const body = (await request.json()) as object
      bodies.push(body)
      return respond ? respond() : HttpResponse.json({ ...student, ...body })
    }),
  )
  return bodies
}

const saveButton = () => screen.getByRole('button', { name: 'Save changes' })

async function retype(user: ReturnType<typeof userEvent.setup>, label: string, value: string) {
  await user.clear(field(label))
  await user.type(field(label), value)
}

const field = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: false })
const prefilled = () => screen.findByDisplayValue('Lovelace')

describe('edit student page', () => {
  it('opens prefilled, with the email read only', async () => {
    serveStudent()
    open()

    await prefilled()

    expect(field('First name').value).toBe('Ada')
    expect(field('Phone').value).toBe('555-0001')
    expect(field('Date of birth').value).toBe('1990-07-12')
    expect(field('Guardian contact').value).toBe('')
    expect(field('License stage').value).toBe('PROVISIONAL')
    expect(field('Email').value).toBe('ada@school.test')
    expect(field('Email').readOnly).toBe(true)
  })

  it('takes newer data into untouched fields and keeps what was typed', async () => {
    serveStudent(student, { ...student, firstName: 'Augusta', phone: '555-0009' })
    const { client, user } = open()
    await prefilled()
    await user.clear(field('Phone'))
    await user.type(field('Phone'), '555-7777')

    await act(() => client.refetchQueries())

    await waitFor(() => expect(field('First name').value).toBe('Augusta'))
    expect(field('Phone').value).toBe('555-7777')
  })

  it('reads the student again on opening, however fresh the cached copy', async () => {
    serveStudent({ ...student, phone: '555-0009' })
    open(student)

    await waitFor(() => expect(field('Phone').value).toBe('555-0009'))
  })

  it('offers no form from a cached copy when the student cannot be read again', async () => {
    serveStudent(500)
    open(student)

    expect(await screen.findByRole('button', { name: 'Try again' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Save changes' })).toBeNull()
  })

  it('reads the student again each time the screen is opened', async () => {
    serveStudent(student, { ...student, phone: '555-0009' })
    const { router } = open()
    await prefilled()

    await act(() => router.navigate(`/students/${userId}`))
    await screen.findByRole('heading', { name: 'Record' })
    await act(() => router.navigate(`/students/${userId}/edit`))

    await waitFor(() => expect(field('Phone').value).toBe('555-0009'))
  })

  it('keeps what was typed when a later read fails', async () => {
    serveStudent(student, 500)
    const { client, user } = open()
    await prefilled()
    await retype(user, 'First name', 'Augusta')

    await act(() => client.refetchQueries())

    expect(field('First name').value).toBe('Augusta')
  })

  it('keeps a validation message when newer data arrives', async () => {
    serveStudent(student, { ...student, phone: '555-0009' })
    const { client, user } = open()
    await prefilled()
    await user.clear(field('First name'))
    await user.tab()
    expect(await screen.findByText('Enter a first name.')).toBeTruthy()

    await act(() => client.refetchQueries())

    await waitFor(() => expect(field('Phone').value).toBe('555-0009'))
    expect(screen.getByText('Enter a first name.')).toBeTruthy()
  })

  it('shows that the student is loading', async () => {
    server.use(http.get('*/api/v1/students/:id', () => new Promise<never>(() => {})))
    open()

    expect(await screen.findByText('Loading student…')).toBeTruthy()
  })

  it('says so when reading the student is not allowed', async () => {
    serveStudent(403)
    open()

    expect(await screen.findByText('You do not have access to this.')).toBeTruthy()
  })

  it('says an unknown student was not found, with a way back', async () => {
    serveStudent(404)
    open()

    expect(await screen.findByRole('heading', { name: 'Student not found' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Back to students' }).getAttribute('href')).toBe(
      '/students',
    )
  })

  it('offers to try again when the student does not load', async () => {
    serveStudent(500, student)
    const { user } = open()

    await user.click(await screen.findByRole('button', { name: 'Try again' }))

    expect(await prefilled()).toBeTruthy()
  })

  it('saves every editable field, refreshes students and returns to the record', async () => {
    // No read succeeds after the first, so only the response can put the new name in the cache.
    serveStudent(student, 500)
    const bodies = serveUpdate()
    const { router, client, invalidate, user } = open()
    await prefilled()

    await retype(user, 'First name', 'Augusta')
    await user.selectOptions(field('License stage'), 'FULL')
    await user.click(saveButton())

    expect(await screen.findByRole('heading', { name: 'Record' })).toBeTruthy()
    expect(await screen.findByText('Student details saved.')).toBeTruthy()
    expect(bodies).toEqual([
      {
        firstName: 'Augusta',
        lastName: 'Lovelace',
        phone: '555-0001',
        dateOfBirth: '1990-07-12',
        guardianContact: null,
        licenseStage: 'FULL',
      },
    ])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['students'] })
    expect(router.state.location.pathname).toBe(`/students/${userId}`)
    expect(client.getQueryData(['students', 'detail', userId])).toMatchObject({
      firstName: 'Augusta',
      licenseStage: 'FULL',
    })
  })

  it('asks a minor for a guardian and sends nothing', async () => {
    serveStudent()
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()

    await retype(user, 'Date of birth', '2020-01-01')
    await user.click(saveButton())

    expect(await screen.findByText(guardianMessage)).toBeTruthy()
    expect(document.activeElement).toBe(field('Guardian contact'))
    expect(bodies).toEqual([])
  })

  it('does not let a stored date of birth be blanked', async () => {
    serveStudent()
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()

    await user.clear(field('Date of birth'))
    await user.click(saveButton())

    expect(await screen.findByText('Enter a date of birth.')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it('refuses a date of birth before 1900', async () => {
    serveStudent({ ...student, dateOfBirth: '0012-03-04' })
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()

    await user.click(saveButton())

    expect(await screen.findByText('Enter a valid date of birth.')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it.each([
    [422, 'urn:dpp:minor-missing-guardian', guardianMessage],
    [400, undefined, 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, notSaved],
  ])('keeps what was typed after a %i', async (status, type, message) => {
    serveStudent()
    serveUpdate(() => HttpResponse.json({ status, type, detail: `secret ${userId}` }, { status }))
    const { user } = open()
    await prefilled()

    await retype(user, 'First name', 'Augusta')
    await user.click(saveButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(field('First name').value).toBe('Augusta')
    expect(document.body.textContent).not.toContain('secret')
  })

  it('reports the failure at once when the browser is offline', async () => {
    serveStudent()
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

  it('ignores repeat clicks while saving', async () => {
    serveStudent()
    let finish = () => {}
    const held = new Promise<void>((resolve) => (finish = resolve))
    const bodies = serveUpdate(async () => {
      await held
      return HttpResponse.json(student)
    })
    const { user } = open()
    await prefilled()

    await user.dblClick(saveButton())
    await user.type(field('First name'), '{Enter}')

    expect(saveButton()).toHaveProperty('disabled', true)
    // Typing now would be lost, because the save already has its values.
    for (const label of ['First name', 'Date of birth', 'License stage']) {
      expect(field(label).matches(':disabled')).toBe(true)
    }
    finish()
    expect(await screen.findByRole('heading', { name: 'Record' })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('goes back to the record on cancel', async () => {
    serveStudent()
    open()
    await prefilled()

    expect(screen.getByRole('link', { name: 'Cancel' }).getAttribute('href')).toBe(
      `/students/${userId}`,
    )
  })
})
