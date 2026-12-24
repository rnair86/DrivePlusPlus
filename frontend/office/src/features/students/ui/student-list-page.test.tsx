import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { describe, expect, it } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as StudentListPage } from './student-list-page'

const student = (n: number, over = {}) => ({
  userId: `00000000-0000-0000-0000-00000000000${n}`,
  email: `student${n}@school.test`,
  status: 'ACTIVE',
  firstName: 'Student',
  lastName: `Number${n}`,
  phone: `555-000${n}`,
  dateOfBirth: null,
  guardianContact: null,
  licenseStage: 'LEARNER',
  ...over,
})

/** Serves the list from `respond` and records each query string asked for. */
function serveStudents(respond: (query: URLSearchParams) => Response | Promise<Response>) {
  const calls: string[] = []
  server.use(
    http.get('*/api/v1/students', ({ request }) => {
      const query = new URL(request.url).searchParams
      calls.push(query.toString())
      return respond(query)
    }),
  )
  return calls
}

const page = (items: unknown[], totalElements = items.length, number = 0) =>
  HttpResponse.json({ items, page: number, size: 20, totalElements })

function open(path = '/students') {
  const router = createMemoryRouter(
    [
      { path: '/students', Component: StudentListPage },
      { path: '/students/new', Component: () => <h1>Register form</h1> },
      { path: '/students/:id', Component: () => <h1>Record</h1> },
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
  return { router, address, user: userEvent.setup() }
}

const rowOf = async (name: string) =>
  (await screen.findByRole('link', { name })).closest<HTMLElement>('tr')!

describe('student list page', () => {
  it('shows each student by name, never by ID', async () => {
    serveStudents(() =>
      page([
        student(1),
        student(2, { phone: null, status: 'SUSPENDED', licenseStage: 'PROVISIONAL' }),
      ]),
    )
    open()

    const second = within(await rowOf('Student Number2'))

    expect(second.getByRole('link').getAttribute('href')).toBe(
      '/students/00000000-0000-0000-0000-000000000002',
    )
    expect(second.getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      'Student Number2',
      'student2@school.test',
      '-',
      'Provisional',
      'Suspended',
    ])
    expect(document.body.textContent).not.toContain('00000000-')
  })

  it('opens the record when the row is clicked', async () => {
    serveStudents(() => page([student(1)]))
    const { address, user } = open()

    await user.click(within(await rowOf('Student Number1')).getByText('student1@school.test'))

    expect(await screen.findByRole('heading', { name: 'Record' })).toBeDefined()
    expect(address()).toBe('/students/00000000-0000-0000-0000-000000000001')
  })

  it('searches by what is typed, from page 1', async () => {
    const calls = serveStudents(() => page([student(1)]))
    const { address, user } = open('/students?page=3')
    const search = await screen.findByRole('searchbox', { name: 'Search by name or email' })

    await user.type(search, 'priya')

    await waitFor(() => expect(address()).toBe('/students?q=priya&page=1'))
    await waitFor(() => expect(calls).toContain('q=priya&page=0&size=20'))
    expect(search).toHaveProperty('value', 'priya')
  })

  it('shows the search from the address and follows it back', async () => {
    serveStudents(() => page([student(1)]))
    const { router } = open('/students?q=ada')
    const search = await screen.findByRole('searchbox')
    expect(search).toHaveProperty('value', 'ada')

    await act(() => router.navigate('/students'))

    expect(search).toHaveProperty('value', '')
  })

  it('counts pages from 1 in the address and from 0 in the API', async () => {
    const calls = serveStudents((query) => {
      const number = Number(query.get('page'))
      return page([student(number + 1)], 95, number)
    })
    const { address, user } = open('/students?q=num')
    await screen.findByText('Showing 1–20 of 95 students')
    const pages = within(screen.getByRole('navigation', { name: 'Pagination' }))
    expect(pages.getByRole('button', { name: 'Previous' })).toHaveProperty('disabled', true)
    expect(pages.getAllByRole('listitem').map((item) => item.textContent)).toEqual([
      'Previous',
      '1',
      '2',
      '3',
      '…',
      '5',
      'Next',
    ])

    // A link must get the variant's border, not the base one that hides it.
    expect(pages.getByRole('link', { name: 'Next' }).className).not.toContain('border-transparent')

    await user.click(pages.getByRole('link', { name: 'Next' }))

    await screen.findByText('Showing 21–40 of 95 students')
    expect(address()).toBe('/students?q=num&page=2')
    expect(calls).toEqual(['q=num&page=0&size=20', 'q=num&page=1&size=20'])
    expect(screen.getByRole('link', { name: 'Page 2' }).getAttribute('aria-current')).toBe('page')
  })

  it('shows skeleton rows only when the answer takes over 300ms', async () => {
    let answer = () => {}
    const held = new Promise<void>((resolve) => (answer = resolve))
    serveStudents(async () => {
      await held
      return page([student(1)])
    })
    const started = performance.now()
    open()

    expect(screen.queryByText('Loading students…')).toBeNull()
    expect(await screen.findByText('Loading students…')).toBeDefined()
    expect(performance.now() - started).toBeGreaterThanOrEqual(290)

    answer()
    await rowOf('Student Number1')
    expect(screen.queryByText('Loading students…')).toBeNull()
  })

  it('offers registration when there are no students', async () => {
    serveStudents(() => page([]))
    open()

    const message = await screen.findByText('No students yet. Register the first one.')

    expect(
      within(message.parentElement!).getByRole('link', { name: 'Register student' }),
    ).toHaveProperty('pathname', '/students/new')
  })

  it('names a search with no match and clears it', async () => {
    serveStudents((query) => page(query.has('q') ? [] : [student(1)]))
    const { address, user } = open('/students?q=zz')
    await screen.findByText('No students match "zz".')

    await user.click(screen.getByRole('button', { name: 'Clear search' }))

    await rowOf('Student Number1')
    expect(address()).toBe('/students?q=&page=1')
    expect(screen.getByRole('searchbox')).toHaveProperty('value', '')
    expect(document.activeElement).toBe(screen.getByRole('searchbox'))
  })

  it('does not claim there are no students while a cleared search loads', async () => {
    serveStudents((query) => (query.has('q') ? page([]) : new Promise<Response>(() => {})))
    const { user } = open('/students?q=zz')
    await screen.findByText('No students match "zz".')

    await user.clear(screen.getByRole('searchbox'))

    expect(await screen.findByText('Loading students…')).toBeDefined()
    expect(screen.queryByText(/No students/)).toBeNull()
  })

  it('leads back to the first page from a page past the end', async () => {
    serveStudents((query) => page([], 3, Number(query.get('page'))))
    open('/students?page=9')

    const link = await screen.findByRole('link', { name: 'Go to the first page' })

    expect(link).toHaveProperty('search', '?q=&page=1')
    expect(screen.queryByText(/No students yet/)).toBeNull()
  })

  it.each([
    [500, 'The students were not loaded. Check your connection and try again.'],
    [403, 'You do not have access to this.'],
  ])('explains a %s and retries', async (status, message) => {
    let fail = true
    const calls = serveStudents(() =>
      fail ? HttpResponse.json({ status }, { status }) : page([student(1)]),
    )
    const { user } = open()
    expect((await screen.findByRole('alert')).textContent).toBe(message)

    fail = false
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    await rowOf('Student Number1')
    expect(calls).toHaveLength(2)
  })

  it('stops at the last page', async () => {
    serveStudents(() => page([student(1)], 95, 4))
    open('/students?page=5')

    await screen.findByText('Showing 81–95 of 95 students')

    const pages = within(screen.getByRole('navigation', { name: 'Pagination' }))
    expect(pages.getByRole('button', { name: 'Next' })).toHaveProperty('disabled', true)
    expect(pages.getByRole('link', { name: 'Previous' })).toHaveProperty('search', '?q=&page=4')
  })

  it('keeps the typed text when a replaced address is behind it', async () => {
    serveStudents(() => page([student(1)]))
    const { router, user } = open()
    const search = await screen.findByRole('searchbox')
    await user.type(search, 'priya')

    await act(() => router.navigate('/students?q=pri&page=1', { replace: true }))

    expect(search).toHaveProperty('value', 'priya')
  })

  it('opens the record once when the name is clicked', async () => {
    serveStudents(() => page([student(1)]))
    const { router, address, user } = open()
    await user.click(await screen.findByRole('link', { name: 'Student Number1' }))
    await screen.findByRole('heading', { name: 'Record' })

    await act(() => router.navigate(-1))

    expect(address()).toBe('/students')
  })

  it('stays on the list while text is selected', async () => {
    serveStudents(() => page([student(1)]))
    const { address } = open()
    const email = within(await rowOf('Student Number1')).getByText('student1@school.test')
    window.getSelection()!.selectAllChildren(email)

    fireEvent.click(email)

    expect(address()).toBe('/students')
    window.getSelection()!.removeAllRanges()
  })

  it.each(['ctrlKey', 'metaKey', 'shiftKey'])('leaves a row click with %s alone', async (key) => {
    serveStudents(() => page([student(1)]))
    const { address } = open()
    const email = within(await rowOf('Student Number1')).getByText('student1@school.test')

    fireEvent.click(email, { [key]: true })

    expect(address()).toBe('/students')
  })

  it.each(['search', 'page change'])(
    'replaces the old rows with the error after a %s',
    async (change) => {
      serveStudents((query) =>
        query.has('q') || query.get('page') !== '0'
          ? HttpResponse.json({ status: 500 }, { status: 500 })
          : page([student(1)], 40),
      )
      const { user } = open()
      await rowOf('Student Number1')

      if (change === 'search') await user.type(screen.getByRole('searchbox'), 'z')
      else await user.click(screen.getByRole('link', { name: 'Next' }))

      expect((await screen.findByRole('alert')).textContent).toContain('not loaded')
      expect(screen.queryByRole('table')).toBeNull()
    },
  )
})
