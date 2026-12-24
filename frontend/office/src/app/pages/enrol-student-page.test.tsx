import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { JsonBodyType } from 'msw'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { toast, Toaster } from 'sonner'
import { afterEach, describe, expect, it, vi } from 'vitest'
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

/** The page of `items` that `url` asks for, the first without one. */
const page = <T,>(items: T[], url?: URL) => {
  const number = Number(url?.searchParams.get('page') ?? 0)
  return {
    items: items.slice(number * 50, (number + 1) * 50),
    page: number,
    size: 50,
    totalElements: items.length,
  }
}

const id = (n: number) => `00000000-0000-0000-0001-${String(n).padStart(12, '0')}`
const manyCourses = (count: number) =>
  Array.from({ length: count }, (_, i) =>
    course({ id: i === 0 ? COURSE : id(i), title: `Course ${i + 1}` }),
  )
/** `count` batches a day apart from 1 January 2026, so the 51st starts on 20 February. */
const manyBatches = (count: number) =>
  Array.from({ length: count }, (_, i) =>
    batch({ id: id(i), startDate: new Date(Date.UTC(2026, 0, i + 1)).toISOString().slice(0, 10) }),
  )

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
    courses: serve('courses', (url) => page(courses, url)),
    batches: serve('batches', (url) =>
      page(url.searchParams.get('courseId') === COURSE ? batches() : [], url),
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

const radios = (step: 'course' | 'batch') =>
  within(screen.getByRole('group', { name: `Choose a ${step}` })).queryAllByRole('radio')
const showMore = (what: 'courses' | 'batches') =>
  screen.queryByRole<HTMLButtonElement>('button', { name: `Show more ${what}` })
const pagesAsked = (calls: URL[]) => calls.map((url) => url.searchParams.get('page'))

const title = () => screen.findByRole('heading', { level: 1, name: 'Enrol Priya Shah' })

describe('enrol student page', () => {
  // Toasts live outside the render, so the next test would see them again.
  afterEach(() => {
    toast.dismiss()
  })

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

  it('lists courses past the first 50 and keeps the chosen one', async () => {
    const calls = serveEnrolment({ courses: manyCourses(51) })
    const { user } = open()

    await user.click(await courseRadio('Course 2(?!\\d)'))
    expect(radios('course')).toHaveLength(50)

    await user.click(showMore('courses')!)

    await waitFor(() => expect(radios('course')).toHaveLength(51))
    expect(showMore('courses')).toBeNull()
    expect((radios('course')[1] as HTMLInputElement).checked).toBe(true)
    expect(pagesAsked(calls.courses)).toEqual(['0', '1'])
  })

  it('enrols in the 51st batch and keeps an earlier choice on the way', async () => {
    const calls = serveEnrolment({ batches: () => manyBatches(51) })
    const bodies = serveEnrol()
    const { user } = open()

    await user.click(await courseRadio('Beginner Package'))
    await user.click(await batchRadio('(?<!\\d)1 Jan 2026'))
    expect(radios('batch')).toHaveLength(50)

    await user.click(showMore('batches')!)

    await waitFor(() => expect(radios('batch')).toHaveLength(51))
    expect(showMore('batches')).toBeNull()
    expect((radios('batch')[0] as HTMLInputElement).checked).toBe(true)
    expect(pagesAsked(calls.batches)).toEqual(['0', '1'])

    await user.click(radios('batch')[50]!)
    await user.click(enrolButton())

    await screen.findByRole('heading', { name: 'Record' })
    expect(bodies).toEqual([{ studentId: STUDENT, batchId: id(50) }])
  })

  it('offers no more when 50 courses and batches are all there is', async () => {
    serveEnrolment({ courses: manyCourses(50), batches: () => manyBatches(50) })
    const { user } = open()

    await user.click(await courseRadio('Course 1(?!\\d)'))
    await waitFor(() => expect(radios('batch')).toHaveLength(50))

    expect(radios('course')).toHaveLength(50)
    expect(showMore('courses')).toBeNull()
    expect(showMore('batches')).toBeNull()
  })

  it('lists an item once when it comes on two pages', async () => {
    const courses = manyCourses(51)
    serveEnrolment()
    // A course added between the two requests pushes the last one of page 0 onto page 1.
    serve('courses', (url) => ({
      ...page(courses, url),
      ...(url.searchParams.get('page') === '1' && { items: [courses[49], courses[50]] }),
    }))
    const { user } = open()
    await courseRadio('Course 2(?!\\d)')

    await user.click(showMore('courses')!)

    await waitFor(() => expect(showMore('courses')).toBeNull())
    expect(radios('course')).toHaveLength(51)
  })

  it('reloads the list when a row has left an earlier page', async () => {
    const courses = manyCourses(51)
    serveEnrolment()
    const calls = serve('courses', (url) => page(courses, url))
    const { user } = open()
    await courseRadio('Course 2(?!\\d)')

    // Deactivated between the two requests, so the 51st moves onto page 0.
    courses.splice(1, 1)
    await user.click(showMore('courses')!)

    expect(await courseRadio('Course 51')).toBeTruthy()
    expect(radios('course')).toHaveLength(50)
    expect(screen.queryByRole('radio', { name: /Course 2(?!\d)/ })).toBeNull()
    expect(showMore('courses')).toBeNull()
    expect(pagesAsked(calls)).toEqual(['0', '1', '0'])
  })

  it('offers a retry when the reload after a removal fails', async () => {
    const courses = manyCourses(51)
    serveEnrolment()
    let asked = 0
    // The third request is the reload of page 0.
    serve('courses', (url) => (++asked === 3 ? 500 : page(courses, url)))
    const { user } = open()
    await courseRadio('Course 2(?!\\d)')

    courses.splice(1, 1)
    await user.click(showMore('courses')!)

    const alert = await screen.findByRole('alert')
    expect(alert.textContent).toBe('The list changed while it was loading.')
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await courseRadio('Course 51')).toBeTruthy()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('offers a retry when the list changes again during the reload', async () => {
    const courses = manyCourses(101)
    serveEnrolment()
    let asked = 0
    // One course goes before the next page, and another during the reload.
    serve('courses', (url) => {
      asked += 1
      if (asked === 2 || asked === 4) courses.splice(1, 1)
      return page(courses, url)
    })
    const { user } = open()
    await courseRadio('Course 2(?!\\d)')

    await user.click(showMore('courses')!)

    await screen.findByRole('alert')
    expect(screen.queryByRole('radio', { name: /Course 52(?!\d)/ })).toBeNull()
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await courseRadio('Course 52(?!\\d)')).toBeTruthy()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('waits for the next page before offering another', async () => {
    const courses = manyCourses(101)
    serveEnrolment({ courses })
    const { user } = open()
    await courseRadio('Course 2(?!\\d)')
    let answer = () => {}
    server.use(
      http.get('*/api/v1/courses', async ({ request }) => {
        await new Promise<void>((resolve) => (answer = resolve))
        return HttpResponse.json(page(courses, new URL(request.url)))
      }),
    )

    await user.click(showMore('courses')!)

    await waitFor(() => expect(showMore('courses')!.disabled).toBe(true))
    answer()
    await waitFor(() => expect(radios('course')).toHaveLength(100))
    expect(showMore('courses')!.disabled).toBe(false)
  })

  it('offers no more while an enrolment is saving', async () => {
    serveEnrolment({ courses: manyCourses(51), batches: () => manyBatches(51) })
    let answer = () => {}
    serveEnrol(() => new Promise<Response>((resolve) => (answer = () => resolve(created()))))
    const { user } = open()
    await user.click(await courseRadio('Course 1(?!\\d)'))
    await user.click(await batchRadio('(?<!\\d)1 Jan 2026'))

    await user.click(enrolButton())

    await waitFor(() => expect(showMore('courses')!.disabled).toBe(true))
    expect(showMore('batches')!.disabled).toBe(true)
    answer()
    await screen.findByRole('heading', { name: 'Record' })
  })

  it('keeps the first page when the next fails and retries only the next', async () => {
    const courses = manyCourses(51)
    serveEnrolment()
    let fails = true
    const calls = serve('courses', (url) =>
      url.searchParams.get('page') === '1' && fails ? 500 : page(courses, url),
    )
    const { user } = open()
    await courseRadio('Course 2(?!\\d)')

    await user.click(showMore('courses')!)

    const alert = await screen.findByRole('alert')
    expect(alert.textContent).toContain('The courses were')
    expect(radios('course')).toHaveLength(50)
    expect(showMore('courses')).toBeNull()

    fails = false
    calls.length = 0
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    await waitFor(() => expect(radios('course')).toHaveLength(51))
    expect(screen.queryByRole('alert')).toBeNull()
    expect(pagesAsked(calls)).toEqual(['1'])
  })

  it('cannot retry a next page while an enrolment is saving', async () => {
    serveEnrolment()
    serve('batches', (url) =>
      url.searchParams.get('page') === '1' ? 500 : page(manyBatches(51), url),
    )
    let answer = () => {}
    const bodies = serveEnrol(
      () => new Promise<Response>((resolve) => (answer = () => resolve(created()))),
    )
    const { user } = open()
    await user.click(await courseRadio('Beginner Package'))
    await user.click(await batchRadio('(?<!\\d)1 Jan 2026'))
    await user.click(showMore('batches')!)
    const retry = await screen.findByRole<HTMLButtonElement>('button', { name: 'Try again' })
    expect(retry.disabled).toBe(false)
    // Inside the enrolment form, yet it only asks for the page again.
    await user.click(retry)
    await waitFor(() => expect(retry.disabled).toBe(false))
    expect(bodies).toEqual([])

    await user.click(enrolButton())

    await waitFor(() => expect(retry.disabled).toBe(true))
    answer()
    await screen.findByRole('heading', { name: 'Record' })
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
