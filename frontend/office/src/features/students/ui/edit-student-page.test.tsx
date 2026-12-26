import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { Toaster } from 'sonner'
import { describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as EditStudentPage } from './edit-student-page'

const userId = '00000000-0000-0000-0000-000000000001'
const student = {
  userId,
  email: 'ada@school.test',
  status: 'ACTIVE',
  firstName: 'Ada',
  lastName: 'Lovelace',
  phone: '555-0001',
  dateOfBirth: '1990-07-12',
  guardianContact: null as string | null,
  licenseStage: 'PROVISIONAL',
}

/** Serves the student, one answer per read, the last one repeating. */
function serveStudent(...answers: (typeof student | number)[]) {
  const reads = answers.length ? answers : [student]
  let next = 0
  server.use(
    http.get('*/api/v1/students/:id', () => {
      const answer = reads[Math.min(next++, reads.length - 1)]!
      return typeof answer === 'number'
        ? HttpResponse.json({ status: answer }, { status: answer })
        : HttpResponse.json(answer)
    }),
  )
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/students', Component: () => <h1>Students</h1> },
      { path: '/students/:id', Component: () => <h1>Record</h1> },
      { path: '/students/:id/edit', Component: EditStudentPage },
    ],
    { initialEntries: [`/students/${userId}/edit`] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
      <Toaster />
    </QueryClientProvider>,
  )
  return { router, client, invalidate, user: userEvent.setup() }
}

const field = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: false })
const prefilled = () => screen.findByDisplayValue('Lovelace')

describe('edit student page', () => {
  it('opens prefilled, with the email read only', async () => {
    serveStudent()
    open()

    await prefilled()

    expect(field('First name').value).toBe('Ada')
    expect(field('Phone').value).toBe('555-0001')
    expect(field('Date of birth').value).toBe('1990-07-12')
    expect(field('Guardian contact').value).toBe('')
    expect(field('License stage').value).toBe('PROVISIONAL')
    expect(field('Email').value).toBe('ada@school.test')
    expect(field('Email').readOnly).toBe(true)
  })

  it('takes newer data into untouched fields and keeps what was typed', async () => {
    serveStudent(student, { ...student, firstName: 'Augusta', phone: '555-0009' })
    const { client, user } = open()
    await prefilled()
    await user.clear(field('Phone'))
    await user.type(field('Phone'), '555-7777')

    await act(() => client.refetchQueries())

    await waitFor(() => expect(field('First name').value).toBe('Augusta'))
    expect(field('Phone').value).toBe('555-7777')
  })

  it('says an unknown student was not found, with a way back', async () => {
    serveStudent(404)
    open()

    expect(await screen.findByRole('heading', { name: 'Student not found' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Back to students' }).getAttribute('href')).toBe(
      '/students',
    )
  })

  it('offers to try again when the student does not load', async () => {
    serveStudent(500, student)
    const { user } = open()

    await user.click(await screen.findByRole('button', { name: 'Try again' }))

    expect(await prefilled()).toBeTruthy()
  })
})
