import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { JsonBodyType } from 'msw'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { describe, expect, it } from 'vitest'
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
  const user = userEvent.setup()
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { router, user }
}

const sessionRows = async () =>
  within(await screen.findByRole('table', { name: 'Sessions' }))
    .getAllByRole('row')
    .slice(1)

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
      ['12 May 2026', '9:00 AM', '11:00 AM', 'Training Yard A', 'Held'],
      ['19 May 2026', '10:00 AM', '12:00 PM', '-', 'Cancelled'],
      ['22 May 2026', '2:30 PM', '4:30 PM', '-', 'Planned'],
    ])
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
