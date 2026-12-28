import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { JsonBodyType } from 'msw'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { toast } from 'sonner'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as StudentRecordPage } from './student-record-page'

const STUDENT = '00000000-0000-0000-0000-000000000001'

const student = {
  userId: STUDENT,
  email: 'ada@school.test',
  status: 'ACTIVE',
  firstName: 'Ada',
  lastName: 'Lovelace',
  phone: '555-0001',
  dateOfBirth: '2008-07-12',
  guardianContact: 'Byron 555-0002',
  licenseStage: 'LEARNER',
}

/** Serves one GET, and records each call. A number answers with that status. */
function serve(path: string, respond: () => JsonBodyType | number) {
  const calls: string[] = []
  server.use(
    http.get(`*/api/v1/${path}`, ({ request }) => {
      calls.push(request.url)
      const answer = respond()
      return typeof answer === 'number'
        ? HttpResponse.json({ status: answer }, { status: answer })
        : HttpResponse.json(answer)
    }),
  )
  return calls
}

const BATCH = '00000000-0000-0000-0000-000000000002'
const COURSE = '00000000-0000-0000-0000-000000000003'
const INSTRUCTOR = '00000000-0000-0000-0000-000000000004'
const ENROLMENT = '00000000-0000-0000-0000-000000000005'

const enrolment = {
  id: ENROLMENT,
  studentId: STUDENT,
  batchId: BATCH,
  enrolledAt: '2026-06-01T12:00:00Z',
  status: 'ACTIVE',
}

const invoice = (over = {}) => ({
  id: '00000000-0000-0000-0000-000000000006',
  studentId: STUDENT,
  enrollmentId: ENROLMENT,
  amount: 1250,
  amountPaid: 250,
  balance: 1000,
  dueDate: '2026-07-21',
  status: 'PENDING',
  ...over,
})

const appointment = {
  id: '00000000-0000-0000-0000-000000000007',
  studentId: STUDENT,
  instructorId: INSTRUCTOR,
  startAt: '2026-07-10T13:30:00Z',
  status: 'CONFIRMED',
}

const test = (over = {}) => ({
  id: '00000000-0000-0000-0000-000000000008',
  studentId: STUDENT,
  testType: 'MOCK_THEORY',
  scheduledAt: '2026-07-14T14:00:00Z',
  status: 'SCHEDULED',
  result: null,
  ...over,
})

function serveRecord({
  enrolments = [enrolment],
  invoices = () => [invoice()],
  appointments = [appointment],
  tests = [test()],
} = {}) {
  serve(`students/${STUDENT}`, () => student)
  serve('enrollments', () => enrolments)
  const invoiceCalls = serve('invoices', invoices)
  serve('appointments', () => appointments)
  serve('tests', () => tests)
  serve(`batches/${BATCH}`, () => ({
    id: BATCH,
    courseId: COURSE,
    instructorId: INSTRUCTOR,
    startDate: '2026-07-07',
    endDate: '2026-08-15',
  }))
  serve(`courses/${COURSE}`, () => ({ id: COURSE, title: 'Beginner Package' }))
  serve(`instructors/${INSTRUCTOR}`, () => ({
    userId: INSTRUCTOR,
    firstName: 'David',
    lastName: 'Miller',
  }))
  return { invoiceCalls }
}

function open(state?: object) {
  const router = createMemoryRouter([{ path: '/students/:id', Component: StudentRecordPage }], {
    initialEntries: [{ pathname: `/students/${STUDENT}`, state }],
  })
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  const user = userEvent.setup({
    advanceTimers: (ms) => (vi.isFakeTimers() ? vi.advanceTimersByTime(ms) : undefined),
  })
  return { router, user, client }
}

const section = async (name: string) => within(await screen.findByRole('region', { name }))

describe('student record page', () => {
  it('shows the name, both statuses and the profile', async () => {
    serveRecord()
    open()

    expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
    expect(screen.getByText('Active')).toBeDefined()
    expect(screen.getByText('Learner')).toBeDefined()
    expect(screen.getByRole('link', { name: 'Enrol in a course' }).getAttribute('href')).toBe(
      `/students/${STUDENT}/enrol`,
    )
    expect(screen.getByRole('link', { name: 'Edit' }).getAttribute('href')).toBe(
      `/students/${STUDENT}/edit`,
    )
    const profile = await section('Profile')
    for (const value of ['ada@school.test', '555-0001', '12 Jul 2008', 'Byron 555-0002']) {
      expect(profile.getByText(value)).toBeDefined()
    }
    expect(document.body.textContent).not.toContain('00000000-')
  })

  it('names the course, batch dates and instructor of each enrolment', async () => {
    serveRecord()
    open()

    const enrolments = await section('Enrolments')
    expect(await enrolments.findByText('Beginner Package')).toBeDefined()
    expect(enrolments.getByText('7 Jul 2026 – 15 Aug 2026')).toBeDefined()
    expect(await enrolments.findByText('David Miller')).toBeDefined()
    expect(document.body.textContent).not.toContain('00000000-')
  })

  it('offers enrolment to a student with none', async () => {
    serveRecord({ enrolments: [] })
    open()

    const enrolments = await section('Enrolments')
    expect(await enrolments.findByText('Not enrolled in any course yet.')).toBeDefined()
    expect(enrolments.getByRole('link', { name: 'Enrol in a course' }).getAttribute('href')).toBe(
      `/students/${STUDENT}/enrol`,
    )
  })

  it('never shows an ID when a name does not load', async () => {
    serveRecord()
    serve(`batches/${BATCH}`, () => 500)
    open()

    const enrolments = await section('Enrolments')
    expect(await enrolments.findAllByText('Not loaded')).toHaveLength(3)
    expect(document.body.textContent).not.toContain('00000000-')
  })

  it('shows each invoice with what is paid and what is owed', async () => {
    serveRecord()
    open()

    const invoices = await section('Invoices')
    const row = (await invoices.findAllByRole('row'))[1]!
    expect(
      within(row)
        .getAllByRole('cell')
        .map((cell) => cell.textContent),
    ).toEqual(['$1,250.00', '$250.00', '$1,000.00', '21 Jul 2026', 'Pending', 'Record payment'])
  })

  it('offers no payment on a paid or cancelled invoice', async () => {
    serveRecord({
      invoices: () => [
        invoice({ id: 'a', status: 'PAID' }),
        invoice({ id: 'b', status: 'CANCELLED' }),
        invoice({ id: 'c', status: 'OVERDUE', dueDate: '2026-08-01' }),
      ],
    })
    open()

    const invoices = await section('Invoices')
    await invoices.findByText('Paid', { selector: 'span' })
    expect(
      invoices.getAllByRole('button').map((button) => button.getAttribute('aria-label')),
    ).toEqual(['Record payment for the invoice due 1 Aug 2026'])
  })

  it('records a payment from a row and reads the invoice again', async () => {
    let paid = false
    serveRecord({
      invoices: () => [invoice(paid ? { amountPaid: 1250, balance: 0, status: 'PAID' } : {})],
    })
    server.use(
      http.post('*/api/v1/invoices/:id/payments', () => {
        paid = true
        return HttpResponse.json({ id: 'payment' }, { status: 201 })
      }),
    )
    open()
    const user = userEvent.setup()
    const row = await screen.findByRole('button', { name: /^Record payment for/ })

    await user.click(row)
    await user.click(screen.getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(document.activeElement).toBe(row))

    await user.click(row)
    const dialog = screen.getByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: 'Record payment' }))

    await screen.findByText('Paid', { selector: 'span' })
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(screen.queryByRole('button', { name: /^Record payment/ })).toBeNull()
  })

  it('lists appointments and tests in school time, with names and outcomes', async () => {
    serveRecord({
      tests: [
        test(),
        test({
          id: 'b',
          testType: 'OFFICIAL_ROAD',
          scheduledAt: '2026-06-01T14:00:00Z',
          status: 'COMPLETED',
          result: 'PASS',
        }),
      ],
    })
    open()

    const appointments = await section('Appointments')
    expect(await appointments.findByText('10 Jul 2026, 9:30 AM')).toBeDefined()
    expect(await appointments.findByText('David Miller')).toBeDefined()
    expect(appointments.getByText('Confirmed')).toBeDefined()

    const tests = await section('Tests')
    const rows = await tests.findAllByRole('listitem')
    expect(rows.map((row) => row.textContent)).toEqual([
      'Official road1 Jun 2026, 10:00 AMPass',
      'Mock theory14 Jul 2026, 10:00 AMScheduled',
    ])
  })

  it('says when there are no appointments or tests', async () => {
    serveRecord({ appointments: [], tests: [] })
    open()

    expect(await (await section('Appointments')).findByText('No appointments yet.')).toBeDefined()
    expect(await (await section('Tests')).findByText('No tests scheduled yet.')).toBeDefined()
  })

  it('orders enrolments newest first, and invoices and appointments by date', async () => {
    serveRecord({
      enrolments: [
        { ...enrolment, id: 'old', status: 'COMPLETED', enrolledAt: '2025-01-01T12:00:00Z' },
        { ...enrolment, id: 'new', enrolledAt: '2026-06-01T12:00:00Z' },
      ],
      invoices: () => [
        invoice({ id: 'later', dueDate: '2026-09-01' }),
        invoice({ id: 'sooner', dueDate: '2026-07-01' }),
      ],
      appointments: [
        { ...appointment, id: 'later', startAt: '2026-08-01T13:30:00Z' },
        { ...appointment, id: 'sooner', startAt: '2026-07-01T13:30:00Z' },
      ],
    })
    open()

    const rows = async (name: string, role: string) =>
      (await (await section(name)).findAllByRole(role)).map((row) => row.textContent)
    expect(await rows('Enrolments', 'listitem')).toEqual([
      expect.stringContaining('Active'),
      expect.stringContaining('Completed'),
    ])
    expect((await rows('Invoices', 'row')).slice(1)).toEqual([
      expect.stringContaining('1 Jul 2026'),
      expect.stringContaining('1 Sep 2026'),
    ])
    expect(await rows('Appointments', 'listitem')).toEqual([
      expect.stringContaining('1 Jul 2026'),
      expect.stringContaining('1 Aug 2026'),
    ])
  })

  it('keeps the other sections when one fails', async () => {
    serveRecord()
    let answer: JsonBodyType | number = 403
    serve('tests', () => answer)
    const { user } = open()

    const tests = await section('Tests')
    expect((await tests.findByRole('alert')).textContent).toBe('You do not have access to this.')
    expect(await (await section('Enrolments')).findByText('Beginner Package')).toBeDefined()
    answer = [test()]
    await user.click(tests.getByRole('button', { name: 'Try again' }))
    expect(await tests.findByText('Mock theory')).toBeDefined()
  })

  describe('after an enrolment', () => {
    const awaiting = { awaitingInvoiceForEnrollmentId: ENROLMENT }
    const BANNER = 'Invoice is being created'
    const GAVE_UP = 'No invoice yet. Free courses have none.'

    afterEach(() => vi.useRealTimers())

    const clock = () => vi.useFakeTimers({ shouldAdvanceTime: true })
    const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))

    it('asks every 2 seconds until the invoice arrives, then stops', async () => {
      clock()
      let answer: ReturnType<typeof invoice>[] = []
      const { invoiceCalls } = serveRecord({ invoices: () => answer })
      open(awaiting)

      expect(await screen.findByText(BANNER)).toBeDefined()
      await screen.findByText('No invoices yet.')
      const before = invoiceCalls.length
      await wait(4_100)
      expect(invoiceCalls.length).toBe(before + 2)

      answer = [invoice()]
      await wait(2_100)
      await waitFor(() => expect(screen.queryByText(BANNER)).toBeNull())
      const after = invoiceCalls.length
      await wait(10_000)
      expect(invoiceCalls.length).toBe(after)
    })

    it('gives up after 30 seconds and offers a refresh', async () => {
      clock()
      let answer: ReturnType<typeof invoice>[] = []
      const { invoiceCalls } = serveRecord({ invoices: () => answer })
      const { user } = open(awaiting)

      await screen.findByText(BANNER)
      await wait(30_100)
      expect(screen.getByText(GAVE_UP)).toBeDefined()
      const stopped = invoiceCalls.length
      await wait(10_000)
      expect(invoiceCalls.length).toBe(stopped)

      answer = [invoice()]
      await user.click(screen.getByRole('button', { name: 'Refresh' }))
      await waitFor(() => expect(screen.queryByText(GAVE_UP)).toBeNull())
      expect(invoiceCalls.length).toBe(stopped + 1)
    })

    it('keeps waiting while only other invoices exist', async () => {
      clock()
      const { invoiceCalls } = serveRecord({
        invoices: () => [invoice({ enrollmentId: 'another' })],
      })
      open(awaiting)

      await (await section('Invoices')).findByText('Pending')
      const before = invoiceCalls.length
      await wait(4_100)
      expect(screen.getByText(BANNER)).toBeDefined()
      expect(invoiceCalls.length).toBeGreaterThan(before)
    })

    it('does not call the course free when the invoices could not be asked for', async () => {
      clock()
      serveRecord()
      serve('invoices', () => 500)
      open(awaiting)

      await screen.findByText(BANNER)
      await wait(30_100)
      expect(screen.queryByText(GAVE_UP)).toBeNull()
      expect(
        screen.getByText('The invoice could not be checked. Check your connection and refresh.'),
      ).toBeDefined()
    })

    it('does not call the course free while a refresh is still unanswered', async () => {
      clock()
      serveRecord()
      serve('invoices', () => 500)
      const { user } = open(awaiting)
      await screen.findByText(BANNER)
      await wait(30_100)

      server.use(http.get('*/api/v1/invoices', () => new Promise<never>(() => {})))
      await user.click(screen.getByRole('button', { name: 'Refresh' }))
      await wait(100)

      expect(screen.queryByText(GAVE_UP)).toBeNull()
    })

    it('shows no banner on an ordinary visit', async () => {
      serveRecord({ invoices: () => [] })
      open()

      await (await section('Invoices')).findByText('No invoices yet.')
      expect(screen.queryByText(BANNER)).toBeNull()
    })
  })

  it('shows a not-found block with a way back for an unknown student', async () => {
    serve(`students/${STUDENT}`, () => 404)
    open()

    expect(await screen.findByRole('heading', { name: 'Student not found' })).toBeDefined()
    expect(screen.getByRole('link', { name: 'Back to students' }).getAttribute('href')).toBe(
      '/students',
    )
  })

  it('offers a retry when the student does not load', async () => {
    let answer: JsonBodyType | number = 500
    serve(`students/${STUDENT}`, () => answer)
    const { user } = open()

    expect((await screen.findByRole('alert')).textContent).toContain('The student was not loaded.')
    answer = student
    await user.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('heading', { name: 'Ada Lovelace' })).toBeDefined()
  })

  describe('account status', () => {
    type AccountStatus = 'ACTIVE' | 'SUSPENDED' | 'ARCHIVED'
    const SUSPEND_EXPLANATION =
      'They cannot sign in or renew a session. A token already issued works until it expires.'

    /** Serves the student with a status that PATCH changes, and records each PATCH. */
    function serveStatus(
      initial: AccountStatus,
      answer: (body: { status: AccountStatus }) => Response = () =>
        new HttpResponse(null, { status: 204 }),
    ) {
      let status = initial
      let reads = 0
      const patched: { url: string; method?: string; body: unknown }[] = []
      server.use(
        http.get(`*/api/v1/students/${STUDENT}`, () => {
          reads += 1
          return HttpResponse.json({ ...student, status })
        }),
        http.patch('*/api/v1/users/:id/status', async ({ request }) => {
          const body = (await request.json()) as { status: AccountStatus }
          patched.push({ url: new URL(request.url).pathname, method: request.method, body })
          const response = answer(body)
          if (response.ok) status = body.status
          return response
        }),
      )
      return { patched, reads: () => reads }
    }

    const header = () =>
      within(screen.getByRole('heading', { level: 1, name: 'Ada Lovelace' }).parentElement!)

    afterEach(() => vi.restoreAllMocks())

    it('suspends an active student and then offers reactivation', async () => {
      serveRecord()
      const state = serveStatus('ACTIVE')
      const { user, client } = open()
      const invalidate = vi.spyOn(client, 'invalidateQueries')
      const toasted = vi.spyOn(toast, 'success')

      expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
      expect(header().getByText('Active')).toBeDefined()
      expect(header().queryByRole('button', { name: 'Reactivate account' })).toBeNull()
      await user.click(header().getByRole('button', { name: 'Suspend account' }))

      const dialog = screen.getByRole('dialog', { name: 'Suspend Ada Lovelace?' })
      expect(dialog.textContent).toContain(SUSPEND_EXPLANATION)
      await user.click(within(dialog).getByRole('button', { name: 'Suspend account' }))

      await waitFor(() => expect(state.patched).toHaveLength(1))
      expect(state.patched[0]).toEqual({
        url: `/api/v1/users/${STUDENT}/status`,
        method: 'PATCH',
        body: { status: 'SUSPENDED' },
      })
      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
      await waitFor(() => expect(header().getByText('Suspended')).toBeDefined())
      expect(header().getByRole('button', { name: 'Reactivate account' })).toBeDefined()
      expect(header().queryByRole('button', { name: 'Suspend account' })).toBeNull()
      expect(state.reads()).toBeGreaterThanOrEqual(2)
      expect(invalidate).toHaveBeenCalledWith({ queryKey: ['students'] })
      expect(toasted).toHaveBeenCalledWith('Account suspended.')
    })

    it('reactivates a suspended student and then offers suspension', async () => {
      serveRecord()
      const state = serveStatus('SUSPENDED')
      const { user } = open()
      const toasted = vi.spyOn(toast, 'success')

      expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
      expect(header().getByText('Suspended')).toBeDefined()
      expect(header().queryByRole('button', { name: 'Suspend account' })).toBeNull()
      await user.click(header().getByRole('button', { name: 'Reactivate account' }))

      const dialog = screen.getByRole('dialog', { name: 'Reactivate Ada Lovelace?' })
      expect(dialog.textContent).toContain('They can sign in and renew a session again.')
      await user.click(within(dialog).getByRole('button', { name: 'Reactivate account' }))

      await waitFor(() => expect(state.patched).toHaveLength(1))
      expect(state.patched[0]?.body).toEqual({ status: 'ACTIVE' })
      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
      await waitFor(() => expect(header().getByText('Active')).toBeDefined())
      expect(header().getByRole('button', { name: 'Suspend account' })).toBeDefined()
      expect(header().queryByRole('button', { name: 'Reactivate account' })).toBeNull()
      expect(toasted).toHaveBeenCalledWith('Account reactivated.')
    })

    it('shows neither account action for an archived student', async () => {
      serveRecord()
      serveStatus('ARCHIVED')
      open()

      expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
      expect(header().getByText('Archived')).toBeDefined()
      expect(header().queryByRole('button', { name: 'Suspend account' })).toBeNull()
      expect(header().queryByRole('button', { name: 'Reactivate account' })).toBeNull()
    })

    it('sends nothing when the dialog is dismissed', async () => {
      serveRecord()
      const state = serveStatus('ACTIVE')
      const { user } = open()
      expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
      const trigger = header().getByRole('button', { name: 'Suspend account' })

      await user.click(trigger)
      await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }))
      expect(screen.queryByRole('dialog')).toBeNull()
      expect(document.activeElement).toBe(trigger)

      await user.click(trigger)
      await user.keyboard('{Escape}')
      expect(screen.queryByRole('dialog')).toBeNull()
      expect(document.activeElement).toBe(trigger)
      expect(state.patched).toHaveLength(0)
      expect(header().getByText('Active')).toBeDefined()
    })

    it.each([
      [403, 'You do not have access to this.'],
      [404, 'The account was not found.'],
      [500, 'The account was not changed. Check your connection and try again.'],
    ])(
      'keeps the dialog open with a message when the request answers %i',
      async (status, message) => {
        serveRecord()
        const state = serveStatus('ACTIVE', () => HttpResponse.json({ status }, { status }))
        const { user, client } = open()
        const invalidate = vi.spyOn(client, 'invalidateQueries')

        expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
        await user.click(header().getByRole('button', { name: 'Suspend account' }))
        const dialog = screen.getByRole('dialog', { name: 'Suspend Ada Lovelace?' })
        await user.click(within(dialog).getByRole('button', { name: 'Suspend account' }))

        expect((await within(dialog).findByRole('alert')).textContent).toBe(message)
        expect(screen.getByRole('dialog')).toBeDefined()
        expect(state.patched).toHaveLength(1)
        await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
        expect(screen.queryByRole('dialog')).toBeNull()
        expect(invalidate).toHaveBeenCalledWith({ queryKey: ['students'] })
        expect(header().getByText('Active')).toBeDefined()
        expect(header().getByRole('button', { name: 'Suspend account' })).toBeDefined()
        expect(header().queryByRole('button', { name: 'Reactivate account' })).toBeNull()
      },
    )

    it('allows retrying after a failed status change', async () => {
      serveRecord()
      let failures = 1
      const state = serveStatus('ACTIVE', () => {
        if (failures-- > 0) return HttpResponse.json({ status: 500 }, { status: 500 })
        return new HttpResponse(null, { status: 204 })
      })
      const { user } = open()

      expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
      await user.click(header().getByRole('button', { name: 'Suspend account' }))
      const dialog = screen.getByRole('dialog', { name: 'Suspend Ada Lovelace?' })
      await user.click(within(dialog).getByRole('button', { name: 'Suspend account' }))
      await within(dialog).findByRole('alert')

      await user.click(within(dialog).getByRole('button', { name: 'Suspend account' }))
      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
      await waitFor(() => expect(header().getByText('Suspended')).toBeDefined())
      expect(state.patched).toHaveLength(2)
    })

    it('disables the dialog while the status change is on its way', async () => {
      serveRecord()
      let status: AccountStatus = 'ACTIVE'
      let release: (response: Response) => void = () => {}
      let calls = 0
      server.use(
        http.get(`*/api/v1/students/${STUDENT}`, () => HttpResponse.json({ ...student, status })),
        http.patch('*/api/v1/users/:id/status', async ({ request }) => {
          calls += 1
          status = ((await request.json()) as { status: AccountStatus }).status
          return new Promise<Response>((resolve) => (release = resolve))
        }),
      )
      const { user } = open()

      expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
      await user.click(header().getByRole('button', { name: 'Suspend account' }))
      const dialog = screen.getByRole('dialog', { name: 'Suspend Ada Lovelace?' })
      const confirm = within(dialog).getByRole('button', {
        name: 'Suspend account',
      }) as HTMLButtonElement
      await user.click(confirm)

      await waitFor(() => expect(confirm.disabled).toBe(true))
      expect(
        (within(dialog).getByRole('button', { name: 'Cancel' }) as HTMLButtonElement).disabled,
      ).toBe(true)
      await user.keyboard('{Escape}')
      expect(screen.getByRole('dialog')).toBeDefined()
      await user.click(confirm)
      expect(calls).toBe(1)

      release(new HttpResponse(null, { status: 204 }))
      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
      await waitFor(() => expect(header().getByText('Suspended')).toBeDefined())
      expect(header().getByRole('button', { name: 'Reactivate account' })).toBeDefined()
    })

    it('fails at once when offline instead of queueing the status change', async () => {
      serveRecord()
      serveStatus('ACTIVE', () => HttpResponse.error())
      const { user } = open()
      expect(await screen.findByRole('heading', { level: 1, name: 'Ada Lovelace' })).toBeDefined()
      await user.click(header().getByRole('button', { name: 'Suspend account' }))
      const dialog = screen.getByRole('dialog', { name: 'Suspend Ada Lovelace?' })
      onlineManager.setOnline(false)
      try {
        await user.click(within(dialog).getByRole('button', { name: 'Suspend account' }))

        expect((await within(dialog).findByRole('alert')).textContent).toBe(
          'The account was not changed. Check your connection and try again.',
        )
      } finally {
        onlineManager.setOnline(true)
      }
    })
  })
})
