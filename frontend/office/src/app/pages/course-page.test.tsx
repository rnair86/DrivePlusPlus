import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { JsonBodyType } from 'msw'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { describe, expect, it } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as CoursePage } from './course-page'

const COURSE = '00000000-0000-0000-0000-000000000002'
const INSTRUCTOR = '00000000-0000-0000-0000-000000000004'
const BATCH = '00000000-0000-0000-0000-000000000005'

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
  capacity: 12,
  status: 'SCHEDULED',
  seatsLeft: 4,
  ...over,
})

/** `count` batches a day apart from 1 January 2026, so the 51st starts on 20 February. */
const manyBatches = (count: number) =>
  Array.from({ length: count }, (_, i) =>
    batch({
      id: `00000000-0000-0000-0001-${String(i).padStart(12, '0')}`,
      startDate: new Date(Date.UTC(2026, 0, i + 1)).toISOString().slice(0, 10),
    }),
  )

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

const page = (items: ReturnType<typeof batch>[], url: URL) => {
  const number = Number(url.searchParams.get('page'))
  return {
    items: items.slice(number * 50, (number + 1) * 50),
    page: number,
    size: 50,
    totalElements: items.length,
  }
}

function serveCourse({ found = course(), batches = [batch()] } = {}) {
  serve(`courses/${COURSE}`, () => found)
  serve(`instructors/${INSTRUCTOR}`, () => ({ firstName: 'David', lastName: 'Miller' }))
  return serve('batches', (url) => page(batches, url))
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/courses', Component: () => <h1>Courses</h1> },
      { path: '/courses/:id', Component: CoursePage },
      { path: '/batches/:id', Component: () => <h1>Batch</h1> },
    ],
    { initialEntries: [`/courses/${COURSE}`] },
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

const rows = async () =>
  within(await screen.findByRole('table', { name: 'Batches' }))
    .getAllByRole('row')
    .slice(1)

describe('course page', () => {
  it('shows the course and its batches with seats left', async () => {
    const calls = serveCourse()
    open()

    await screen.findByRole('heading', { level: 1, name: 'Beginner Package' })
    for (const text of ['Active', 'Combo', '30 hours', '$1,250.00', course().description]) {
      expect(screen.getByText(text)).toBeTruthy()
    }

    const [row] = await rows()
    await within(row).findByText('David Miller')
    const cells = within(row)
      .getAllByRole('cell')
      .map((cell) => cell.textContent)
    expect(cells).toEqual(['12 May 2026', '20 Jun 2026', 'David Miller', '12', '4', 'Scheduled'])
    expect(within(row).getByRole('link', { name: '12 May 2026' }).getAttribute('href')).toBe(
      `/batches/${BATCH}`,
    )
    expect(calls[0].searchParams.get('courseId')).toBe(COURSE)
    expect(calls[0].searchParams.has('status')).toBe(false)
  })

  it('opens a batch from anywhere in its row', async () => {
    serveCourse()
    const { router, user } = open()

    const [row] = await rows()
    await user.click(within(row).getAllByRole('cell')[1])

    expect(router.state.location.pathname).toBe(`/batches/${BATCH}`)
  })

  it('shows a dash for a blank description', async () => {
    serveCourse({ found: course({ description: '' }) })
    open()

    await screen.findByRole('heading', { level: 1 })
    expect(screen.getByText('-')).toBeTruthy()
  })

  it('marks an inactive course and hides the new batch link', async () => {
    serveCourse({ found: course({ active: false }) })
    open()

    expect(await screen.findByText('Inactive')).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'New batch' })).toBeNull()
  })

  it('links to the new batch screen when the course is active', async () => {
    serveCourse({ found: course({ active: true }) })
    open()

    const link = await screen.findByRole('link', { name: 'New batch' })
    expect(link.getAttribute('href')).toBe(`/courses/${COURSE}/batches/new`)
  })

  it('says when the course has no batches', async () => {
    serveCourse({ batches: [] })
    open()

    expect(await screen.findByText('No batches for this course yet.')).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
  })

  it('says when the course is not found, and links to the list', async () => {
    serve(`courses/${COURSE}`, () => 404)
    const { user } = open()

    await screen.findByRole('heading', { name: 'Course not found' })
    await user.click(screen.getByRole('link', { name: 'Back to courses' }))

    expect(await screen.findByRole('heading', { name: 'Courses' })).toBeTruthy()
  })

  it('offers a retry when the course is not loaded', async () => {
    let status = 500
    serve(`courses/${COURSE}`, () => (status === 200 ? course() : status))
    serve('batches', (url) => page([], url))
    const { user } = open()

    await screen.findByText('The course was not loaded. Check your connection and try again.')
    status = 200
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByRole('heading', { name: 'Beginner Package' })).toBeTruthy()
  })

  it('loads the batches after the first 50', async () => {
    serveCourse({ batches: manyBatches(51) })
    const { user } = open()

    expect(await rows()).toHaveLength(50)
    await user.click(screen.getByRole('button', { name: 'Show more batches' }))

    await screen.findByRole('link', { name: '20 Feb 2026' })
    expect(await rows()).toHaveLength(51)
    expect(screen.queryByRole('button', { name: 'Show more batches' })).toBeNull()
  })
})
