import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter, useParams } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as NewCoursePage } from './new-course-page'

const courseId = '00000000-0000-0000-0000-000000000009'
const created = () => HttpResponse.json({ id: courseId }, { status: 201 })

/** Serves course creation from `respond` and records each body sent. */
function serveCreation(respond: () => Response | Promise<Response> = created) {
  const bodies: unknown[] = []
  server.use(
    http.post('*/api/v1/courses', async ({ request }) => {
      bodies.push(await request.json())
      return respond()
    }),
  )
  return bodies
}

function CoursePage() {
  return <h1>Course {useParams().id}</h1>
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/courses', Component: () => <h1>Courses</h1> },
      { path: '/courses/new', Component: NewCoursePage },
      { path: '/courses/:id', Component: CoursePage },
    ],
    { initialEntries: ['/courses/new'] },
  )
  const client = new QueryClient()
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, invalidate, user: userEvent.setup() }
}

type User = ReturnType<typeof userEvent.setup>

const field = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: false })
const createButton = () => screen.getByRole('button', { name: 'Create course' })

async function fillRequired(user: User, price = '650.00') {
  await user.type(field('Title'), 'Standard manual')
  await user.type(field('Duration in hours'), '20')
  await user.type(field('Price'), price)
}

describe('new course page', () => {
  it('creates the course, refreshes the lists and opens it', async () => {
    const bodies = serveCreation()
    const { invalidate, user } = open()

    await fillRequired(user)
    await user.type(field('Description'), 'City driving.')
    await user.selectOptions(field('Course type'), 'Practical')
    await user.click(createButton())

    expect(await screen.findByRole('heading', { name: `Course ${courseId}` })).toBeTruthy()
    expect(await screen.findByText('Course created.')).toBeTruthy()
    expect(bodies).toEqual([
      {
        title: 'Standard manual',
        description: 'City driving.',
        courseType: 'PRACTICAL',
        durationHours: 20,
        price: 650,
      },
    ])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['courses'] })
  })

  it('accepts a price of 0 and sends Theory when the type is left alone', async () => {
    const bodies = serveCreation()
    const { user } = open()

    await fillRequired(user, '0')
    await user.click(createButton())

    expect(await screen.findByRole('heading', { name: `Course ${courseId}` })).toBeTruthy()
    expect(bodies).toEqual([expect.objectContaining({ price: 0, courseType: 'THEORY' })])
  })

  it('shows field errors, focuses the first one and sends nothing', async () => {
    const bodies = serveCreation()
    const { user } = open()

    await user.type(field('Duration in hours'), '20')
    await user.type(field('Price'), '-5')
    await user.click(createButton())

    expect(await screen.findByText('Enter a title.')).toBeTruthy()
    expect(screen.getByText('The price cannot be negative.')).toBeTruthy()
    expect(document.activeElement).toBe(field('Title'))
    expect(field('Price').getAttribute('aria-invalid')).toBe('true')
    expect(bodies).toEqual([])
  })

  it.each([
    [422, 'urn:dpp:invalid-course', 'The course was not accepted. Check the values and try again.'],
    [400, undefined, 'Something went wrong. Try again.'],
    [403, undefined, 'You do not have access to this.'],
    [500, undefined, 'The course was not saved. Check your connection and try again.'],
  ])('keeps the values after a %i and says so', async (status, type, message) => {
    serveCreation(() =>
      HttpResponse.json({ status, type, detail: `secret ${courseId}` }, { status }),
    )
    const { router, user } = open()

    await fillRequired(user)
    await user.click(createButton())

    expect((await screen.findByRole('alert')).textContent).toBe(message)
    expect(screen.queryByText(/secret/)).toBeNull()
    expect(field('Title').value).toBe('Standard manual')
    expect(field('Price').value).toBe('650.00')
    expect(router.state.location.pathname).toBe('/courses/new')
  })

  it('fails at once when offline, without queueing the write', async () => {
    serveCreation(() => HttpResponse.error())
    const { user } = open()
    await fillRequired(user)

    onlineManager.setOnline(false)
    try {
      await user.click(createButton())

      expect((await screen.findByRole('alert')).textContent).toContain('was not saved')
    } finally {
      onlineManager.setOnline(true)
    }
  })

  it('ignores a second click while the course is being sent', async () => {
    let answer: (response: Response) => void = () => {}
    const bodies = serveCreation(() => new Promise<Response>((resolve) => (answer = resolve)))
    const { user } = open()
    await fillRequired(user)

    await user.click(createButton())
    await vi.waitFor(() => expect(createButton()).toHaveProperty('disabled', true))
    await user.click(createButton())
    answer(created())

    expect(await screen.findByRole('heading', { name: `Course ${courseId}` })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('creates one course when submitted twice before the button can disable', async () => {
    const bodies = serveCreation()
    const { user } = open()
    await fillRequired(user)

    const form = createButton().closest('form')!
    form.requestSubmit()
    form.requestSubmit()

    expect(await screen.findByRole('heading', { name: `Course ${courseId}` })).toBeTruthy()
    expect(bodies).toHaveLength(1)
  })

  it('can be submitted again after a failed save', async () => {
    let attempts = 0
    const bodies = serveCreation(() =>
      ++attempts === 1 ? new HttpResponse(null, { status: 500 }) : created(),
    )
    const { user } = open()
    await fillRequired(user)

    await user.click(createButton())
    await screen.findByRole('alert')
    await user.click(createButton())

    expect(await screen.findByRole('heading', { name: `Course ${courseId}` })).toBeTruthy()
    expect(bodies).toHaveLength(2)
  })

  it('says a pasted title is too long instead of cutting it', async () => {
    const bodies = serveCreation()
    const { user } = open()
    await fillRequired(user)

    await user.clear(field('Title'))
    await user.paste('a'.repeat(201))
    await user.click(createButton())

    expect(await screen.findByText('Use at most 200 characters.')).toBeTruthy()
    expect(field('Title').value).toHaveLength(201)
    expect(bodies).toEqual([])
  })

  it('returns to the courses list on Cancel', async () => {
    const { router, user } = open()

    await user.click(screen.getByRole('link', { name: 'Cancel' }))

    expect(router.state.location.pathname).toBe('/courses')
  })
})
