import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as CoursePage } from './course-page'
import { Component as NewBatchPage } from './new-batch-page'

const COURSE = '00000000-0000-0000-0000-000000000002'
const INSTRUCTOR_1 = '00000000-0000-0000-0000-000000000004'
const INSTRUCTOR_2 = '00000000-0000-0000-0000-000000000005'
const BATCH = '00000000-0000-0000-0000-000000000009'

const course = (over = {}) => ({
  id: COURSE,
  title: 'Category B Practical',
  description: 'Behind-the-wheel lessons',
  courseType: 'PRACTICAL',
  durationHours: 20,
  price: 650,
  active: true,
  ...over,
})

const instructor = (over = {}) => ({
  userId: INSTRUCTOR_1,
  email: 'david@school.test',
  status: 'ACTIVE',
  firstName: 'David',
  lastName: 'Miller',
  phone: null,
  licenseCertNumber: null,
  yearsExperience: 5,
  specialties: [],
  vehicleAssigned: null,
  ...over,
})

const manyInstructors = (count: number, status = 'INACTIVE') =>
  Array.from({ length: count }, (_, i) =>
    instructor({
      userId: `00000000-0000-0000-0002-${String(i).padStart(12, '0')}`,
      email: `inst${i}@school.test`,
      firstName: 'Inactive',
      lastName: `User ${i}`,
      status,
    }),
  )

const pageOf = <T,>(items: T[], url: URL) => {
  const number = Number(url.searchParams.get('page'))
  return {
    items: items.slice(number * 50, (number + 1) * 50),
    page: number,
    size: 50,
    totalElements: items.length,
  }
}

function serveData({
  found = course(),
  instructors = [instructor()],
}: {
  found?: ReturnType<typeof course> | number
  instructors?: ReturnType<typeof instructor>[]
} = {}) {
  server.use(
    http.get(`*/api/v1/courses/${COURSE}`, () =>
      typeof found === 'number'
        ? HttpResponse.json({ status: found }, { status: found })
        : HttpResponse.json(found),
    ),
    http.get('*/api/v1/instructors', ({ request }) =>
      HttpResponse.json(pageOf(instructors, new URL(request.url))),
    ),
    http.get('*/api/v1/instructors/:id', ({ params }) => {
      const match = instructors.find((item) => item.userId === params.id)
      return match ? HttpResponse.json(match) : HttpResponse.json({ status: 404 }, { status: 404 })
    }),
  )
}

function serveBatches(
  respond: (body: Record<string, unknown>) => Response | Promise<Response> = (body) =>
    HttpResponse.json(
      {
        id: BATCH,
        ...body,
        status: 'SCHEDULED',
        seatsLeft: body.capacity,
      },
      { status: 201 },
    ),
) {
  const bodies: Record<string, unknown>[] = []
  const stored: Record<string, unknown>[] = []
  server.use(
    http.post('*/api/v1/batches', async ({ request }) => {
      const body = (await request.json()) as Record<string, unknown>
      bodies.push(body)
      const response = await respond(body)
      if (response.status === 201) {
        stored.push({
          id: BATCH,
          ...body,
          status: 'SCHEDULED',
          seatsLeft: body.capacity,
        })
      }
      return response
    }),
    http.get('*/api/v1/batches', ({ request }) =>
      HttpResponse.json(pageOf(stored, new URL(request.url))),
    ),
  )
  return bodies
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/courses', Component: () => <h1>Courses</h1> },
      { path: '/courses/:id', Component: CoursePage },
      { path: '/courses/:id/batches/new', Component: NewBatchPage },
    ],
    { initialEntries: [`/courses/${COURSE}/batches/new`] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { client, router, invalidate, user: userEvent.setup() }
}

type User = ReturnType<typeof userEvent.setup>

const field = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: false })
const createButton = () => screen.getByRole('button', { name: 'Create batch' })

async function fillValid(user: User, instructorName = 'David Miller') {
  const select = await screen.findByLabelText<HTMLSelectElement>('Instructor')
  await user.selectOptions(select, instructorName)
  await user.type(field('Start date'), '2026-07-12')
  await user.type(field('End date'), '2026-08-23')
}

describe('new batch page', () => {
  it('creates the batch, invalidates batches and shows it on the course page with all seats left', async () => {
    serveData()
    const bodies = serveBatches()
    const { invalidate, user } = open()

    expect((await screen.findByLabelText<HTMLInputElement>('Course')).value).toBe(
      'Category B Practical',
    )
    expect(field('Capacity').value).toBe('20')

    await fillValid(user)
    await user.clear(field('Capacity'))
    await user.type(field('Capacity'), '15')
    await user.click(createButton())

    expect(await screen.findByRole('heading', { name: 'Category B Practical' })).toBeTruthy()
    expect(await screen.findByText('Batch created.')).toBeTruthy()
    expect(bodies).toEqual([
      {
        courseId: COURSE,
        instructorId: INSTRUCTOR_1,
        startDate: '2026-07-12',
        endDate: '2026-08-23',
        capacity: 15,
      },
    ])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['batches'] })

    const table = await screen.findByRole('table', { name: 'Batches' })
    const row = within(table).getAllByRole('row')[1]
    await within(row).findByText('David Miller')
    const cells = within(row)
      .getAllByRole('cell')
      .map((cell) => cell.textContent)
    expect(cells).toEqual(['12 Jul 2026', '23 Aug 2026', 'David Miller', '15', '15', 'Scheduled'])
  })

  it('refuses an end date before the start date and sends nothing', async () => {
    serveData()
    const bodies = serveBatches()
    const { user } = open()

    const select = await screen.findByLabelText<HTMLSelectElement>('Instructor')
    await user.selectOptions(select, 'David Miller')
    await user.type(field('Start date'), '2026-07-12')
    await user.type(field('End date'), '2026-07-11')
    await user.click(createButton())

    expect(await screen.findByText('End date must be on or after the start date.')).toBeTruthy()
    expect(field('End date').getAttribute('aria-invalid')).toBe('true')
    expect(bodies).toEqual([])
  })

  it('shows field errors for missing required values and invalid capacity', async () => {
    serveData()
    const bodies = serveBatches()
    const { user } = open()

    await screen.findByLabelText('Instructor')
    await user.clear(field('Capacity'))
    await user.type(field('Capacity'), '0')
    await user.click(createButton())

    expect(await screen.findByText('Choose an instructor.')).toBeTruthy()
    expect(screen.getByText('Enter a start date.')).toBeTruthy()
    expect(screen.getByText('Enter an end date.')).toBeTruthy()
    expect(screen.getByText('Enter a whole number of 1 or more.')).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it('loads an active instructor on page 2 even when page 1 has only inactive instructors', async () => {
    const activeOnPage2 = instructor({
      userId: INSTRUCTOR_2,
      firstName: 'Sarah',
      lastName: 'Jenkins',
      status: 'ACTIVE',
    })
    serveData({ instructors: [...manyInstructors(50, 'INACTIVE'), activeOnPage2] })
    const bodies = serveBatches()
    const { user } = open()

    await screen.findByText('No active instructors on the loaded pages yet.')
    expect(screen.queryByText('No active instructors are available.')).toBeNull()

    await user.click(screen.getByRole('button', { name: 'Show more instructors' }))

    const select = await screen.findByLabelText<HTMLSelectElement>('Instructor')
    await screen.findByRole('option', { name: 'Sarah Jenkins' })
    expect(screen.queryByRole('option', { name: /Inactive User/ })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Show more instructors' })).toBeNull()

    await user.selectOptions(select, 'Sarah Jenkins')
    await user.type(field('Start date'), '2026-07-12')
    await user.type(field('End date'), '2026-07-12')
    await user.click(createButton())

    expect(await screen.findByRole('heading', { name: 'Category B Practical' })).toBeTruthy()
    expect(bodies).toEqual([expect.objectContaining({ instructorId: INSTRUCTOR_2, capacity: 20 })])
  })

  it('says when no active instructors exist after all pages are loaded and disables submit', async () => {
    serveData({ instructors: [instructor({ status: 'INACTIVE' })] })
    const bodies = serveBatches()
    open()

    expect(await screen.findByText('No active instructors are available.')).toBeTruthy()
    expect(createButton()).toHaveProperty('disabled', true)
    expect(bodies).toEqual([])
  })

  it('offers no more instructors when 50 is the full total', async () => {
    serveData({ instructors: manyInstructors(50, 'ACTIVE') })
    open()

    await screen.findByLabelText('Instructor')
    expect(screen.queryByRole('button', { name: 'Show more instructors' })).toBeNull()
  })

  it.each([
    [
      409,
      'urn:dpp:inactive-course',
      'This course is inactive. Activate it before creating a batch.',
    ],
    [422, 'urn:dpp:invalid-batch', 'The batch was not accepted. Check the values and try again.'],
    [404, undefined, 'This course was not found.'],
    [400, undefined, 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, 'The batch was not saved. Check your connection and try again.'],
  ])('keeps the values after a %i and shows the message', async (status, type, message) => {
    serveData()
    serveBatches(() => HttpResponse.json({ status, type, detail: `secret ${COURSE}` }, { status }))
    const { router, user } = open()

    await fillValid(user)
    await user.click(createButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(screen.getByLabelText<HTMLSelectElement>('Instructor').value).toBe(INSTRUCTOR_1)
    expect(field('Start date').value).toBe('2026-07-12')
    expect(field('End date').value).toBe('2026-08-23')
    expect(field('Capacity').value).toBe('20')
    expect(router.state.location.pathname).toBe(`/courses/${COURSE}/batches/new`)
  })

  it('fails at once when offline, without queueing the write', async () => {
    serveData()
    serveBatches(() => HttpResponse.error())
    const { user } = open()

    await fillValid(user)
    onlineManager.setOnline(false)
    try {
      await user.click(createButton())

      expect((await screen.findByRole('alert')).textContent).toContain('was not saved')
    } finally {
      onlineManager.setOnline(true)
    }
  })

  it('ignores a second submit while sending and allows retrying after an error', async () => {
    serveData()
    let answer: (response: Response) => void = () => {}
    let attempts = 0
    const bodies = serveBatches(() => {
      attempts += 1
      if (attempts === 1) {
        return new Promise<Response>((resolve) => {
          answer = resolve
        })
      }
      return HttpResponse.json(
        {
          id: BATCH,
          courseId: COURSE,
          instructorId: INSTRUCTOR_1,
          startDate: '2026-07-12',
          endDate: '2026-08-23',
          capacity: 20,
          status: 'SCHEDULED',
          seatsLeft: 20,
        },
        { status: 201 },
      )
    })
    const { user } = open()

    await fillValid(user)
    await user.click(createButton())
    await vi.waitFor(() => expect(createButton()).toHaveProperty('disabled', true))
    const form = createButton().closest('form')!
    form.requestSubmit()
    answer(new HttpResponse(null, { status: 500 }))

    expect(await screen.findByRole('alert')).toBeTruthy()
    expect(bodies).toHaveLength(1)

    await user.click(createButton())
    expect(await screen.findByRole('heading', { name: 'Category B Practical' })).toBeTruthy()
    expect(bodies).toHaveLength(2)
  })

  it('shows course not found and links back to courses on 404', async () => {
    serveData({ found: 404 })
    const { user } = open()

    await screen.findByRole('heading', { name: 'Course not found' })
    await user.click(screen.getByRole('link', { name: 'Back to courses' }))

    expect(await screen.findByRole('heading', { name: 'Courses' })).toBeTruthy()
  })

  it('returns to the course page on Cancel', async () => {
    serveData()
    serveBatches()
    const { router, user } = open()

    await screen.findByLabelText('Course')
    await user.click(screen.getByRole('link', { name: 'Cancel' }))

    expect(router.state.location.pathname).toBe(`/courses/${COURSE}`)
  })

  it('clears the instructor selection if that instructor becomes inactive on refetch', async () => {
    let list = [
      instructor({
        userId: INSTRUCTOR_1,
        firstName: 'David',
        lastName: 'Miller',
        status: 'ACTIVE',
      }),
      instructor({
        userId: INSTRUCTOR_2,
        firstName: 'Sarah',
        lastName: 'Jenkins',
        status: 'ACTIVE',
      }),
    ]
    server.use(
      http.get(`*/api/v1/courses/${COURSE}`, () => HttpResponse.json(course())),
      http.get('*/api/v1/instructors', ({ request }) =>
        HttpResponse.json(pageOf(list, new URL(request.url))),
      ),
    )
    const bodies = serveBatches()
    const { client, user } = open()

    await fillValid(user, 'David Miller')
    list = [
      instructor({
        userId: INSTRUCTOR_1,
        firstName: 'David',
        lastName: 'Miller',
        status: 'INACTIVE',
      }),
      instructor({
        userId: INSTRUCTOR_2,
        firstName: 'Sarah',
        lastName: 'Jenkins',
        status: 'ACTIVE',
      }),
    ]
    await client.invalidateQueries({ queryKey: ['instructors'] })

    await vi.waitFor(() =>
      expect(screen.getByLabelText<HTMLSelectElement>('Instructor').value).toBe(''),
    )
    await user.click(createButton())

    expect(await screen.findByText('Choose an instructor.')).toBeTruthy()
    expect(bodies).toEqual([])
  })
})
