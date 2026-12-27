import { onlineManager, QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter, useParams } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { courseDetailQuery } from '../api/queries'
import { Component as EditCoursePage } from './edit-course-page'

const courseId = '00000000-0000-0000-0000-000000000009'
const course = {
  id: courseId,
  title: 'Category B Practical',
  description: 'One-on-one practical driving.',
  courseType: 'PRACTICAL',
  durationHours: 20,
  price: 450,
  active: true,
}

/** Serves the course detail read, one answer per read, the last one repeating. */
function serveCourse(...answers: (typeof course | number)[]) {
  const reads = answers.length ? answers : [course]
  let next = 0
  server.use(
    http.get('*/api/v1/courses/:id', () => {
      const answer = reads[Math.min(next++, reads.length - 1)]!
      return typeof answer === 'number'
        ? HttpResponse.json({ status: answer }, { status: answer })
        : HttpResponse.json(answer)
    }),
  )
}

/** Saves through `respond` and records each body sent. */
function serveUpdate(respond?: (body: object) => Response | Promise<Response>) {
  const bodies: object[] = []
  server.use(
    http.put('*/api/v1/courses/:id', async ({ request }) => {
      const body = (await request.json()) as object
      bodies.push(body)
      return respond ? respond(body) : HttpResponse.json({ ...course, ...body })
    }),
  )
  return bodies
}

/** Stands in for the course page: it shows the detail query the real page reads. */
function CourseRecord() {
  const { id = '' } = useParams()
  const { data } = useQuery(courseDetailQuery(id))
  if (!data) return <h1>Loading course</h1>
  return (
    <>
      <h1>{data.title}</h1>
      <span>{data.active ? 'Active' : 'Inactive'}</span>
    </>
  )
}

function open(cached?: typeof course) {
  const router = createMemoryRouter(
    [
      { path: '/courses', Component: () => <h1>Courses</h1> },
      { path: '/courses/:id', Component: CourseRecord },
      { path: '/courses/:id/edit', Component: EditCoursePage },
    ],
    { initialEntries: [`/courses/${courseId}/edit`] },
  )
  // As in the app, where a read stays fresh for a while.
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: 30_000 } },
  })
  if (cached) client.setQueryData(['courses', 'detail', courseId], cached)
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, client, invalidate, user: userEvent.setup() }
}

type User = ReturnType<typeof userEvent.setup>

const field = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: false })
const prefilled = () => screen.findByDisplayValue('Category B Practical')
const saveButton = () => screen.getByRole('button', { name: 'Save changes' })

async function retype(user: User, label: string, value: string) {
  await user.clear(field(label))
  await user.type(field(label), value)
}

describe('edit course page', () => {
  it('opens prefilled with the current course details', async () => {
    serveCourse()
    open()

    await prefilled()

    expect(screen.getByRole('heading', { level: 1, name: 'Edit course' })).toBeTruthy()
    expect(field('Description').value).toBe('One-on-one practical driving.')
    expect(field('Course type').value).toBe('PRACTICAL')
    expect(field('Duration in hours').value).toBe('20')
    expect(field('Price').value).toBe('450')
  })

  it('reads the course again on opening, however fresh the cached copy', async () => {
    serveCourse({ ...course, title: 'Renamed on the server' })
    open(course)

    await waitFor(() => expect(field('Title').value).toBe('Renamed on the server'))
  })

  it('offers no form from a cached copy when the course cannot be read again', async () => {
    serveCourse(500)
    open(course)

    expect(await screen.findByRole('button', { name: 'Try again' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Save changes' })).toBeNull()
  })

  it('reads the course again each time the screen is opened', async () => {
    serveCourse(course, { ...course, title: 'Second read' })
    const { router } = open(course)
    await prefilled()

    await act(() => router.navigate(`/courses/${courseId}`))
    await screen.findByRole('heading', { name: 'Category B Practical' })
    await act(() => router.navigate(`/courses/${courseId}/edit`))

    await waitFor(() => expect(field('Title').value).toBe('Second read'))
  })

  it('shows that the course is loading', async () => {
    server.use(http.get('*/api/v1/courses/:id', () => new Promise<never>(() => {})))
    open()

    expect(await screen.findByText('Loading course…')).toBeTruthy()
  })

  it('says so when reading the course is not allowed', async () => {
    serveCourse(403)
    open()

    expect(await screen.findByText('You do not have access to this.')).toBeTruthy()
  })

  it('says an unknown course was not found, with a way back', async () => {
    serveCourse(404)
    open()

    expect(await screen.findByRole('heading', { name: 'Course not found' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Back to courses' }).getAttribute('href')).toBe(
      '/courses',
    )
  })

  it('offers to try again when the course does not load', async () => {
    serveCourse(500, course)
    const { user } = open()

    await user.click(await screen.findByRole('button', { name: 'Try again' }))

    expect(await prefilled()).toBeTruthy()
  })

  it('saves every editable field, refreshes courses and returns to the course', async () => {
    // No read succeeds after the first, so only the response can put the new values in the cache.
    serveCourse(course, 500)
    const bodies = serveUpdate()
    const { router, client, invalidate, user } = open()
    await prefilled()

    await retype(user, 'Title', 'Advanced manual')
    await retype(user, 'Description', 'Night driving and parking.')
    await user.selectOptions(field('Course type'), 'COMBO')
    await retype(user, 'Duration in hours', '25')
    await retype(user, 'Price', '650.50')
    await user.click(saveButton())

    expect(await screen.findByRole('heading', { name: 'Advanced manual' })).toBeTruthy()
    expect(await screen.findByText('Course saved.')).toBeTruthy()
    expect(bodies).toEqual([
      {
        title: 'Advanced manual',
        description: 'Night driving and parking.',
        courseType: 'COMBO',
        durationHours: 25,
        price: 650.5,
      },
    ])
    expect(bodies[0]).not.toHaveProperty('active')
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['courses'] })
    expect(router.state.location.pathname).toBe(`/courses/${courseId}`)
    expect(client.getQueryData(['courses', 'detail', courseId])).toMatchObject({
      title: 'Advanced manual',
      active: true,
    })
  })

  it('keeps an inactive course inactive', async () => {
    serveCourse({ ...course, active: false }, 500)
    const bodies = serveUpdate((body) => HttpResponse.json({ ...course, ...body, active: false }))
    const { client, user } = open()
    await prefilled()

    await retype(user, 'Title', 'Retired but corrected')
    await user.click(saveButton())

    expect(await screen.findByText('Inactive')).toBeTruthy()
    expect(bodies[0]).not.toHaveProperty('active')
    expect(client.getQueryData(['courses', 'detail', courseId])).toMatchObject({
      title: 'Retired but corrected',
      active: false,
    })
  })

  it('shows field errors, focuses the first one and sends nothing', async () => {
    serveCourse()
    const bodies = serveUpdate()
    const { router, user } = open()
    await prefilled()

    await user.clear(field('Title'))
    await retype(user, 'Price', '-5')
    await user.click(saveButton())

    expect(await screen.findByText('Enter a title.')).toBeTruthy()
    expect(screen.getByText('The price cannot be negative.')).toBeTruthy()
    expect(document.activeElement).toBe(field('Title'))
    expect(field('Price').getAttribute('aria-invalid')).toBe('true')
    expect(bodies).toEqual([])
    expect(router.state.location.pathname).toBe(`/courses/${courseId}/edit`)
  })

  it.each([
    [422, 'urn:dpp:invalid-course', 'The course was not accepted. Check the values and try again.'],
    [400, undefined, 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, 'The course was not saved. Check your connection and try again.'],
  ])('keeps the values after a %i and says so', async (status, type, message) => {
    serveCourse()
    serveUpdate(() => HttpResponse.json({ status, type, detail: `secret ${courseId}` }, { status }))
    const { router, user } = open()
    await prefilled()

    await retype(user, 'Title', 'Night driving')
    await user.click(saveButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(field('Title').value).toBe('Night driving')
    expect(router.state.location.pathname).toBe(`/courses/${courseId}/edit`)
  })

  it('fails at once when offline, without queueing the write', async () => {
    serveCourse()
    serveUpdate(() => HttpResponse.error())
    const { user } = open()
    await prefilled()

    onlineManager.setOnline(false)
    try {
      await user.click(saveButton())

      expect((await screen.findByRole('alert')).textContent).toContain('was not saved')
    } finally {
      onlineManager.setOnline(true)
    }
  })

  it('ignores a second click while the course is being sent', async () => {
    serveCourse()
    let finish = () => {}
    const held = new Promise<void>((resolve) => (finish = resolve))
    const bodies = serveUpdate(async (body) => {
      await held
      return HttpResponse.json({ ...course, ...body })
    })
    const { user } = open()
    await prefilled()
    await retype(user, 'Title', 'Night driving')

    await user.click(saveButton())
    await waitFor(() => expect(saveButton()).toHaveProperty('disabled', true))
    // Typing now would be lost, because the save already has its values.
    for (const label of ['Title', 'Description', 'Course type', 'Duration in hours', 'Price']) {
      expect(field(label).matches(':disabled')).toBe(true)
    }
    await user.click(saveButton())
    finish()

    expect(await screen.findByRole('heading', { name: 'Night driving' })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('can be submitted again after a failed save', async () => {
    // No read succeeds after the first, so the saved response stays on the course page.
    serveCourse(course, 500)
    let attempts = 0
    const bodies = serveUpdate(() =>
      ++attempts === 1
        ? HttpResponse.json({ status: 500 }, { status: 500 })
        : HttpResponse.json({ ...course, title: 'Night driving' }),
    )
    const { router, user } = open()
    await prefilled()
    await retype(user, 'Title', 'Night driving')

    await user.click(saveButton())
    await screen.findByRole('alert')
    expect(saveButton()).toHaveProperty('disabled', false)
    expect(field('Title').matches(':disabled')).toBe(false)
    await user.click(saveButton())

    expect(await screen.findByRole('heading', { name: 'Night driving' })).toBeTruthy()
    expect(bodies).toHaveLength(2)
    expect(router.state.location.pathname).toBe(`/courses/${courseId}`)
  })

  it('sends one save when submitted twice before the button can disable', async () => {
    serveCourse()
    const bodies = serveUpdate()
    const { user } = open()
    await prefilled()
    await retype(user, 'Title', 'Night driving')

    const form = saveButton().closest('form')!
    form.requestSubmit()
    form.requestSubmit()

    expect(await screen.findByRole('heading', { name: 'Night driving' })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('goes back to the course on cancel', async () => {
    serveCourse()
    const { router, user } = open()
    await prefilled()

    const cancel = screen.getByRole('link', { name: 'Cancel' })
    expect(cancel.getAttribute('href')).toBe(`/courses/${courseId}`)
    await user.click(cancel)

    await waitFor(() => expect(router.state.location.pathname).toBe(`/courses/${courseId}`))
  })
})
