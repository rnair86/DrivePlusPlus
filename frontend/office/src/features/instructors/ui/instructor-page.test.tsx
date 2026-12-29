import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { JsonBodyType } from 'msw'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { describe, expect, it } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as InstructorPage } from './instructor-page'

const INSTRUCTOR = '00000000-0000-0000-0000-000000000001'
const UNKNOWN = '00000000-0000-0000-0000-000000000999'

const instructor = (over = {}) => ({
  userId: INSTRUCTOR,
  email: 'hannah.lindqvist@driveplusplus.com',
  status: 'ACTIVE',
  firstName: 'Hannah',
  lastName: 'Lindqvist',
  phone: '0412 555 019',
  licenseCertNumber: 'LIC-88421-B',
  yearsExperience: 8,
  specialties: ['Category B', 'Manual', 'Highway'],
  vehicleAssigned: 'Toyota Corolla (ABC-123)',
  ...over,
})

/** Serves one instructor GET. A number answers with that status. */
function serve(id: string, respond: () => JsonBodyType | number) {
  server.use(
    http.get(`*/api/v1/instructors/${id}`, () => {
      const answer = respond()
      return typeof answer === 'number'
        ? HttpResponse.json({ status: answer }, { status: answer })
        : HttpResponse.json(answer)
    }),
  )
}

function open(id = INSTRUCTOR) {
  const router = createMemoryRouter(
    [
      { path: '/instructors', Component: () => <h1>Instructors</h1> },
      { path: '/instructors/:id', Component: InstructorPage },
    ],
    { initialEntries: [`/instructors/${id}`] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { user: userEvent.setup() }
}

/** The value shown beside a field label. */
const field = (label: string) =>
  screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent

describe('instructor page', () => {
  it('shows the name, account status and every detail', async () => {
    serve(INSTRUCTOR, () => instructor())
    open()

    expect(await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' })).toBeDefined()
    expect(screen.getByText('Active')).toBeDefined()
    expect(field('Email')).toBe('hannah.lindqvist@driveplusplus.com')
    expect(field('Phone')).toBe('0412 555 019')
    expect(field('License certificate number')).toBe('LIC-88421-B')
    expect(field('Years of experience')).toBe('8 years')
    expect(field('Specialties')).toBe('Category BManualHighway')
    expect(field('Vehicle assigned')).toBe('Toyota Corolla (ABC-123)')
    expect(document.body.textContent).not.toContain('00000000-')
  })

  it.each([
    { status: 'SUSPENDED', word: 'Suspended' },
    { status: 'ARCHIVED', word: 'Archived' },
  ])('shows the $status account status', async ({ status, word }) => {
    serve(INSTRUCTOR, () => instructor({ status }))
    open()

    expect(await screen.findByText(word)).toBeDefined()
  })

  it('shows a dash for empty optional values and keeps zero years', async () => {
    serve(INSTRUCTOR, () =>
      instructor({
        phone: null,
        licenseCertNumber: null,
        yearsExperience: 0,
        specialties: [],
        vehicleAssigned: null,
      }),
    )
    open()

    expect(await screen.findByRole('heading', { name: 'Hannah Lindqvist' })).toBeDefined()
    expect(field('Phone')).toBe('-')
    expect(field('License certificate number')).toBe('-')
    expect(field('Years of experience')).toBe('0 years')
    expect(field('Specialties')).toBe('-')
    expect(field('Vehicle assigned')).toBe('-')
  })

  it('writes one year in the singular', async () => {
    serve(INSTRUCTOR, () => instructor({ yearsExperience: 1 }))
    open()

    expect(await screen.findByText('1 year')).toBeDefined()
  })

  it('links to the edit instructor screen', async () => {
    serve(INSTRUCTOR, () => instructor())
    open()

    const edit = await screen.findByRole('link', { name: 'Edit' })
    expect(edit.getAttribute('href')).toBe(`/instructors/${INSTRUCTOR}/edit`)
  })

  it('says when the instructor is not found, with a way back', async () => {
    serve(UNKNOWN, () => 404)
    open(UNKNOWN)

    expect(await screen.findByRole('heading', { name: 'Instructor not found' })).toBeDefined()
    expect(screen.getByRole('link', { name: 'Back to instructors' }).getAttribute('href')).toBe(
      '/instructors',
    )
  })

  it('treats an id that is not a UUID as not found', async () => {
    serve('unknown-id', () => 404)
    open('unknown-id')

    expect(await screen.findByRole('heading', { name: 'Instructor not found' })).toBeDefined()
  })

  it('offers a retry when the instructor does not load', async () => {
    let answer: JsonBodyType | number = 500
    serve(INSTRUCTOR, () => answer)
    const { user } = open()

    expect((await screen.findByRole('alert')).textContent).toContain(
      'The instructor was not loaded.',
    )
    answer = instructor()
    await user.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('heading', { name: 'Hannah Lindqvist' })).toBeDefined()
  })

  it('does not report a forbidden instructor as not found', async () => {
    serve(INSTRUCTOR, () => 403)
    open()

    expect((await screen.findByRole('alert')).textContent).toBe('You do not have access to this.')
  })

  it('says it is loading while waiting', async () => {
    server.use(http.get(`*/api/v1/instructors/${INSTRUCTOR}`, () => new Promise<never>(() => {})))
    open()

    expect(await screen.findByText('Loading instructor…')).toBeDefined()
  })
})
