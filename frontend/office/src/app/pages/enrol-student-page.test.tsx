import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { JsonBodyType } from 'msw'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as EnrolStudentPage } from './enrol-student-page'

const STUDENT = '00000000-0000-0000-0000-000000000001'

const student = { userId: STUDENT, firstName: 'Priya', lastName: 'Shah' }

const COURSE = '00000000-0000-0000-0000-000000000002'
const OTHER_COURSE = '00000000-0000-0000-0000-000000000003'
const INSTRUCTOR = '00000000-0000-0000-0000-000000000004'
const BATCH = '00000000-0000-0000-0000-000000000005'
const FULL_BATCH = '00000000-0000-0000-0000-000000000006'

const course = (over = {}) => ({
  id: COURSE,
  title: 'Beginner Package',
  description: 'Theory and practical training',
  courseType: 'COMBO',
  durationHours: 30,
  price: 1250,
  active: true,
  ...over,
})

const batch = (over = {}) => ({
  id: BATCH,
  courseId: COURSE,
  instructorId: INSTRUCTOR,
  startDate: '2026-05-12',
  endDate: '2026-06-20',
  capacity: 10,
  status: 'SCHEDULED',
  seatsLeft: 4,
  ...over,
})

const page = <T,>(items: T[]) => ({ items, page: 0, size: 50, totalElements: items.length })

/** The student, two courses and the first course's batches, one of them full. */
function serveEnrolment({
  courses = [
    course(),
    course({ id: OTHER_COURSE, title: 'Road Theory', courseType: 'THEORY', durationHours: 1 }),
  ],
  batches = () => [batch(), batch({ id: FULL_BATCH, startDate: '2026-04-01', seatsLeft: 0 })],
} = {}) {
  serve(`students/${STUDENT}`, () => student)
  serve(`instructors/${INSTRUCTOR}`, () => ({ firstName: 'David', lastName: 'Miller' }))
  return {
    courses: serve('courses', () => page(courses)),
    batches: serve('batches', (url) =>
      page(url.searchParams.get('courseId') === COURSE ? batches() : []),
    ),
  }
}

/** Serves one GET, and records each call. A number answers with that status. */
function serve(path: string, respond: (url: URL) => JsonBodyType | number) {
  const calls: URL[] = []
  server.use(
    http.get(`*/api/v1/${path}`, ({ request }) => {
      const url = new URL(request.url)
      calls.push(url)
      const answer = respond(url)
      return typeof answer === 'number'
        ? HttpResponse.json({ status: answer }, { status: answer })
        : HttpResponse.json(answer)
    }),
  )
  return calls
}

function open(state?: unknown) {
  const router = createMemoryRouter(
    [
      { path: '/students', Component: () => <h1>Students</h1> },
      { path: '/students/:id', Component: () => <h1>Record</h1> },
      { path: '/students/:id/enrol', Component: EnrolStudentPage },
    ],
    { initialEntries: [{ pathname: `/students/${STUDENT}/enrol`, state }] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, invalidate, user: userEvent.setup() }
}

const ENROLMENT = '00000000-0000-0000-0000-000000000007'
const created = () => HttpResponse.json({ id: ENROLMENT }, { status: 201 })
const refused = (status: number, type?: string) => () =>
  HttpResponse.json({ status, type, detail: `secret ${BATCH}` }, { status })

/** Serves enrolment from `respond` and records each body sent. */
function serveEnrol(respond: () => Response | Promise<Response> = created) {
  const bodies: unknown[] = []
  server.use(
    http.post('*/api/v1/enrollments', async ({ request }) => {
      bodies.push(await request.json())
      return respond()
    }),
  )
  return bodies
}

async function choose(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await courseRadio('Beginner Package'))
  await user.click(await batchRadio('12 May 2026'))
}

const courseRadio = (name: string) => screen.findByRole('radio', { name: new RegExp(name) })
const batchRadio = (start: string) => screen.findByRole('radio', { name: new RegExp(start) })
const enrolButton = () => screen.getByRole<HTMLButtonElement>('button', { name: 'Enrol student' })

const title = () => screen.findByRole('heading', { level: 1, name: 'Enrol Priya Shah' })

describe('enrol student page', () => {
  it('names the student and cancels back to the record', async () => {
    serve(`students/${STUDENT}`, () => student)
    const { router, user } = open()

    await title()
    expect(screen.queryByRole('list', { name: 'Registration steps' })).toBeNull()
    expect(screen.queryByRole('link', { name: 'Skip for now' })).toBeNull()

    await user.click(screen.getByRole('link', { name: 'Cancel' }))

    expect(router.state.location.pathname).toBe(`/students/${STUDENT}`)
  })

  it('shows the second registration step and offers to skip', async () => {
    serve(`students/${STUDENT}`, () => student)
    const { router, user } = open({ fromRegister: true })

    await title()
    const steps = screen.getByRole('list', { name: 'Registration steps' })
    expect(steps.querySelector('[aria-current="step"]')?.textContent).toContain('Enrol in a course')
    expect(steps.textContent).toContain('Student details(done)')

    await user.click(screen.getByRole('link', { name: 'Skip for now' }))

    expect(router.state.location.pathname).toBe(`/students/${STUDENT}`)
  })

  it('lists active courses and then the scheduled batches of the chosen one', async () => {
    const calls = serveEnrolment()
    const { user } = open()

    await user.click(await courseRadio('Beginner Package'))

    const group = screen.getByRole('group', { name: 'Choose a course' })
    expect(group.textContent).toContain('Combo')
    expect(group.textContent).toContain('30 hours')
    expect(group.textContent).toContain('1 hour')
    expect(group.textContent).not.toContain('1 hours')
    expect(group.textContent).toContain('$1,250.00')
    expect(Object.fromEntries(calls.courses[0]!.searchParams)).toEqual({
      activeOnly: 'true',
      page: '0',
      size: '50',
    })
    const radio = await batchRadio('12 May 2026 20 Jun 2026')
    const row = radio.closest('tr')!
    expect(await within(row).findByText('David Miller')).toBeTruthy()
    expect(row.textContent).toContain('20 Jun 2026')
    expect(row.textContent).toContain('Scheduled')
    expect(row.textContent).not.toContain(INSTRUCTOR)
    expect(Object.fromEntries(calls.batches[0]!.searchParams)).toEqual({
      courseId: COURSE,
      status: 'SCHEDULED',
      page: '0',
      size: '50',
    })
  })

  it('allows enrolment only once a batch with seats is chosen', async () => {
    serveEnrolment()
    const { user } = open()

    await user.click(await courseRadio('Beginner Package'))
    const full = await batchRadio('1 Apr 2026')

    expect((full as HTMLInputElement).disabled).toBe(true)
    expect(full.closest('tr')!.textContent).toContain('Full')
    expect(enrolButton().disabled).toBe(true)
    await user.click(full)
    expect(enrolButton().disabled).toBe(true)

    await user.click(await batchRadio('12 May 2026'))
    expect(enrolButton().disabled).toBe(false)

    await user.click(await courseRadio('Road Theory'))
    expect(await screen.findByText('No scheduled batches for this course.')).toBeTruthy()
    expect(enrolButton().disabled).toBe(true)
  })

  it('says when there is no course to enrol in', async () => {
    serveEnrolment({ courses: [] })
    open()

    expect(await screen.findByText('There are no active courses.')).toBeTruthy()
    expect(enrolButton().disabled).toBe(true)
  })

  it('offers to retry a course list that did not load', async () => {
    serve(`students/${STUDENT}`, () => student)
    let fails = true
    serve('courses', () => (fails ? 500 : page([course()])))
    const { user } = open()

    const retry = await screen.findByRole('button', { name: 'Try again' })
    fails = false
    await user.click(retry)

    await waitFor(() => expect(screen.getByRole('radio')).toBeTruthy())
  })

  it('enrols, refreshes what changed and hands the record the enrolment to wait for', async () => {
    serveEnrolment()
    const bodies = serveEnrol()
    const { router, invalidate, user } = open()

    await choose(user)
    await user.click(enrolButton())

    expect(await screen.findByRole('heading', { name: 'Record' })).toBeTruthy()
    expect(await screen.findByText('Priya Shah enrolled.')).toBeTruthy()
    expect(bodies).toEqual([{ studentId: STUDENT, batchId: BATCH }])
    for (const queryKey of [
      ['enrolments', 'byStudent', STUDENT],
      ['batches'],
      ['invoices', 'byStudent', STUDENT],
    ]) {
      expect(invalidate).toHaveBeenCalledWith({ queryKey })
    }
    expect(router.state.location.pathname).toBe(`/students/${STUDENT}`)
    expect(router.state.location.state).toEqual({ awaitingInvoiceForEnrollmentId: ENROLMENT })
  })

  it('sends one request however often it is clicked', async () => {
    serveEnrolment()
    let answer = () => {}
    const bodies = serveEnrol(
      () => new Promise<Response>((resolve) => (answer = () => resolve(created()))),
    )
    const { user } = open()

    await choose(user)
    await user.click(enrolButton())
    await waitFor(() => expect(enrolButton().disabled).toBe(true))
    await user.click(enrolButton())
    // A change of mind while saving does not take the answer away.
    await user.click(await courseRadio('Road Theory'))
    answer()

    expect(await screen.findByRole('heading', { name: 'Record' })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('keeps the chosen batch while the enrolment is saving', async () => {
    serveEnrolment({ batches: () => [batch(), batch({ id: FULL_BATCH, startDate: '2026-07-01' })] })
    let answer = () => {}
    const bodies = serveEnrol(
      () => new Promise<Response>((resolve) => (answer = () => resolve(created()))),
    )
    const { user } = open()

    await choose(user)
    await user.click(enrolButton())
    await waitFor(() => expect(enrolButton().disabled).toBe(true))
    await user.click(await batchRadio('1 Jul 2026'))
    expect(enrolButton().disabled).toBe(true)
    answer()

    expect(await screen.findByRole('heading', { name: 'Record' })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('keeps the list when the refresh after a refusal fails', async () => {
    serveEnrolment()
    serveEnrol(refused(409, 'urn:dpp:batch-full'))
    const { user } = open()
    await choose(user)
    const calls = serve('batches', () => 500)

    await user.click(enrolButton())

    await screen.findByRole('alert')
    await waitFor(() => expect(calls).toHaveLength(1))
    await waitFor(() => expect(enrolButton().disabled).toBe(false))
    expect(screen.getByRole('radio', { name: /12 May 2026/ })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Try again' })).toBeNull()
  })

  it.each([
    [refused(409, 'urn:dpp:batch-full'), 'This batch is full. Choose another batch.'],
    [refused(409, 'urn:dpp:already-enrolled'), 'This student is already enrolled in this batch.'],
    [refused(409, 'urn:dpp:batch-not-scheduled'), 'This batch is no longer open for enrolment.'],
    [refused(409, 'urn:dpp:inactive-course'), 'This course is no longer active.'],
    [refused(409), 'This batch is full or the student is already in it.'],
    [refused(409, 'toString'), 'This batch is full or the student is already in it.'],
    [refused(404, 'urn:dpp:batch-not-found'), 'This batch is no longer open for enrolment.'],
    [refused(400), 'Something went wrong. Try again.'],
    [refused(403), 'You do not have access to this.'],
    [refused(500), 'The enrolment was not saved. Check your connection and try again.'],
    [
      () => HttpResponse.error(),
      'The enrolment was not saved. Check your connection and try again.',
    ],
  ])('explains a failed enrolment without the server detail', async (respond, message) => {
    serveEnrolment()
    serveEnrol(respond)
    const { router, invalidate, user } = open()

    await choose(user)
    await user.click(enrolButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(router.state.location.pathname).toBe(`/students/${STUDENT}/enrol`)
    // The server may have saved it even though the answer was lost.
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['enrolments', 'byStudent', STUDENT] })
  })

  it('reloads the batches after a refusal and clears the message on a new choice', async () => {
    let seatsLeft = 1
    serveEnrolment({ batches: () => [batch({ seatsLeft })] })
    serveEnrol(() => {
      seatsLeft = 0
      return refused(409, 'urn:dpp:batch-full')()
    })
    const { user } = open()

    await choose(user)
    await user.click(enrolButton())

    await screen.findByRole('alert')
    await waitFor(() => expect(enrolButton().disabled).toBe(true))
    expect(screen.getByText('Full')).toBeTruthy()
    expect(screen.getByRole<HTMLInputElement>('radio', { name: /12 May 2026/ }).checked).toBe(false)

    await user.click(await courseRadio('Road Theory'))
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('leaves for the record without enrolling', async () => {
    serveEnrolment()
    const bodies = serveEnrol()
    const { router, user } = open()

    await choose(user)
    await user.click(screen.getByRole('link', { name: 'Cancel' }))

    expect(router.state.location.pathname).toBe(`/students/${STUDENT}`)
    expect(bodies).toEqual([])
  })

  it('says when the student does not exist', async () => {
    serve(`students/${STUDENT}`, () => 404)
    open()

    expect(await screen.findByRole('heading', { name: 'Student not found' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Back to students' })).toBeTruthy()
  })
})
