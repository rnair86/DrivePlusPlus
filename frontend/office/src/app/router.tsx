import {
  createBrowserRouter,
  redirect,
  type MiddlewareFunction,
  type RouteObject,
} from 'react-router'
import { session } from '@/shared/api/session'
import { NotFound, RouteError } from './route-states'

const requireAdmin: MiddlewareFunction = async ({ request }) => {
  if (await session.ensure('ADMIN')) return
  const { pathname, search } = new URL(request.url)
  throw redirect(`/sign-in?next=${encodeURIComponent(pathname + search)}`)
}

// The shell and the real Students screen replace this in later tickets.
function Students() {
  return (
    <main className="p-4 md:p-6">
      <h1 className="text-2xl font-semibold">Students</h1>
    </main>
  )
}

export const routes: RouteObject[] = [
  {
    path: '/sign-in',
    lazy: () => import('@/features/auth/ui/sign-in-page'),
    HydrateFallback: () => null,
    ErrorBoundary: RouteError,
  },
  {
    path: '/',
    middleware: [requireAdmin],
    // Middleware runs only for routes that have something to load.
    loader: () => null,
    HydrateFallback: () => null,
    ErrorBoundary: RouteError,
    children: [
      { index: true, loader: () => redirect('/students') },
      { path: 'students', Component: Students },
      { path: '*', Component: NotFound },
    ],
  },
]

export const createRouter = () => createBrowserRouter(routes)
