import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { describe, expect, it } from 'vitest'
import { formatMoney } from '@/shared/lib/money'
import { server } from '@/shared/testing/server'
import { Component as CourseListPage } from './course-list-page'

const course = (n: number, over = {}) => ({
  id: `00000000-0000-0000-0000-00000000000${n}`,
  title: `Course ${n}`,
  description: 'A course',
  courseType: 'PRACTICAL',
  durationHours: 8,
  price: 400,
  active: true,
  ...over,
})

/** Serves the list from `respond` and records each query string asked for. */
function serveCourses(respond: (query: URLSearchParams) => Response | Promise<Response>) {
  const calls: string[] = []
  server.use(
    http.get('*/api/v1/courses', ({ request }) => {
      const query = new URL(request.url).searchParams
      calls.push(query.toString())
      return respond(query)
    }),
  )
  return calls
}

const page = (items: unknown[], totalElements = items.length, number = 0) =>
  HttpResponse.json({ items, page: number, size: 20, totalElements })

function open(path = '/courses') {
  const router = createMemoryRouter(
    [
      { path: '/courses', Component: CourseListPage },
      { path: '/courses/:id', Component: () => <h1>Course detail</h1> },
    ],
    { initialEntries: [path] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  const address = () => router.state.location.pathname + router.state.location.search
  return { address, user: userEvent.setup() }
}

const rowOf = async (title: string) =>
  (await screen.findByRole('link', { name: title })).closest<HTMLElement>('tr')!

const cellsOf = async (title: string) =>
  within(await rowOf(title))
    .getAllByRole('cell')
    .map((cell) => cell.textContent)

describe('course list page', () => {
  it('lists active and inactive courses with their state', async () => {
    const calls = serveCourses(() =>
      page([course(1), course(2, { courseType: 'THEORY', price: 0, active: false })]),
    )
    open()

    expect(await cellsOf('Course 1')).toEqual([
      'Course 1',
      'Practical',
      '8',
      formatMoney(400),
      'Active',
    ])
    expect(await cellsOf('Course 2')).toEqual([
      'Course 2',
      'Theory',
      '8',
      formatMoney(0),
      'Inactive',
    ])
    // No activeOnly: inactive courses must come back too.
    expect(calls).toEqual(['page=0&size=20'])
  })

  it('opens the course when the row is clicked', async () => {
    serveCourses(() => page([course(1)]))
    const { address, user } = open()

    await user.click(within(await rowOf('Course 1')).getByText('Practical'))

    expect(await screen.findByRole('heading', { name: 'Course detail' })).toBeDefined()
    expect(address()).toBe('/courses/00000000-0000-0000-0000-000000000001')
  })

  it('keeps the page in the address', async () => {
    const calls = serveCourses((query) => {
      const number = Number(query.get('page'))
      return page([course(number + 1)], 40, number)
    })
    const { address, user } = open()
    await screen.findByText('Showing 1–20 of 40 courses')

    await user.click(screen.getByRole('link', { name: 'Next' }))

    await screen.findByText('Showing 21–40 of 40 courses')
    expect(address()).toBe('/courses?page=2')
    expect(calls).toEqual(['page=0&size=20', 'page=1&size=20'])
  })

  it('shows loading, not the empty page it is leaving', async () => {
    serveCourses((query) =>
      query.get('page') === '0' ? new Promise<Response>(() => {}) : page([], 3, 8),
    )
    const { user } = open('/courses?page=9')

    await user.click(await screen.findByRole('link', { name: 'Go to the first page' }))

    expect(await screen.findByText('Loading courses…')).toBeDefined()
    expect(screen.queryByText('No courses on this page.')).toBeNull()
  })

  it('links to the new course screen', async () => {
    serveCourses(() => page([course(1)]))
    open()

    expect(screen.getByRole('link', { name: 'New course' }).getAttribute('href')).toBe(
      '/courses/new',
    )
  })

  it('says so when there are no courses', async () => {
    serveCourses(() => page([]))
    open()

    expect(await screen.findByText('No courses yet.')).toBeDefined()
    expect(screen.queryByRole('table')).toBeNull()
    expect(screen.getAllByRole('link', { name: 'New course' })).toHaveLength(2)
  })

  it('leads back to the first page from a page past the end', async () => {
    serveCourses((query) => page([], 3, Number(query.get('page'))))
    open('/courses?page=9')

    const link = await screen.findByRole('link', { name: 'Go to the first page' })

    expect(link).toHaveProperty('search', '?page=1')
    expect(screen.queryByText('No courses yet.')).toBeNull()
  })

  it.each([
    [500, 'The courses were not loaded. Check your connection and try again.'],
    [403, 'You do not have access to this.'],
  ])('explains a %s and retries', async (status, message) => {
    let fail = true
    const calls = serveCourses(() =>
      fail ? HttpResponse.json({ status }, { status }) : page([course(1)]),
    )
    const { user } = open()
    expect((await screen.findByRole('alert')).textContent).toBe(message)

    fail = false
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    await rowOf('Course 1')
    expect(calls).toHaveLength(2)
  })
})
