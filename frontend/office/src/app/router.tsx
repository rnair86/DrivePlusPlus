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
    // Loaded after sign-in, so the sign-in page stays small.
    lazy: async () => ({ Component: (await import('./shell')).Shell }),
    HydrateFallback: () => null,
    ErrorBoundary: RouteError,
    children: [
      {
        // A failing page keeps the shell around it.
        ErrorBoundary: RouteError,
        children: [
          { index: true, loader: () => redirect('/students') },
          {
            path: 'students',
            handle: { title: 'Students' },
            lazy: () => import('@/features/students/ui/student-list-page'),
          },
          {
            path: 'students/new',
            handle: { title: 'Register student' },
            lazy: () => import('@/features/students/ui/register-student-page'),
          },
          {
            path: 'students/:id',
            handle: { title: 'Student record' },
            lazy: () => import('./pages/student-record-page'),
          },
          {
            path: 'students/:id/edit',
            handle: { title: 'Edit student' },
            lazy: () => import('@/features/students/ui/edit-student-page'),
          },
          {
            path: 'students/:id/enrol',
            handle: { title: 'Enrol in a course' },
            lazy: () => import('./pages/enrol-student-page'),
          },
          {
            path: 'instructors',
            handle: { title: 'Instructors' },
            lazy: () => import('@/features/instructors/ui/instructor-list-page'),
          },
          {
            path: 'instructors/new',
            handle: { title: 'Register instructor' },
            lazy: () => import('@/features/instructors/ui/register-instructor-page'),
          },
          {
            path: 'instructors/:id',
            handle: { title: 'Instructor detail' },
            lazy: () => import('./pages/instructor-page'),
          },
          {
            path: 'instructors/:id/edit',
            handle: { title: 'Edit instructor' },
            lazy: () => import('@/features/instructors/ui/edit-instructor-page'),
          },
          {
            path: 'courses',
            handle: { title: 'Courses' },
            lazy: () => import('@/features/courses/ui/course-list-page'),
          },
          {
            path: 'courses/new',
            handle: { title: 'New course' },
            lazy: () => import('@/features/courses/ui/new-course-page'),
          },
          {
            path: 'courses/:id',
            handle: { title: 'Course' },
            lazy: () => import('./pages/course-page'),
          },
          {
            path: 'courses/:id/edit',
            handle: { title: 'Edit course' },
            lazy: () => import('@/features/courses/ui/edit-course-page'),
          },
          {
            path: 'courses/:id/batches/new',
            handle: { title: 'New batch' },
            lazy: () => import('./pages/new-batch-page'),
          },
          {
            path: 'batches/:id',
            handle: { title: 'Batch' },
            lazy: () => import('./pages/batch-page'),
          },
          { path: '*', handle: { title: 'Page not found' }, Component: NotFound },
        ],
      },
    ],
  },
]

export const createRouter = () => createBrowserRouter(routes)
