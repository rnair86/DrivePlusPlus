import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { JsonBodyType } from 'msw'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as BatchPage } from './batch-page'

const COURSE = '00000000-0000-0000-0000-000000000002'
const INSTRUCTOR = '00000000-0000-0000-0000-000000000004'
const BATCH = '00000000-0000-0000-0000-000000000005'

const batch = (over = {}) => ({
  id: BATCH,
  courseId: COURSE,
  instructorId: INSTRUCTOR,
  startDate: '2026-05-12',
  endDate: '2026-06-20',
  capacity: 12,
  status: 'SCHEDULED',
  seatsLeft: 4,
  ...over,
})

const course = (over = {}) => ({
  id: COURSE,
  title: 'Category B Practical',
  description: 'Practical road training',
  courseType: 'PRACTICAL',
  durationHours: 20,
  price: 900,
  active: true,
  ...over,
})

const session = (over = {}) => ({
  id: '00000000-0000-0000-0000-000000000010',
  batchId: BATCH,
  sessionDate: '2026-05-12',
  startTime: '09:00:00',
  endTime: '11:00:00',
  location: 'Training Yard A',
  status: 'HELD',
  ...over,
})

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

function serveBatch({
  found = batch(),
  courseResponse = course() as JsonBodyType | number,
  sessions = [session()] as JsonBodyType | number,
} = {}) {
  serve(`batches/${BATCH}`, () => found)
  serve(`courses/${COURSE}`, () => courseResponse)
  serve(`instructors/${INSTRUCTOR}`, () => ({ firstName: 'David', lastName: 'Miller' }))
  serve(`batches/${BATCH}/sessions`, () => sessions)
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/courses', Component: () => <h1>Courses</h1> },
      { path: '/courses/:id', Component: () => <h1>Course detail</h1> },
      { path: '/batches/:id', Component: BatchPage },
    ],
    { initialEntries: [`/batches/${BATCH}`] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  const user = userEvent.setup()
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, user, invalidate }
}

const trigger = () => screen.findByRole('button', { name: 'Add session' })
const dialog = () => screen.getByRole('dialog', { name: 'Add session' })
const field = (label: string) =>
  within(dialog()).getByLabelText<HTMLInputElement>(label, { exact: false })
const submit = () => within(dialog()).getByRole('button', { name: 'Add session' })

type User = ReturnType<typeof userEvent.setup>

async function openDialog(user: User) {
  await user.click(await trigger())
  await screen.findByRole('dialog', { name: 'Add session' })
}

async function fillSession(
  user: User,
  { date = '2026-05-20', start = '09:00', end = '11:00', location }: Record<string, string> = {},
) {
  if (date) await user.type(field('Date'), date)
  if (start) await user.type(field('Start time'), start)
  if (end) await user.type(field('End time'), end)
  if (location) await user.type(field('Location'), location)
}

type NewSession = {
  sessionDate: string
  startTime: string
  endTime: string
  location: string | null
}

/**
 * Serves the batch's sessions and POST, storing each 201 as the service does so the next GET is
 * sorted by date and time. A custom responder can refuse or delay the write.
 */
function serveSessions(
  initial: ReturnType<typeof session>[] = [session()],
  respond: (body: NewSession) => Response | Promise<Response> = (body) =>
    HttpResponse.json(session({ ...body, status: 'PLANNED' }), { status: 201 }),
) {
  const bodies: NewSession[] = []
  const stored = [...initial]
  let nextId = 100
  server.use(
    http.get(`*/api/v1/batches/${BATCH}/sessions`, () =>
      HttpResponse.json(
        [...stored].sort((a, b) =>
          `${a.sessionDate} ${a.startTime}`.localeCompare(`${b.sessionDate} ${b.startTime}`),
        ),
      ),
    ),
    http.post(`*/api/v1/batches/${BATCH}/sessions`, async ({ request }) => {
      const body = (await request.json()) as NewSession
      bodies.push(body)
      const response = await respond(body)
      if (response.status === 201) {
        stored.push(
          session({
            id: `00000000-0000-0000-0000-${String(nextId++).padStart(12, '0')}`,
            ...body,
            status: 'PLANNED',
          }),
        )
      }
      return response
    }),
  )
  return { bodies, stored }
}

const sessionRows = async () =>
  within(await screen.findByRole('table', { name: 'Sessions' }))
    .getAllByRole('row')
    .slice(1)

type CancelResponse = (
  id: string,
  stored: ReturnType<typeof session>[],
) => Response | Promise<Response>

/**
 * Serves the sessions list and DELETE, marking a 204 row CANCELLED as the service does so the next
 * GET shows the new status. A custom responder can refuse or delay the write.
 */
function serveCancel(
  initial: ReturnType<typeof session>[] = [session({ status: 'PLANNED' })],
  respond: CancelResponse = () => new HttpResponse(null, { status: 204 }),
) {
  const calls: { id: string; url: string }[] = []
  const gets: string[] = []
  const stored = [...initial]
  server.use(
    http.get(`*/api/v1/batches/${BATCH}/sessions`, ({ request }) => {
      gets.push(request.url)
      return HttpResponse.json(
        [...stored].sort((a, b) =>
          `${a.sessionDate} ${a.startTime}`.localeCompare(`${b.sessionDate} ${b.startTime}`),
        ),
      )
    }),
    http.delete(`*/api/v1/batches/${BATCH}/sessions/:sessionId`, async ({ params, request }) => {
      const id = String(params.sessionId)
      calls.push({ id, url: new URL(request.url).pathname })
      const response = await respond(id, stored)
      if (response.status === 204) {
        const index = stored.findIndex((item) => item.id === id)
        if (index >= 0) stored[index] = { ...stored[index], status: 'CANCELLED' }
      }
      return response
    }),
  )
  return { calls, gets, stored }
}

type MoveSessionBody = {
  sessionDate: string
  startTime: string
  endTime: string
}

type MoveResponse = (
  id: string,
  body: MoveSessionBody,
  stored: ReturnType<typeof session>[],
) => Response | Promise<Response>

/**
 * Serves the sessions list and PUT, updating the stored row's date and times (location preserved)
 * as the service does so the next GET is sorted. A custom responder can refuse or delay the write.
 */
function serveMove(
  initial: ReturnType<typeof session>[] = [session({ status: 'PLANNED' })],
  respond?: MoveResponse,
) {
  const calls: { id: string; url: string; body: MoveSessionBody }[] = []
  const gets: string[] = []
  const stored = [...initial]
  server.use(
    http.get(`*/api/v1/batches/${BATCH}/sessions`, ({ request }) => {
      gets.push(request.url)
      return HttpResponse.json(
        [...stored].sort((a, b) =>
          `${a.sessionDate} ${a.startTime}`.localeCompare(`${b.sessionDate} ${b.startTime}`),
        ),
      )
    }),
    http.put(`*/api/v1/batches/${BATCH}/sessions/:sessionId`, async ({ params, request }) => {
      const id = String(params.sessionId)
      const body = (await request.json()) as MoveSessionBody
      calls.push({ id, url: new URL(request.url).pathname, body })
      const index = stored.findIndex((item) => item.id === id)
      if (respond) {
        const response = await respond(id, body, stored)
        if (response.status === 200 && index >= 0) {
          stored[index] = { ...stored[index]!, ...body }
        }
        return response
      }
      if (index >= 0) stored[index] = { ...stored[index]!, ...body }
      return HttpResponse.json(stored[index] ?? session(), { status: 200 })
    }),
  )
  return { calls, gets, stored }
}

describe('batch page', () => {
  it('shows the batch details, course back link, instructor and sessions', async () => {
    serveBatch({
      sessions: [
        session({
          id: '00000000-0000-0000-0000-000000000010',
          sessionDate: '2026-05-12',
          startTime: '09:00:00',
          endTime: '11:00:00',
          location: 'Training Yard A',
          status: 'HELD',
        }),
        session({
          id: '00000000-0000-0000-0000-000000000011',
          sessionDate: '2026-05-19',
          startTime: '10:00:00',
          endTime: '12:00:00',
          location: null,
          status: 'CANCELLED',
        }),
        session({
          id: '00000000-0000-0000-0000-000000000012',
          sessionDate: '2026-05-22',
          startTime: '14:30:00',
          endTime: '16:30:00',
          location: '   ',
          status: 'PLANNED',
        }),
      ],
    })
    open()

    await screen.findByRole('heading', {
      level: 1,
      name: 'Category B Practical, starts 12 May 2026',
    })
    expect(screen.getByText('Scheduled')).toBeTruthy()
    expect(await screen.findByText('David Miller')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Category B Practical' }).getAttribute('href')).toBe(
      `/courses/${COURSE}`,
    )
    for (const text of ['20 Jun 2026', '12', '4']) {
      expect(screen.getByText(text)).toBeTruthy()
    }
    expect(document.body.textContent).not.toContain('00000000-')

    const rows = await sessionRows()
    expect(rows).toHaveLength(3)
    expect(
      rows.map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toEqual([
      ['12 May 2026', '9:00 AM', '11:00 AM', 'Training Yard A', 'Held', ''],
      ['19 May 2026', '10:00 AM', '12:00 PM', '-', 'Cancelled', ''],
      ['22 May 2026', '2:30 PM', '4:30 PM', '-', 'Planned', 'MoveCancel'],
    ])
    const actions = (row: HTMLElement) => within(row).getAllByRole('cell')[5]
    expect(actions(rows[0])?.getAttribute('data-label')).toBeNull()
    expect(actions(rows[1])?.getAttribute('data-label')).toBeNull()
    expect(actions(rows[2])?.getAttribute('data-label')).toBe('Actions')
    expect(within(rows[0]).queryByRole('button')).toBeNull()
    expect(within(rows[1]).queryByRole('button')).toBeNull()
    expect(
      within(rows[2]).getByRole('button', { name: 'Move session on 22 May 2026 at 2:30 PM' }),
    ).toBeTruthy()
    expect(
      within(rows[2]).getByRole('button', { name: 'Cancel session on 22 May 2026 at 2:30 PM' }),
    ).toBeTruthy()
  })

  it('shows an empty message when the batch has no sessions', async () => {
    serveBatch({ sessions: [] })
    open()

    expect(await screen.findByText('No sessions scheduled for this batch yet.')).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
  })

  it('shows Batch not found for an unknown id and links back to courses', async () => {
    serve(`batches/${BATCH}`, () => 404)
    const { user } = open()

    await screen.findByRole('heading', { name: 'Batch not found' })
    await user.click(screen.getByRole('link', { name: 'Back to courses' }))

    expect(await screen.findByRole('heading', { name: 'Courses' })).toBeTruthy()
  })

  it('offers a retry when the batch fails to load', async () => {
    let status = 500
    serve(`batches/${BATCH}`, () => (status === 200 ? batch() : status))
    serve(`courses/${COURSE}`, () => course())
    serve(`instructors/${INSTRUCTOR}`, () => ({ firstName: 'David', lastName: 'Miller' }))
    serve(`batches/${BATCH}/sessions`, () => [])
    const { user } = open()

    await screen.findByText('The batch was not loaded. Check your connection and try again.')
    status = 200
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: 'Category B Practical, starts 12 May 2026',
      }),
    ).toBeTruthy()
  })

  it('keeps the batch visible with a retry when sessions fail to load', async () => {
    let answer: JsonBodyType | number = 500
    serve(`batches/${BATCH}`, () => batch())
    serve(`courses/${COURSE}`, () => course())
    serve(`instructors/${INSTRUCTOR}`, () => ({ firstName: 'David', lastName: 'Miller' }))
    serve(`batches/${BATCH}/sessions`, () => answer)
    const { user } = open()

    await screen.findByRole('heading', {
      level: 1,
      name: 'Category B Practical, starts 12 May 2026',
    })
    expect(await screen.findByText('David Miller')).toBeTruthy()
    expect((await screen.findByRole('alert')).textContent).toContain(
      'The sessions were not loaded. Check your connection and try again.',
    )

    answer = [session()]
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await sessionRows()).toHaveLength(1)
  })

  it('never shows an ID when the course lookup fails', async () => {
    serveBatch({ courseResponse: 500, sessions: [] })
    open()

    await screen.findByRole('heading', { level: 1, name: 'Batch, starts 12 May 2026' })
    expect(
      (await screen.findByRole('link', { name: 'Course not loaded' })).getAttribute('href'),
    ).toBe(`/courses/${COURSE}`)
    expect(document.body.textContent).not.toContain('00000000-')
  })
})

describe('add session dialog', () => {
  afterEach(() => vi.restoreAllMocks())

  it('adds a session, closes, toasts and shows it in date order', async () => {
    serveBatch({
      sessions: [
        session({ id: '00000000-0000-0000-0000-000000000010', sessionDate: '2026-05-26' }),
      ],
    })
    const { bodies } = serveSessions([
      session({
        id: '00000000-0000-0000-0000-000000000011',
        sessionDate: '2026-05-26',
        startTime: '14:00:00',
        endTime: '16:00:00',
      }),
      session({
        id: '00000000-0000-0000-0000-000000000012',
        sessionDate: '2026-05-19',
        startTime: '10:00:00',
        endTime: '12:00:00',
      }),
    ])
    const { user, invalidate } = open()

    await openDialog(user)
    await fillSession(user, {
      date: '2026-05-12',
      start: '09:00',
      end: '11:30',
      location: '  Training Yard A  ',
    })
    await user.click(submit())

    expect(await screen.findByText('Session added.')).toBeTruthy()
    expect(bodies).toEqual([
      {
        sessionDate: '2026-05-12',
        startTime: '09:00',
        endTime: '11:30',
        location: 'Training Yard A',
      },
    ])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['batches', 'sessions', BATCH] })
    expect(screen.queryByRole('dialog')).toBeNull()

    await screen.findByRole('cell', { name: '12 May 2026' })
    const rows = await sessionRows()
    expect(
      rows.map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toEqual([
      ['12 May 2026', '9:00 AM', '11:30 AM', 'Training Yard A', 'Planned', 'MoveCancel'],
      ['19 May 2026', '10:00 AM', '12:00 PM', 'Training Yard A', 'Held', ''],
      ['26 May 2026', '2:00 PM', '4:00 PM', 'Training Yard A', 'Held', ''],
    ])
  })

  it.each(['2026-05-12', '2026-06-20'])('accepts batch boundary date %s', async (date) => {
    serveBatch({ sessions: [] })
    const { bodies } = serveSessions([])
    const { user } = open()

    await openDialog(user)
    await fillSession(user, { date })
    await user.click(submit())

    await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(bodies).toEqual([
      { sessionDate: date, startTime: '09:00', endTime: '11:00', location: null },
    ])
  })

  it.each(['2026-05-11', '2026-06-21'])(
    'refuses %s outside the batch and sends nothing',
    async (date) => {
      serveBatch()
      const { bodies } = serveSessions()
      const { user } = open()

      await openDialog(user)
      await fillSession(user, { date })
      await user.click(submit())

      expect(await screen.findByText('Date must be within the batch dates.')).toBeTruthy()
      expect(field('Date').getAttribute('aria-invalid')).toBe('true')
      expect(screen.getByRole('dialog')).toBeTruthy()
      expect(bodies).toEqual([])
    },
  )

  it.each([
    { start: '11:00', end: '11:00' },
    { start: '11:00', end: '10:30' },
  ])('refuses end time $end after start $start and sends nothing', async ({ start, end }) => {
    serveBatch()
    const { bodies } = serveSessions()
    const { user } = open()

    await openDialog(user)
    await fillSession(user, { start, end })
    await user.click(submit())

    expect(await screen.findByText('End time must be after the start time.')).toBeTruthy()
    expect(field('End time').getAttribute('aria-invalid')).toBe('true')
    expect(screen.getByRole('dialog')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it('shows field errors when required values are missing and sends nothing', async () => {
    serveBatch()
    const { bodies } = serveSessions()
    const { user } = open()

    await openDialog(user)
    await user.click(submit())

    expect(await screen.findByText('Enter a date.')).toBeTruthy()
    expect(screen.getByText('Enter a start time.')).toBeTruthy()
    expect(screen.getByText('Enter an end time.')).toBeTruthy()
    expect(screen.getByRole('dialog')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it.each([
    [422, 'urn:dpp:session-outside-batch', 'Date must be within the batch dates.'],
    [422, 'urn:dpp:invalid-session-interval', 'End time must be after the start time.'],
    [404, undefined, 'This batch was not found.'],
    [400, undefined, 'Something went wrong. Try again.'],
    [422, 'urn:dpp:other', 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, 'The session was not added. Check your connection and try again.'],
  ])('keeps the dialog open with its values after a %i %s', async (status, type, message) => {
    serveBatch()
    serveSessions([session()], () =>
      HttpResponse.json({ status, type, detail: `secret ${BATCH}` }, { status }),
    )
    const { user } = open()

    await openDialog(user)
    await fillSession(user, { date: '2026-05-20', start: '09:00', end: '11:00', location: 'Yard' })
    await user.click(submit())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(screen.getByRole('dialog')).toBeTruthy()
    expect(field('Date').value).toBe('2026-05-20')
    expect(field('Start time').value).toBe('09:00')
    expect(field('End time').value).toBe('11:00')
    expect(field('Location').value).toBe('Yard')
    expect((submit() as HTMLButtonElement).disabled).toBe(false)
  })

  it('disables submit while sending and ignores a repeat submit', async () => {
    serveBatch()
    let release: (response: Response) => void = () => {}
    let attempts = 0
    const { bodies } = serveSessions([session()], () => {
      attempts += 1
      if (attempts === 1) {
        return new Promise<Response>((resolve) => {
          release = resolve
        })
      }
      return HttpResponse.json(session({ status: 'PLANNED' }), { status: 201 })
    })
    const { user } = open()

    await openDialog(user)
    await fillSession(user)
    await user.click(submit())
    await vi.waitFor(() => expect((submit() as HTMLButtonElement).disabled).toBe(true))
    expect(field('Date').matches(':disabled')).toBe(true)
    const form = submit().closest('form')!
    form.requestSubmit()
    expect(bodies).toHaveLength(1)

    release(new HttpResponse(null, { status: 500 }))
    expect((await screen.findByRole('alert')).textContent).toBe(
      'The session was not added. Check your connection and try again.',
    )
    expect(bodies).toHaveLength(1)
    expect((submit() as HTMLButtonElement).disabled).toBe(false)

    await user.click(submit())
    await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(bodies).toHaveLength(2)
  })

  it('fails at once when offline, without queueing the write', async () => {
    serveBatch()
    const { bodies } = serveSessions([session()], () => HttpResponse.error())
    const { user } = open()

    await openDialog(user)
    await fillSession(user)
    onlineManager.setOnline(false)
    try {
      await user.click(submit())

      expect((await screen.findByRole('alert')).textContent).toBe(
        'The session was not added. Check your connection and try again.',
      )
    } finally {
      onlineManager.setOnline(true)
    }
    expect(bodies).toHaveLength(1)
    expect(screen.getByRole('dialog')).toBeTruthy()
  })

  it('closes on Cancel and Escape without sending and returns focus to the trigger', async () => {
    serveBatch()
    const { bodies } = serveSessions()
    const { user } = open()

    const button = await trigger()
    await openDialog(user)
    await user.click(within(dialog()).getByRole('button', { name: 'Cancel' }))

    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() => expect(document.activeElement).toBe(button))

    await user.click(button)
    await screen.findByRole('dialog', { name: 'Add session' })
    await user.keyboard('{Escape}')

    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() => expect(document.activeElement).toBe(button))
    expect(bodies).toEqual([])
  })
})

describe('cancel session dialog', () => {
  afterEach(() => vi.restoreAllMocks())

  const FIRST = '00000000-0000-0000-0000-000000000021'
  const SECOND = '00000000-0000-0000-0000-000000000022'

  const cancelDialog = () => screen.getByRole('dialog', { name: 'Cancel session?' })
  const cancelConfirm = () => within(cancelDialog()).getByRole('button', { name: 'Cancel session' })
  const cancelDismiss = () => within(cancelDialog()).getByRole('button', { name: 'Keep session' })

  it('cancels the chosen planned session, toasts, refreshes and removes its action', async () => {
    serveBatch()
    const { calls } = serveCancel([
      session({
        id: FIRST,
        sessionDate: '2026-05-12',
        startTime: '09:00:00',
        endTime: '11:00:00',
        status: 'PLANNED',
      }),
      session({
        id: SECOND,
        sessionDate: '2026-05-22',
        startTime: '14:30:00',
        endTime: '16:30:00',
        location: null,
        status: 'PLANNED',
      }),
    ])
    const { user, invalidate } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Cancel session on 22 May 2026 at 2:30 PM' }),
    )
    const dialog = cancelDialog()
    expect(dialog.textContent).toContain('22 May 2026')
    expect(dialog.textContent).toContain('2:30 PM')
    expect(dialog.textContent).toContain('4:30 PM')
    expect(dialog.textContent).toContain('Enrolled students will be notified.')
    await user.click(cancelConfirm())

    expect(await screen.findByText('Session cancelled.')).toBeTruthy()
    expect(calls).toEqual([{ id: SECOND, url: `/api/v1/batches/${BATCH}/sessions/${SECOND}` }])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['batches', 'sessions', BATCH] })
    expect(screen.queryByRole('dialog')).toBeNull()

    await vi.waitFor(() =>
      expect(
        screen.queryByRole('button', { name: 'Cancel session on 22 May 2026 at 2:30 PM' }),
      ).toBeNull(),
    )
    const rows = await sessionRows()
    expect(
      rows.map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toEqual([
      ['12 May 2026', '9:00 AM', '11:00 AM', 'Training Yard A', 'Planned', 'MoveCancel'],
      ['22 May 2026', '2:30 PM', '4:30 PM', '-', 'Cancelled', ''],
    ])
    expect(within(rows[1]).queryByRole('button')).toBeNull()
    expect(
      within(rows[0]).getByRole('button', { name: 'Cancel session on 12 May 2026 at 9:00 AM' }),
    ).toBeTruthy()
    expect(document.activeElement).toBe(screen.getByRole('heading', { level: 2, name: 'Sessions' }))
  })

  it('sends nothing on Keep session or Escape and returns focus to the row action', async () => {
    serveBatch()
    const { calls } = serveCancel([
      session({ id: FIRST, status: 'PLANNED', sessionDate: '2026-05-12' }),
    ])
    const { user } = open()

    const button = await screen.findByRole('button', {
      name: 'Cancel session on 12 May 2026 at 9:00 AM',
    })
    await user.click(button)
    await screen.findByRole('dialog', { name: 'Cancel session?' })
    await user.click(cancelDismiss())

    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() => expect(document.activeElement).toBe(button))

    await user.click(button)
    await screen.findByRole('dialog', { name: 'Cancel session?' })
    await user.keyboard('{Escape}')

    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() => expect(document.activeElement).toBe(button))
    expect(calls).toEqual([])
  })

  it('shows the not-planned message and refreshes the list when cancelled elsewhere', async () => {
    serveBatch()
    const { calls, gets } = serveCancel(
      [
        session({
          id: FIRST,
          sessionDate: '2026-05-22',
          startTime: '14:30:00',
          endTime: '16:30:00',
          status: 'PLANNED',
        }),
      ],
      (_id, stored) => {
        stored[0] = { ...stored[0]!, status: 'CANCELLED' }
        return HttpResponse.json(
          { status: 409, type: 'urn:dpp:session-not-planned', detail: `secret ${BATCH}` },
          { status: 409 },
        )
      },
    )
    const { user, invalidate } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Cancel session on 22 May 2026 at 2:30 PM' }),
    )
    await user.click(cancelConfirm())

    expect((await screen.findByRole('alert')).textContent).toBe(
      'This session is no longer planned.',
    )
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(cancelDialog()).toBeTruthy()
    expect((cancelConfirm() as HTMLButtonElement).disabled).toBe(false)
    expect(calls).toHaveLength(1)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['batches', 'sessions', BATCH] })
    await vi.waitFor(() => expect(gets).toHaveLength(2))

    await user.click(cancelDismiss())
    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() =>
      expect(
        screen.queryByRole('button', { name: 'Cancel session on 22 May 2026 at 2:30 PM' }),
      ).toBeNull(),
    )
    const rows = await sessionRows()
    expect(
      rows.map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toEqual([['22 May 2026', '2:30 PM', '4:30 PM', 'Training Yard A', 'Cancelled', '']])
    expect(within(rows[0]).queryByRole('button')).toBeNull()
    expect(document.activeElement).toBe(screen.getByRole('heading', { level: 2, name: 'Sessions' }))
  })

  it.each([
    [403, undefined, 'You do not have access to this.'],
    [404, undefined, 'This session was not found.'],
    [400, undefined, 'Something went wrong. Try again.'],
    [409, 'urn:dpp:other', 'Something went wrong. Try again.'],
    [500, undefined, 'The session was not cancelled. Check your connection and try again.'],
  ])('keeps the dialog open with a %i %s failure message', async (status, type, message) => {
    serveBatch()
    serveCancel([session({ status: 'PLANNED' })], () =>
      HttpResponse.json({ status, type, detail: `secret ${BATCH}` }, { status }),
    )
    const { user, invalidate } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Cancel session on 12 May 2026 at 9:00 AM' }),
    )
    await user.click(cancelConfirm())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(cancelDialog()).toBeTruthy()
    expect((cancelConfirm() as HTMLButtonElement).disabled).toBe(false)
    expect(invalidate).not.toHaveBeenCalled()
  })

  it('disables confirm while sending, ignores Escape and retries after a failure', async () => {
    serveBatch()
    let release: (response: Response) => void = () => {}
    let attempts = 0
    const { calls } = serveCancel([session({ status: 'PLANNED' })], () => {
      attempts += 1
      if (attempts === 1) {
        return new Promise<Response>((resolve) => {
          release = resolve
        })
      }
      return new HttpResponse(null, { status: 204 })
    })
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Cancel session on 12 May 2026 at 9:00 AM' }),
    )
    await user.click(cancelConfirm())
    await vi.waitFor(() => expect((cancelConfirm() as HTMLButtonElement).disabled).toBe(true))
    expect((cancelDismiss() as HTMLButtonElement).disabled).toBe(true)
    expect(cancelConfirm().querySelector('[class*="animate-spin"]')).toBeTruthy()
    await user.keyboard('{Escape}')
    expect(cancelDialog()).toBeTruthy()
    await user.click(cancelConfirm())
    expect(calls).toHaveLength(1)

    release(new HttpResponse(null, { status: 500 }))
    expect((await screen.findByRole('alert')).textContent).toBe(
      'The session was not cancelled. Check your connection and try again.',
    )
    expect(calls).toHaveLength(1)
    expect((cancelConfirm() as HTMLButtonElement).disabled).toBe(false)

    await user.click(cancelConfirm())
    await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(calls).toHaveLength(2)
  })

  it('fails at once when offline, without queueing the write', async () => {
    serveBatch()
    const { calls } = serveCancel([session({ status: 'PLANNED' })], () => HttpResponse.error())
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Cancel session on 12 May 2026 at 9:00 AM' }),
    )
    onlineManager.setOnline(false)
    try {
      await user.click(cancelConfirm())

      expect((await screen.findByRole('alert')).textContent).toBe(
        'The session was not cancelled. Check your connection and try again.',
      )
    } finally {
      onlineManager.setOnline(true)
    }
    expect(calls).toHaveLength(1)
    expect(cancelDialog()).toBeTruthy()
  })
})

describe('move session dialog', () => {
  afterEach(() => vi.restoreAllMocks())

  const FIRST = '00000000-0000-0000-0000-000000000021'
  const SECOND = '00000000-0000-0000-0000-000000000022'

  const planned = (over = {}) =>
    session({
      id: FIRST,
      sessionDate: '2026-05-12',
      startTime: '09:00:00',
      endTime: '11:00:00',
      location: 'Training Yard A',
      status: 'PLANNED',
      ...over,
    })

  const moveDialog = () => screen.getByRole('dialog', { name: 'Move session' })
  const moveSubmit = () => within(moveDialog()).getByRole('button', { name: 'Move session' })
  const moveField = (label: string) =>
    within(moveDialog()).getByLabelText<HTMLInputElement>(label, { exact: false })

  async function replace(user: User, label: string, value: string) {
    await user.clear(moveField(label))
    if (value) await user.type(moveField(label), value)
  }

  async function setDateTimes(
    user: User,
    { date = '2026-05-25', start = '10:15', end = '12:00' } = {},
  ) {
    await replace(user, 'Date', date)
    await replace(user, 'Start time', start)
    await replace(user, 'End time', end)
  }

  it('moves a planned session, updates the row and order, toasts and refreshes', async () => {
    serveBatch()
    const { calls, gets } = serveMove([
      planned({
        id: FIRST,
        sessionDate: '2026-05-12',
        startTime: '09:00:00',
        endTime: '11:00:00',
      }),
      planned({
        id: SECOND,
        sessionDate: '2026-05-22',
        startTime: '14:30:00',
        endTime: '16:30:00',
        location: 'Highway Loop',
      }),
    ])
    const { user, invalidate } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    expect(moveDialog().textContent).toContain('Move session')
    expect(moveField('Date').value).toBe('2026-05-12')
    expect(moveField('Start time').value).toBe('09:00:00')
    expect(moveField('End time').value).toBe('11:00:00')
    expect(moveField('Location').value).toBe('Training Yard A')
    expect(moveField('Location').readOnly).toBe(true)

    await setDateTimes(user)
    await user.click(moveSubmit())

    expect(await screen.findByText('Session moved.')).toBeTruthy()
    expect(calls).toEqual([
      {
        id: FIRST,
        url: `/api/v1/batches/${BATCH}/sessions/${FIRST}`,
        body: { sessionDate: '2026-05-25', startTime: '10:15', endTime: '12:00' },
      },
    ])
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['batches', 'sessions', BATCH] })
    await vi.waitFor(() => expect(gets).toHaveLength(2))

    const rows = await sessionRows()
    expect(
      rows.map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toEqual([
      ['22 May 2026', '2:30 PM', '4:30 PM', 'Highway Loop', 'Planned', 'MoveCancel'],
      ['25 May 2026', '10:15 AM', '12:00 PM', 'Training Yard A', 'Planned', 'MoveCancel'],
    ])
    await vi.waitFor(() =>
      expect(document.activeElement).toBe(
        screen.getByRole('button', { name: 'Move session on 25 May 2026 at 10:15 AM' }),
      ),
    )
  })

  it('shows an empty location as a dash read only', async () => {
    serveBatch()
    serveMove([planned({ location: null })])
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    expect(moveField('Location').value).toBe('-')
    expect(moveField('Location').readOnly).toBe(true)
    expect(moveField('Start time').value).toBe('09:00:00')
  })

  it('moves a session with a long stored location it cannot edit', async () => {
    serveBatch()
    const longLocation = 'a'.repeat(201)
    const { calls } = serveMove([planned({ location: longLocation })])
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    expect(moveField('Location').value).toBe(longLocation)
    await user.click(moveSubmit())

    await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(calls).toHaveLength(1)
    expect(calls[0]?.body).toEqual({
      sessionDate: '2026-05-12',
      startTime: '09:00:00',
      endTime: '11:00:00',
    })
  })

  type InvalidMove = { date?: string; start?: string; end?: string }

  it.each<[string, InvalidMove, string, string]>([
    [
      'a date outside the batch',
      { date: '2026-05-11' },
      'Date must be within the batch dates.',
      'Date',
    ],
    [
      'an end time not after the start',
      { start: '11:00', end: '11:00' },
      'End time must be after the start time.',
      'End time',
    ],
  ])('refuses %s and sends nothing', async (_name, values, message, invalidField) => {
    serveBatch()
    const { calls } = serveMove([planned()])
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    if (values.date) await replace(user, 'Date', values.date)
    if (values.start) await replace(user, 'Start time', values.start)
    if (values.end) await replace(user, 'End time', values.end)
    await user.click(moveSubmit())

    expect(await within(moveDialog()).findByText(message)).toBeTruthy()
    expect(moveField(invalidField).getAttribute('aria-invalid')).toBe('true')
    expect(moveDialog()).toBeTruthy()
    expect(calls).toEqual([])
  })

  it('shows field errors when required values are missing and sends nothing', async () => {
    serveBatch()
    const { calls } = serveMove([planned()])
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    await replace(user, 'Date', '')
    await replace(user, 'Start time', '')
    await replace(user, 'End time', '')
    await user.click(moveSubmit())

    expect(await within(moveDialog()).findByText('Enter a date.')).toBeTruthy()
    expect(within(moveDialog()).getByText('Enter a start time.')).toBeTruthy()
    expect(within(moveDialog()).getByText('Enter an end time.')).toBeTruthy()
    expect(calls).toEqual([])
  })

  it('shows the not-planned message, refreshes the list and focuses Sessions after dismissal', async () => {
    serveBatch()
    const { calls, gets } = serveMove([planned()], (_id, _body, stored) => {
      stored[0] = { ...stored[0]!, status: 'CANCELLED' }
      return HttpResponse.json(
        { status: 409, type: 'urn:dpp:session-not-planned', detail: `secret ${BATCH}` },
        { status: 409 },
      )
    })
    const { user, invalidate } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    await user.click(moveSubmit())

    expect((await within(moveDialog()).findByRole('alert')).textContent).toBe(
      'This session is no longer planned.',
    )
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(moveDialog()).toBeTruthy()
    expect((moveSubmit() as HTMLButtonElement).disabled).toBe(false)
    expect(calls).toHaveLength(1)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['batches', 'sessions', BATCH] })
    await vi.waitFor(() => expect(gets).toHaveLength(2))

    await user.click(within(moveDialog()).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() =>
      expect(screen.queryByRole('button', { name: /^Move session on/ })).toBeNull(),
    )
    const rows = await sessionRows()
    expect(
      rows.map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toEqual([['12 May 2026', '9:00 AM', '11:00 AM', 'Training Yard A', 'Cancelled', '']])
    expect(within(rows[0]).queryByRole('button')).toBeNull()
    expect(document.activeElement).toBe(screen.getByRole('heading', { level: 2, name: 'Sessions' }))
  })

  it.each([
    [422, 'urn:dpp:session-outside-batch', 'Date must be within the batch dates.'],
    [422, 'urn:dpp:invalid-session-interval', 'End time must be after the start time.'],
    [404, undefined, 'This session was not found.'],
    [400, undefined, 'Something went wrong. Try again.'],
    [409, 'urn:dpp:other', 'Something went wrong. Try again.'],
    [422, 'urn:dpp:other', 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, 'The session was not moved. Check your connection and try again.'],
  ])('keeps the dialog open with a %i %s failure message', async (status, type, message) => {
    serveBatch()
    serveMove([planned()], () =>
      HttpResponse.json({ status, type, detail: `secret ${BATCH}` }, { status }),
    )
    const { user, invalidate } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    await setDateTimes(user)
    await user.click(moveSubmit())

    expect((await within(moveDialog()).findByRole('alert')).textContent).toBe(message)
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(moveDialog()).toBeTruthy()
    expect(moveField('Date').value).toBe('2026-05-25')
    expect(moveField('Start time').value).toBe('10:15')
    expect(moveField('End time').value).toBe('12:00')
    expect(moveField('Location').value).toBe('Training Yard A')
    expect(moveField('Location').readOnly).toBe(true)
    expect((moveSubmit() as HTMLButtonElement).disabled).toBe(false)
    expect(invalidate).not.toHaveBeenCalled()
  })

  it('disables the dialog while sending, ignores repeat submits and retries after a failure', async () => {
    serveBatch()
    let release: (response: Response) => void = () => {}
    let attempts = 0
    const { calls } = serveMove([planned()], () => {
      attempts += 1
      if (attempts === 1) {
        return new Promise<Response>((resolve) => {
          release = resolve
        })
      }
      return HttpResponse.json(
        planned({ sessionDate: '2026-05-25', startTime: '10:15:00', endTime: '12:00:00' }),
        { status: 200 },
      )
    })
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    await setDateTimes(user)
    await user.click(moveSubmit())
    await vi.waitFor(() => expect((moveSubmit() as HTMLButtonElement).disabled).toBe(true))
    expect(moveField('Date').matches(':disabled')).toBe(true)
    expect(
      (within(moveDialog()).getByRole('button', { name: 'Cancel' }) as HTMLButtonElement).disabled,
    ).toBe(true)
    await user.keyboard('{Escape}')
    expect(moveDialog()).toBeTruthy()
    const form = moveSubmit().closest('form')!
    form.requestSubmit()
    expect(calls).toHaveLength(1)

    release(new HttpResponse(null, { status: 500 }))
    expect((await within(moveDialog()).findByRole('alert')).textContent).toBe(
      'The session was not moved. Check your connection and try again.',
    )
    expect(calls).toHaveLength(1)
    expect((moveSubmit() as HTMLButtonElement).disabled).toBe(false)

    await user.click(moveSubmit())
    await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(calls).toHaveLength(2)
  })

  it('fails at once when offline, without queueing the write', async () => {
    serveBatch()
    const { calls } = serveMove([planned()], () => HttpResponse.error())
    const { user } = open()

    await user.click(
      await screen.findByRole('button', { name: 'Move session on 12 May 2026 at 9:00 AM' }),
    )
    await setDateTimes(user)
    onlineManager.setOnline(false)
    try {
      await user.click(moveSubmit())

      expect((await within(moveDialog()).findByRole('alert')).textContent).toBe(
        'The session was not moved. Check your connection and try again.',
      )
    } finally {
      onlineManager.setOnline(true)
    }
    expect(calls).toHaveLength(1)
    expect(moveDialog()).toBeTruthy()
  })

  it('sends nothing on Cancel or Escape and returns focus to the row Move action', async () => {
    serveBatch()
    const { calls } = serveMove([planned()])
    const { user } = open()

    const button = await screen.findByRole('button', {
      name: 'Move session on 12 May 2026 at 9:00 AM',
    })
    await user.click(button)
    await screen.findByRole('dialog', { name: 'Move session' })
    await user.click(within(moveDialog()).getByRole('button', { name: 'Cancel' }))

    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() => expect(document.activeElement).toBe(button))

    await user.click(button)
    await screen.findByRole('dialog', { name: 'Move session' })
    await user.keyboard('{Escape}')

    expect(screen.queryByRole('dialog')).toBeNull()
    await vi.waitFor(() => expect(document.activeElement).toBe(button))
    expect(calls).toEqual([])
  })
})
