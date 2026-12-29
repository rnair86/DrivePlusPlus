import { render, screen, waitFor } from '@testing-library/react'
import { http, HttpResponse } from 'msw/http'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { rejected, serveAuth, signedIn, token } from '@/shared/testing/auth'
import { installLocks } from '@/shared/testing/locks'
import { server } from '@/shared/testing/server'

beforeEach(installLocks)

async function open(path: string) {
  vi.resetModules()
  const { routes } = await import('./router')
  const { Providers } = await import('./providers')
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <Providers>
      <RouterProvider router={router} />
    </Providers>,
  )
  return router
}

describe('requireAdmin', () => {
  it('sends a visitor to sign-in and remembers the address', async () => {
    serveAuth('refresh', rejected(401))
    const router = await open('/students?q=ada')

    // The first lazy load of the page compiles it, which can take more than a second.
    const heading = await screen.findByRole('heading', { name: 'Sign in' }, { timeout: 5000 })
    expect(heading).toBeDefined()
    expect(router.state.location.search).toBe('?next=%2Fstudents%3Fq%3Dada')
  })

  it('restores the session with the cookie and opens students from the root', async () => {
    const refreshes = serveAuth('refresh', signedIn(token('u1')))
    const router = await open('/')

    expect(await screen.findByRole('heading', { name: 'Students' })).toBeDefined()
    await waitFor(() => expect(router.state.location.pathname).toBe('/students'))
    expect(refreshes).toHaveLength(1)
  })

  it('refuses a session that is not an admin', async () => {
    serveAuth('refresh', signedIn(token('u2', 'INSTRUCTOR')))
    await open('/students')
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeDefined()
  })

  it('asks for sign-in before showing an unknown address', async () => {
    serveAuth('refresh', rejected(401))
    const router = await open('/nowhere')
    await screen.findByRole('heading', { name: 'Sign in' }, { timeout: 5000 })
    expect(router.state.location.search).toBe('?next=%2Fnowhere')
  })

  it('opens the edit student screen at its address', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    server.use(
      http.get('*/api/v1/students/:id', () =>
        HttpResponse.json({
          userId: '00000000-0000-0000-0000-000000000001',
          email: 'ada@school.test',
          status: 'ACTIVE',
          firstName: 'Ada',
          lastName: 'Lovelace',
          phone: null,
          dateOfBirth: null,
          guardianContact: null,
          licenseStage: 'LEARNER',
        }),
      ),
    )
    await open('/students/00000000-0000-0000-0000-000000000001/edit')

    const save = await screen.findByRole('button', { name: 'Save changes' }, { timeout: 5000 })
    expect(save).toBeDefined()
  })

  it('opens the new course screen, not a course called "new"', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    await open('/courses/new')

    const create = await screen.findByRole('button', { name: 'Create course' }, { timeout: 5000 })
    expect(create).toBeDefined()
  })

  it('opens the edit course screen at its address', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    server.use(
      http.get('*/api/v1/courses/:id', () =>
        HttpResponse.json({
          id: '00000000-0000-0000-0000-000000000002',
          title: 'Beginner Package',
          description: '',
          courseType: 'COMBO',
          durationHours: 30,
          price: 1250,
          active: true,
        }),
      ),
    )
    await open('/courses/00000000-0000-0000-0000-000000000002/edit')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Edit course' }, { timeout: 5000 }),
    ).toBeDefined()
  })

  it('opens the new batch screen for a course', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    server.use(
      http.get('*/api/v1/courses/:id', () =>
        HttpResponse.json({
          id: '00000000-0000-0000-0000-000000000002',
          title: 'Category B Practical',
          description: '',
          courseType: 'PRACTICAL',
          durationHours: 20,
          price: 650,
          active: true,
        }),
      ),
      http.get('*/api/v1/instructors', () =>
        HttpResponse.json({ items: [], page: 0, size: 50, totalElements: 0 }),
      ),
    )
    await open('/courses/00000000-0000-0000-0000-000000000002/batches/new')

    const create = await screen.findByRole('button', { name: 'Create batch' }, { timeout: 5000 })
    expect(create).toBeDefined()
  })

  it('opens the register instructor screen, not an instructor called "new"', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    await open('/instructors/new')

    const submit = await screen.findByRole(
      'button',
      { name: 'Register instructor' },
      { timeout: 5000 },
    )
    expect(submit).toBeDefined()
  })

  it('opens the instructor detail screen at its address', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    server.use(
      http.get('*/api/v1/instructors/:id', () =>
        HttpResponse.json({
          userId: '00000000-0000-0000-0000-000000000001',
          email: 'hannah@school.test',
          status: 'ACTIVE',
          firstName: 'Hannah',
          lastName: 'Lindqvist',
          phone: null,
          licenseCertNumber: null,
          yearsExperience: 3,
          specialties: [],
          vehicleAssigned: null,
        }),
      ),
    )
    await open('/instructors/00000000-0000-0000-0000-000000000001')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Hannah Lindqvist' }, { timeout: 5000 }),
    ).toBeDefined()
  })

  it('opens the edit instructor screen at its address', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    server.use(
      http.get('*/api/v1/instructors/:id', () =>
        HttpResponse.json({
          userId: '00000000-0000-0000-0000-000000000001',
          email: 'hannah@school.test',
          status: 'ACTIVE',
          firstName: 'Hannah',
          lastName: 'Lindqvist',
          phone: null,
          licenseCertNumber: null,
          yearsExperience: 3,
          specialties: [],
          vehicleAssigned: null,
        }),
      ),
    )
    await open('/instructors/00000000-0000-0000-0000-000000000001/edit')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Edit instructor' }, { timeout: 5000 }),
    ).toBeDefined()
  })

  it('shows a not-found block with a way back', async () => {
    serveAuth('refresh', signedIn(token('u1')))
    await open('/nowhere')
    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeDefined()
    expect(screen.getByRole('link', { name: 'Go to students' }).getAttribute('href')).toBe(
      '/students',
    )
  })

  it('explains a page that fails to load, with a way to retry', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.spyOn(console, 'warn').mockImplementation(() => {})
    vi.resetModules()
    const { routes } = await import('./router')
    const failing = routes.map((route) =>
      route.path === '/sign-in'
        ? { ...route, lazy: () => Promise.reject(new Error('chunk not found')) }
        : route,
    )
    render(
      <RouterProvider router={createMemoryRouter(failing, { initialEntries: ['/sign-in'] })} />,
    )

    expect(await screen.findByRole('heading', { name: 'Something went wrong' })).toBeDefined()
    expect(screen.getByRole('button', { name: 'Try again' })).toBeDefined()
    expect(screen.queryByText('chunk not found')).toBeNull()
  })

  it('keeps a failing protected page from showing its error', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.spyOn(console, 'warn').mockImplementation(() => {})
    serveAuth('refresh', signedIn(token('u1')))
    vi.resetModules()
    const { routes } = await import('./router')
    const Broken = () => {
      throw new Error('row 42 is broken')
    }
    const failing = routes.map((route) =>
      route.path === '/'
        ? {
            ...route,
            // Keeps the real inner boundary and swaps only the pages inside it.
            children: route.children!.map((child) => ({
              ...child,
              children: [{ path: 'broken', Component: Broken }],
            })),
          }
        : route,
    ) as typeof routes
    render(<RouterProvider router={createMemoryRouter(failing, { initialEntries: ['/broken'] })} />)

    expect(await screen.findByRole('heading', { name: 'Something went wrong' })).toBeDefined()
    expect(screen.queryByText(/row 42/)).toBeNull()
    expect(screen.getByRole('button', { name: 'Account' })).toBeDefined()
  })
})
