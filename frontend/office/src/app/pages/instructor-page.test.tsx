import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { toast } from 'sonner'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server } from '@/shared/testing/server'
import { Component as InstructorPage } from './instructor-page'

const INSTRUCTOR = '00000000-0000-0000-0000-000000000001'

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

type AccountStatus = 'ACTIVE' | 'SUSPENDED' | 'ARCHIVED'
const SUSPEND_EXPLANATION =
  'They cannot sign in or renew a session. A token already issued works until it expires.'

/** Serves the instructor with a status that PATCH changes, and records each PATCH. */
function serveStatus(
  initial: AccountStatus,
  answer: (body: { status: AccountStatus }) => Response = () =>
    new HttpResponse(null, { status: 204 }),
) {
  let status = initial
  let reads = 0
  const patched: { url: string; method?: string; body: unknown }[] = []
  server.use(
    http.get(`*/api/v1/instructors/${INSTRUCTOR}`, () => {
      reads += 1
      return HttpResponse.json(instructor({ status }))
    }),
    http.patch('*/api/v1/users/:id/status', async ({ request }) => {
      const body = (await request.json()) as { status: AccountStatus }
      patched.push({ url: new URL(request.url).pathname, method: request.method, body })
      const response = answer(body)
      if (response.ok) status = body.status
      return response
    }),
  )
  return { patched, reads: () => reads }
}

function open() {
  const router = createMemoryRouter(
    [
      { path: '/instructors', Component: () => <h1>Instructors</h1> },
      { path: '/instructors/:id', Component: InstructorPage },
    ],
    { initialEntries: [`/instructors/${INSTRUCTOR}`] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { user: userEvent.setup(), client }
}

const header = () =>
  within(screen.getByRole('heading', { level: 1, name: 'Hannah Lindqvist' }).parentElement!)

describe('instructor page account status', () => {
  afterEach(() => vi.restoreAllMocks())

  it('reactivates a suspended instructor and then offers suspension', async () => {
    const state = serveStatus('SUSPENDED')
    const { user, client } = open()
    const invalidate = vi.spyOn(client, 'invalidateQueries')
    const toasted = vi.spyOn(toast, 'success')

    expect(await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' })).toBeDefined()
    expect(header().getByText('Suspended')).toBeDefined()
    expect(header().queryByRole('button', { name: 'Suspend account' })).toBeNull()
    await user.click(header().getByRole('button', { name: 'Reactivate account' }))

    const dialog = screen.getByRole('dialog', { name: 'Reactivate Hannah Lindqvist?' })
    expect(dialog.textContent).toContain('They can sign in and renew a session again.')
    await user.click(within(dialog).getByRole('button', { name: 'Reactivate account' }))

    await waitFor(() => expect(state.patched).toHaveLength(1))
    expect(state.patched[0]).toEqual({
      url: `/api/v1/users/${INSTRUCTOR}/status`,
      method: 'PATCH',
      body: { status: 'ACTIVE' },
    })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    await waitFor(() => expect(header().getByText('Active')).toBeDefined())
    expect(header().getByRole('button', { name: 'Suspend account' })).toBeDefined()
    expect(header().queryByRole('button', { name: 'Reactivate account' })).toBeNull()
    expect(state.reads()).toBeGreaterThanOrEqual(2)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['instructors'] })
    expect(toasted).toHaveBeenCalledWith('Account reactivated.')
  })

  it('suspends an active instructor and then offers reactivation', async () => {
    const state = serveStatus('ACTIVE')
    const { user } = open()
    const toasted = vi.spyOn(toast, 'success')

    expect(await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' })).toBeDefined()
    expect(header().getByText('Active')).toBeDefined()
    expect(header().queryByRole('button', { name: 'Reactivate account' })).toBeNull()
    await user.click(header().getByRole('button', { name: 'Suspend account' }))

    const dialog = screen.getByRole('dialog', { name: 'Suspend Hannah Lindqvist?' })
    expect(dialog.textContent).toContain(SUSPEND_EXPLANATION)
    await user.click(within(dialog).getByRole('button', { name: 'Suspend account' }))

    await waitFor(() => expect(state.patched).toHaveLength(1))
    expect(state.patched[0]?.body).toEqual({ status: 'SUSPENDED' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    await waitFor(() => expect(header().getByText('Suspended')).toBeDefined())
    expect(header().getByRole('button', { name: 'Reactivate account' })).toBeDefined()
    expect(toasted).toHaveBeenCalledWith('Account suspended.')
  })

  it('shows neither account action for an archived instructor', async () => {
    serveStatus('ARCHIVED')
    open()

    expect(await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' })).toBeDefined()
    expect(header().getByText('Archived')).toBeDefined()
    expect(header().queryByRole('button', { name: 'Suspend account' })).toBeNull()
    expect(header().queryByRole('button', { name: 'Reactivate account' })).toBeNull()
  })

  it('sends nothing when the dialog is dismissed', async () => {
    const state = serveStatus('ACTIVE')
    const { user } = open()
    expect(await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' })).toBeDefined()
    const trigger = header().getByRole('button', { name: 'Suspend account' })

    await user.click(trigger)
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(document.activeElement).toBe(trigger)

    await user.click(trigger)
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(document.activeElement).toBe(trigger)
    expect(state.patched).toHaveLength(0)
    expect(header().getByText('Active')).toBeDefined()
  })

  it('keeps the dialog open with a message when the request fails', async () => {
    const state = serveStatus('SUSPENDED', () =>
      HttpResponse.json({ status: 500 }, { status: 500 }),
    )
    const { user, client } = open()
    const invalidate = vi.spyOn(client, 'invalidateQueries')

    expect(await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' })).toBeDefined()
    await user.click(header().getByRole('button', { name: 'Reactivate account' }))
    const dialog = screen.getByRole('dialog', { name: 'Reactivate Hannah Lindqvist?' })
    await user.click(within(dialog).getByRole('button', { name: 'Reactivate account' }))

    expect((await within(dialog).findByRole('alert')).textContent).toBe(
      'The account was not changed. Check your connection and try again.',
    )
    expect(screen.getByRole('dialog')).toBeDefined()
    expect(state.patched).toHaveLength(1)
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['instructors'] })
    expect(header().getByText('Suspended')).toBeDefined()
    expect(header().getByRole('button', { name: 'Reactivate account' })).toBeDefined()
    expect(header().queryByRole('button', { name: 'Suspend account' })).toBeNull()
  })

  it('disables confirm while the status change is on its way', async () => {
    let release: (response: Response) => void = () => {}
    let calls = 0
    server.use(
      http.get(`*/api/v1/instructors/${INSTRUCTOR}`, () =>
        HttpResponse.json(instructor({ status: 'SUSPENDED' })),
      ),
      http.patch('*/api/v1/users/:id/status', async () => {
        calls += 1
        return new Promise<Response>((resolve) => (release = resolve))
      }),
    )
    const { user } = open()

    expect(await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' })).toBeDefined()
    await user.click(header().getByRole('button', { name: 'Reactivate account' }))
    const dialog = screen.getByRole('dialog', { name: 'Reactivate Hannah Lindqvist?' })
    const confirm = within(dialog).getByRole('button', {
      name: 'Reactivate account',
    }) as HTMLButtonElement
    await user.click(confirm)

    await waitFor(() => expect(confirm.disabled).toBe(true))
    expect(
      (within(dialog).getByRole('button', { name: 'Cancel' }) as HTMLButtonElement).disabled,
    ).toBe(true)
    await user.click(confirm)
    expect(calls).toBe(1)

    release(new HttpResponse(null, { status: 204 }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })
})
