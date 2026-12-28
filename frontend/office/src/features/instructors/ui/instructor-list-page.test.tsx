import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { describe, expect, it } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as InstructorListPage } from './instructor-list-page'

const instructor = (n: number, over = {}) => ({
  userId: `00000000-0000-0000-0000-00000000000${n}`,
  email: `instructor${n}@school.test`,
  status: 'ACTIVE',
  firstName: 'Instructor',
  lastName: `Number${n}`,
  phone: `555-000${n}`,
  licenseCertNumber: null,
  yearsExperience: 3,
  specialties: [],
  vehicleAssigned: `Car ${n}`,
  ...over,
})

/** Serves the list from `respond` and records each query string asked for. */
function serveInstructors(respond: (query: URLSearchParams) => Response | Promise<Response>) {
  const calls: string[] = []
  server.use(
    http.get('*/api/v1/instructors', ({ request }) => {
      const query = new URL(request.url).searchParams
      calls.push(query.toString())
      return respond(query)
    }),
  )
  return calls
}

const page = (items: unknown[], totalElements = items.length, number = 0) =>
  HttpResponse.json({ items, page: number, size: 20, totalElements })

function open(path = '/instructors') {
  const router = createMemoryRouter(
    [
      { path: '/instructors', Component: InstructorListPage },
      { path: '/instructors/new', Component: () => <h1>Register instructor</h1> },
      { path: '/instructors/:id', Component: () => <h1>Instructor detail</h1> },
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

const rowOf = async (name: string) =>
  (await screen.findByRole('link', { name })).closest<HTMLElement>('tr')!

describe('instructor list page', () => {
  it('lists instructors in the order served, with vehicle and account status', async () => {
    serveInstructors(() =>
      page([
        instructor(2),
        instructor(1, { phone: null, vehicleAssigned: null, status: 'SUSPENDED' }),
      ]),
    )
    open()

    const second = within(await rowOf('Instructor Number1'))

    expect(second.getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      'Instructor Number1',
      'instructor1@school.test',
      '-',
      '-',
      'Suspended',
    ])
    expect(second.getByRole('link').getAttribute('href')).toBe(
      '/instructors/00000000-0000-0000-0000-000000000001',
    )
    const table = within(screen.getByRole('table', { name: 'Instructors' }))
    expect(table.getAllByRole('link').map((link) => link.textContent)).toEqual([
      'Instructor Number2',
      'Instructor Number1',
    ])
    expect(document.body.textContent).not.toContain('00000000-')
  })

  it('opens the instructor when the row is clicked', async () => {
    serveInstructors(() => page([instructor(1)]))
    const { user } = open()

    await user.click(within(await rowOf('Instructor Number1')).getByText('Car 1'))

    expect(await screen.findByRole('heading', { name: 'Instructor detail' })).toBeDefined()
  })

  it('searches by name from page 1 and keeps the term in the address', async () => {
    const calls = serveInstructors((query) =>
      page(query.get('q') === 'priya' ? [instructor(2)] : [instructor(1), instructor(2)]),
    )
    const { address, user } = open('/instructors?page=3')

    await user.type(await screen.findByRole('searchbox', { name: 'Search by name' }), 'priya')

    await waitFor(() => expect(address()).toBe('/instructors?q=priya&page=1'))
    await waitFor(() =>
      expect(screen.queryByRole('link', { name: 'Instructor Number1' })).toBeNull(),
    )
    expect(screen.getByRole('link', { name: 'Instructor Number2' })).toBeDefined()
    expect(calls).toContain('q=priya&page=0&size=20')
  })

  it('offers to clear a search that matches nothing', async () => {
    serveInstructors((query) => page(query.get('q') ? [] : [instructor(1)]))
    const { address, user } = open('/instructors?q=zed')
    await screen.findByText('No instructors match "zed".')

    await user.click(screen.getByRole('button', { name: 'Clear search' }))

    expect(await screen.findByRole('link', { name: 'Instructor Number1' })).toBeDefined()
    expect(address()).toBe('/instructors?q=&page=1')
    const search = screen.getByRole('searchbox')
    expect(search).toHaveProperty('value', '')
    expect(document.activeElement).toBe(search)
  })

  it('does not claim there are no instructors while a cleared search loads', async () => {
    serveInstructors((query) => (query.has('q') ? page([]) : new Promise<Response>(() => {})))
    const { user } = open('/instructors?q=zz')
    await screen.findByText('No instructors match "zz".')

    await user.clear(screen.getByRole('searchbox'))

    expect(await screen.findByText('Loading instructors…')).toBeDefined()
    expect(screen.queryByText(/No instructors/)).toBeNull()
  })

  it('loads the list again after a failed load', async () => {
    let fail = true
    serveInstructors(() => (fail ? new HttpResponse(null, { status: 500 }) : page([instructor(1)])))
    const { user } = open()
    await screen.findByText('The instructors were not loaded. Check your connection and try again.')

    fail = false
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByRole('link', { name: 'Instructor Number1' })).toBeDefined()
  })

  it('says when the account may not list instructors', async () => {
    serveInstructors(() => new HttpResponse(null, { status: 403 }))
    open()

    expect(await screen.findByText('You do not have access to this.')).toBeDefined()
  })

  it('pages through the list, counting from 1 in the address', async () => {
    const calls = serveInstructors((query) => page([instructor(1)], 45, Number(query.get('page'))))
    const { address, user } = open()
    await screen.findByText('Showing 1–20 of 45 instructors')

    await user.click(screen.getByRole('link', { name: 'Next' }))

    await screen.findByText('Showing 21–40 of 45 instructors')
    expect(address()).toBe('/instructors?q=&page=2')
    expect(calls).toContain('page=1&size=20')
  })

  it('offers the first page when this one is past the end', async () => {
    serveInstructors(() => page([], 3, 8))
    open('/instructors?page=9')

    const first = await screen.findByRole('link', { name: 'Go to the first page' })

    expect(first.getAttribute('href')).toBe('/instructors?q=&page=1')
  })

  it('links to register an instructor from the header', async () => {
    serveInstructors(() => page([instructor(1)]))
    open()

    const link = await screen.findByRole('link', { name: 'Register instructor' })

    expect(link).toHaveProperty('pathname', '/instructors/new')
  })

  it('says when there are no instructors and offers to register one', async () => {
    serveInstructors(() => page([]))
    open()

    const message = await screen.findByText('No instructors yet.')

    expect(
      within(message.parentElement!).getByRole('link', { name: 'Register instructor' }),
    ).toHaveProperty('pathname', '/instructors/new')
  })
})
