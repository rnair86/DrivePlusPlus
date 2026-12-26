# Drive Plus Plus: front-end system design

Status: agreed 2026-12-20. Versions and code facts are as of that date (`main` at `e2ed632`).

This is the source of truth for the front end. Visual design is in [DESIGN.md](../design/DESIGN.md), domain words are in [GLOSSARY.md](../../GLOSSARY.md), and the backend is in [driving-school-system-design.md](driving-school-system-design.md).

Contents: [1 Purpose](#1-purpose) · [2 Decisions](#2-decisions-and-options) · [3 Context](#3-system-context) · [4 Layout](#4-repository-and-code-layout) · [5 Libraries](#5-libraries-and-examples) · [6 Screens](#6-routes-screens-and-roles) · [7 Operations](#7-operation-matrix) · [8 Data](#8-data) · [9 Sign-in](#9-sign-in-session-and-security) · [10 Forms and errors](#10-forms-errors-and-states) · [11 Design system](#11-design-system-in-code) · [12 Running](#12-local-setup-testing-ci-and-deployment) · [13 Phases](#13-delivery-phases) · [14 AI implementers](#14-rules-for-ai-implementers)

## 1. Purpose

Drive Plus Plus has seven services and no user interface. This document defines two web apps that use them.

| App | Users | Device | Order |
|---|---|---|---|
| `office` | Office staff (role `ADMIN`) | Desktop first | First |
| `portal` | Students (`STUDENT`) and instructors (`INSTRUCTOR`) | Phone first | After `office` |

Goals:

- Staff do their daily work without calling an API by hand.
- Students and instructors see and manage their own schedule on a phone.
- Light, dark and system modes, themeable, WCAG 2.2 AA.
- Cheap to run: static files, no extra server process with logic.
- Buildable by OpenCode with mostly free models, checked by automated gates.

Non-goals: native mobile apps, offline use, server-side rendering, more than one school or language.

## 2. Decisions and options

### App topology

| Option | Benefits | Drawbacks |
|---|---|---|
| **Two web apps (chosen)** | Admin code never reaches students; desktop and phone layouts stay separate | Two builds, two addresses |
| One app with role areas | One build and sign-in | Two layouts in one codebase; students download admin screens |
| Office web plus React Native | Best phone experience, push notifications | Second toolchain, store releases, different token design |

### Framework

| Option | Benefits | Drawbacks |
|---|---|---|
| **React (chosen)** | Most libraries and examples; strongest choice for free models | We pick router, data and form libraries ourselves; effect mistakes are easy |
| Vue | Official router and state tools | Smaller ecosystem; `shadcn-vue` is a community port |
| Angular | Everything included, dependency injection | Most code per screen; two major releases a year |
| Svelte | Least code, small downloads | Smaller ecosystem; older examples use pre-Svelte 5 syntax |
| SolidJS | Fine-grained updates | Smallest ecosystem; React habits silently break reactivity |

### Components and styling

| Option | Benefits | Drawbacks |
|---|---|---|
| **Tailwind + shadcn/ui (chosen)** | We own the component source; styled from our tokens; accessible primitives | We maintain that code |
| Mantine | Large ready-made set | Our tokens must be mapped into its theme system |
| MUI | Mature, strong data grid | Material look fights the design; some grid features are paid |

### Router, data and forms

| Option | Benefits | Drawbacks |
|---|---|---|
| **React Router + TanStack Query + React Hook Form + Zod (chosen)** | Most examples for models to have learned from | Address filters arrive as text and are parsed by hand |
| TanStack Router in place of React Router | Type-checked addresses and filters | Models more often invent its API or stall on its type errors |
| React Router loaders and actions only | Fewest libraries | We write caching, polling and retry ourselves |

### Backend access

| Option | Benefits | Drawbacks |
|---|---|---|
| **Traefik only (chosen)** | Nothing new to run | The browser combines data and holds the access token |
| Backend-for-frontend | Screen-shaped data, token stays on the server | One more service to build, run and secure |
| Framework server (Next.js) | Acts as that layer | A server process, and backend logic in TypeScript |

Revisit only if a screen needs more calls than is practical, such as a Home dashboard. It does not fix missing data: the gaps in [section 7](#7-operation-matrix) need service changes either way.

### Repository

| Option | Benefits | Drawbacks |
|---|---|---|
| **`frontend/` workspace in this repo (chosen)** | API and screen change in one pull request | CI needs path rules |
| Workspace at the repo root | Usual JavaScript layout | Node files mixed with Gradle files |
| Separate repository | Clean split | Two pull requests per API change; copied API files drift |

### Code organisation

| Option | Benefits | Drawbacks |
|---|---|---|
| **Feature folders with a pure `model/` (chosen)** | One change, one folder; a feature to copy; rules testable without React | Needs lint rules to hold |
| Full Clean Architecture | Same thinking as the services | Mostly pass-through code; hides TanStack Query's strengths |
| By file type | No placement decisions | One change touches many folders |

### API types

| Option | Benefits | Drawbacks |
|---|---|---|
| **Generate types from OpenAPI (chosen)** | A service change breaks the front-end type check | Services need annotations and a schema export |
| Generate types and hooks (Orval) | Less hand-written code | More generated output, less control |
| Hand-written types | No backend work | Drifts silently |

## 3. System context

```
 office.localhost                     portal.localhost
        |                                    |
        +----------------- Traefik :11000 ---+
              |  Host(office)  -> office  (nginx, static files)
              |  Host(portal)  -> portal  (nginx, static files)
              |  /api/v1/...   -> services, on either host
              v
  user 8080 · course 8081 · appointment 8082 · test 8083
  payment 8084 · preferences 8085 · notification 8086
              |
        PostgreSQL · RabbitMQ (events between services)
```

- Each app is served from the same origin as its API calls, so no CORS setup exists or is needed.
- Services verify the JWT and enforce roles themselves. **Hiding a button is not access control**: anything a role must not do has to be refused by the service.
- Several results arrive through events, so they are late: an invoice appears shortly after an enrolment.

## 4. Repository and code layout

```
contracts/openapi/            one OpenAPI file per service, generated
frontend/
  package.json                workspace scripts
  pnpm-workspace.yaml
  AGENTS.md                   rules for AI implementers (section 14)
  office/
    Dockerfile  nginx.conf
    index.html  vite.config.ts  components.json
    src/
      main.tsx
      app/                    router, providers, shell
        pages/                screens that combine several features
      features/
        students/             the reference feature
          model/              plain TypeScript: rules, schemas, their tests
          api/                queries and mutations
          ui/                 screens and components
        enrolment/  invoices/  courses/  auth/
      shared/
        api/                  clients, authFetch, generated types
        ui/                   shadcn components, DataTable, StatusBadge
        lib/                  dates, money, search params
        styles/theme.css
        testing/              test setup and the fake API server
    scripts/gen-api.mjs
    e2e/                      Playwright flows
  portal/                     added in phase 6, same shape
  packages/                   added in phase 6: code both apps really share
```

Import rules, enforced by ESLint `no-restricted-imports`:

| From | May import | May not import |
|---|---|---|
| `features/*/model` | `zod`, other `model` files in the same feature, `shared/lib` | React, TanStack, React Router, `api`, `ui` |
| `features/*/api` | own `model`, `shared/api`, TanStack Query | `ui`, other features |
| `features/*/ui` | own `model` and `api`, `shared` | other features |
| `app` | any feature, `shared` | nothing restricted |
| `shared` | `shared` only | `features`, `app` |

Inside a feature use relative imports; `@/features/...` is banned inside `features/`. A screen that needs several features (the student record) lives in `app/pages/` and composes them.

A feature with no real rules has no `model/`. Do not add repository interfaces, use-case classes or mappers.

## 5. Libraries and examples

### Versions

| Package | Version | Note |
|---|---|---|
| Bun | 1.4.5 | The JavaScript runtime for every script |
| Node | 26 LTS (at least 22.22.2) | Fallback only: Playwright, and any tool that fails under Bun |
| pnpm | 12.x | Installs and manages the workspace |
| `typescript` | **5.9.3** | Pinned on purpose: `openapi-typescript` accepts only 5.x, `typescript-eslint` below 6.1 |
| `react`, `react-dom` | 19.3.1 | |
| `vite`, `@vitejs/plugin-react` | 8.4.4, 6.3.1 | |
| `react-router` | 8.5.5 | `react-router-dom` no longer exists |
| `@tanstack/react-query` | 5.108.9 | |
| `@tanstack/react-table` | 9.3.3 | Version 9 API differs from 8 |
| `react-hook-form`, `@hookform/resolvers` | 7.94.0, 7.0.24 | |
| `zod` | 4.6.7 | |
| `tailwindcss`, `@tailwindcss/vite` | 4.3.5 | Configured in CSS; there is no `tailwind.config.js` |
| `shadcn` (CLI) | 4.24.1 | Choose the Radix base |
| `lucide-react`, `sonner` | 1.94.0, 2.0.8 | Icons, toasts |
| `@fontsource/ibm-plex-sans`, `@fontsource/jetbrains-mono` | 5.3.1 | Fonts served by the app |
| `date-fns`, `@date-fns/tz` | 4.4.0, 1.5.0 | School time zone conversion |
| `openapi-typescript`, `openapi-fetch` | 7.13.0, 0.17.0 | |
| `vitest`, `jsdom` | 5.1.2, 31.3.0 | |
| `@testing-library/react`, `user-event` | 16.3.3, 14.6.15 | |
| `msw` | 3.0.13 | Handlers import from `msw/http` |
| `@playwright/test`, `@axe-core/playwright` | 1.66.1, 4.14.1 | |
| `eslint`, `typescript-eslint` | 10.17.0, 8.76.0 | |
| `prettier` | 3.10.3 | |

Commit `pnpm-lock.yaml`. Upgrade versions in their own pull request.

The examples below follow each library's current documentation. Phase 0 compiled the client and test setup; the router, query, form and table examples are compiled by the tickets that first use them.

### Router (`app/router.tsx`)

```tsx
import { createBrowserRouter, redirect } from 'react-router'
import { RouterProvider } from 'react-router/dom'

async function requireAdmin({ request }: { request: Request }) {
  if (await session.ensure('ADMIN')) return
  const url = new URL(request.url)
  throw redirect(`/sign-in?next=${encodeURIComponent(url.pathname + url.search)}`)
}

export const router = createBrowserRouter([
  { path: '/sign-in', lazy: () => import('../features/auth/ui/sign-in-page') },
  {
    path: '/',
    middleware: [requireAdmin],
    Component: Shell,
    children: [
      { index: true, loader: () => redirect('/students') },
      { path: 'students', lazy: () => import('../features/students/ui/student-list-page') },
    ],
  },
])
```

A lazy page module exports `Component`. Loaders are used only for redirects; data comes from TanStack Query.

### Filters in the address (`shared/lib/search.ts`)

```ts
import { z } from 'zod'

export function parseSearch<T extends z.ZodType>(schema: T, params: URLSearchParams): z.output<T> {
  return schema.parse(Object.fromEntries(params))
}

export const studentListSearch = z.object({
  q: z.string().catch(''),
  page: z.coerce.number().int().min(1).max(100_000).catch(1),
})
```

The address counts pages from 1; the API counts from 0.

### Query (`features/students/api/queries.ts`)

```ts
import { keepPreviousData, queryOptions } from '@tanstack/react-query'

export const studentListQuery = (search: { q: string; page: number }) =>
  queryOptions({
    queryKey: ['students', 'list', search],
    queryFn: async ({ signal }) =>
      unwrap(
        await userApi.GET('/api/v1/students', {
          params: { query: { q: search.q || undefined, page: search.page - 1, size: 20 } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  })
```

`unwrap` returns `data` or throws an `ApiError` with `status` and `ProblemDetail`.

### API client (`shared/api/clients.ts`)

```ts
import createClient from 'openapi-fetch'
import { authFetch } from './auth-fetch'
import type { paths as UserPaths } from './generated/user'

export const userApi = createClient<UserPaths>({
  baseUrl: window.location.origin,
  fetch: authFetch,
})
```

One client per service the app calls, all sharing `authFetch` ([section 9](#9-sign-in-session-and-security)).

### Rules and schema (`features/students/model/register.ts`)

```ts
import { z } from 'zod'

export function isMinor(dateOfBirth: string, today: string): boolean {
  if (!dateOfBirth) return false
  const year = Number(today.slice(0, 4)) - 18
  return dateOfBirth > `${year}${today.slice(4)}`
}

export const registerStudentSchema = (today: string) =>
  z
    .object({
      email: z.email('Enter a valid email address.'),
      password: z.string().min(8, 'Use at least 8 characters.'),
      firstName: z.string().trim().min(1, 'Enter a first name.'),
      lastName: z.string().trim().min(1, 'Enter a last name.'),
      phone: z.string(),
      dateOfBirth: z.string(),
      guardianContact: z.string(),
    })
    .refine((v) => !isMinor(v.dateOfBirth, today) || v.guardianContact.trim() !== '', {
      path: ['guardianContact'],
      message: 'Enter a guardian contact. Students under 18 need one.',
      // Object rules are skipped while any field is invalid; this one must show on blur.
      when: () => true,
    })
```

Send empty optional strings as `null`.

### Table (`shared/ui/data-table.tsx`)

```tsx
import { createColumnHelper, tableFeatures, useTable } from '@tanstack/react-table'

const features = tableFeatures({})
const column = createColumnHelper<typeof features, StudentRow>()
const columns = column.columns([column.accessor('lastName', { header: 'Last name' })])

const table = useTable({ features, columns, data: rows })

table.getRowModel().rows.map((row) => (
  <tr key={row.id}>
    {row.getAllCells().map((cell) => (
      <td key={cell.id}>
        <table.FlexRender cell={cell} />
      </td>
    ))}
  </tr>
))
```

Paging comes from the address and the server's `PageResult`, not from table state. Do not copy `useReactTable` or `getCoreRowModel` examples.

### Test with a fake API

```ts
import { http, HttpResponse } from 'msw/http'
import { setupServer } from 'msw/node'

const server = setupServer(
  http.get('*/api/v1/students', () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0 })),
)
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())
```

## 6. Routes, screens and roles

### `office`

Every screen is drawn in Stitch project `1815840104523953256`. A screen's resource name is `projects/1815840104523953256/screens/<id>`; fetch it with the Stitch `get_screen` tool. If that returns no image, open the screen in Stitch. Where a mockup differs from `DESIGN.md`, the matrix in [section 7](#7-operation-matrix) or an enum in the code, those win: mockups show layout, and their names, values and statuses are samples.

Long forms are pages. Short actions on a record are dialogs, which have no route of their own. "Reuses" means the layout was not drawn separately.

#### Phase 0

| Screen | Route or place | Stitch screen ID |
|---|---|---|
| Sign in | `/sign-in` | `node_6678277006be46a4b4b526eca80da4f7` |

#### Phase 1

| Screen | Route or place | Stitch screen ID |
|---|---|---|
| Students list and search | `/students` | `node_c692f1907068418d8437d9d73c9704cd` |
| Students list, dark mode | `/students` | `node_08644d13e58d493d9c47ec6e280fb966` |
| Register student | `/students/new` | `node_966e8b9c6ef343c6a108e590661337df` |
| Enrol in a course | `/students/:id/enrol` | `node_8a31620ebb234bf0bae475a080a7eee6` |
| Student record: profile, classes, appointments, tests, invoices | `/students/:id` | `node_52eca5d1555a4585b014ec71a94e11fd` |
| Record payment | dialog on the student record | `node_328689f380f04d77aae7eae3d91a535a` |

#### Phase 2

| Screen | Route or place | Stitch screen ID |
|---|---|---|
| Courses list | `/courses` | `node_f4e989ae82aa46e1804a9f917ae3f2d5` |
| Course detail and its batches | `/courses/:id` | `node_005cfd5f577943ccb00ac667ab325a10` |
| New course | `/courses/new` | `node_c53aad7a06fc4acdb155c083a5d9a35d` |
| Edit course | `/courses/:id/edit` | reuses New course |
| New batch | `/courses/:id/batches/new` | `node_3b85036ebc284995996b804d79165314` |
| Batch and sessions | `/batches/:id` | `node_f47edd295655490e9e15aee29cde6e6f` |
| Add session | dialog on the batch | `node_96154d737701406c82d62e5a6c300e91` |
| Move or cancel a session | dialogs on the batch | reuse Add session and Suspend account |
| Instructors list | `/instructors` | `node_f1147da2e58c41749d54ce5356f50ed1` |
| Instructor detail | `/instructors/:id` | `node_6dc40e6d99294f77895307543b590e84` |
| Register instructor | `/instructors/new` | `node_e9013178a27f40b28f714a5ddfa13310` |
| Edit instructor | `/instructors/:id/edit` | reuses Register instructor |
| Edit student | `/students/:id/edit` | `node_19104cfbf9a54f6abbc1b0752b47d1b0` |
| Suspend or reactivate an account | dialog on the student record and instructor detail | `node_dd11f860d4364d76be8408e3a968e164` |

#### Phase 3

| Screen | Route or place | Stitch screen ID |
|---|---|---|
| Weekly schedule | `/schedule` | `node_58a5494c227645b981e32c67ba51ad29` |
| Book appointment | dialog on the schedule | `node_402a195944b0492ba35c5229e9bf3dfb` |
| Move or cancel an appointment | dialogs on the schedule | reuse Book appointment and Suspend account |
| Instructor availability | `/schedule/availability` | `node_1d3e415917c24bc8acf2b8a4535e9d57` |
| Add or edit a window | dialog on availability | reuses Add session |

#### Phase 4

| Screen | Route or place | Stitch screen ID |
|---|---|---|
| Tests list | `/tests` | `node_18063793d8fc4de389345a0af05a3be5` |
| Schedule test | dialog on tests | `node_aadc4a2e42f74b2cb37b3111df42f4d5` |
| Record test result | dialog on tests | `node_4a5ca0902b3e4f92979146908daa3f83` |
| Move or cancel a test | dialogs on tests | reuse Schedule test and Suspend account |
| Invoices list | `/payments` | `node_ce54be28565a47619170c89d77c85460` |
| Invoice detail and payments | `/payments/:id` | `node_dcac39c5345d4c4aa9a7f9276a881078` |
| New invoice | dialog on payments | `node_4402dc0fc5cd41ab9f2b90668e0a34b5` |
| Cancel invoice | dialog on invoice detail | reuses Suspend account |

#### Phase 5

| Screen | Route or place | Stitch screen ID |
|---|---|---|
| Home, replaces the redirect to students | `/` | `node_7ad1a8d7866747bdb3163746cf1a234e` |
| Message history | `/messages` | `node_93d101b114324fb6925100ef6a5cc489` |
| Message templates | `/messages/templates` | `node_ad9c5a5e3bc844d0beb58b589a517724` |
| Own notification preferences, from the account menu | `/settings/notifications` | `node_14dca85237d24f0fbe95eb2ed1ceafc8` |

Navigation items are hidden until their phase ships.

### `portal`

| Route | Student | Instructor | Phase |
|---|---|---|---|
| `/sign-in`, `/set-password` | yes | yes | 6 |
| `/` | Next appointment and test | Today's appointments | 6, 7 |
| `/schedule` | Own appointments; book, move, cancel | Own appointments; mark complete; availability | 6, 7 |
| `/courses` | Own enrolments and sessions | | 6 |
| `/tests` | Own tests and results | Assigned tests; record result | 6, 7 |
| `/invoices` | Own invoices, read only | | 6 |
| `/students` | | Own students' names | 7 |
| `/settings` | Profile and notification preferences | Same | 6, 7 |

Bottom navigation with at most five items, comfortable density, 44px targets.

### What each role may do

| Action | Office staff | Student | Instructor |
|---|---|---|---|
| Register people, manage courses, batches, sessions | yes | no | no |
| Enrol and withdraw | yes | no | no |
| Book, move, cancel an appointment | yes | own | no |
| Mark an appointment complete | yes | no | own |
| Set availability | yes | no | own |
| Schedule, move, cancel a test | yes | no | no |
| Record a test result | yes | no | assigned |
| Record a payment, cancel an invoice | yes | no | no |
| See invoices | all | own | no |
| Change notification preferences | own | own | own |

## 7. Operation matrix

`Status`: **Exists** works today, **Change** exists but must change, **New** must be built. "Own" means the service checks the token subject. Every `/api/v1` path below except login, refresh and logout needs a signed-in user.

### Sign-in and people

| Method | Path | Roles and ownership | Input | Returns | Phase | Status |
|---|---|---|---|---|---|---|
| POST | `/api/v1/auth/login` | public | `email, password` | `{token}`; 422 on bad credentials | 0 | Change: set refresh cookie (DPP-62) |
| POST | `/api/v1/auth/refresh` | public, cookie | `X-DPP-CSRF: 1` | `{token}`; 401 | 0 | New (DPP-62) |
| POST | `/api/v1/auth/logout` | public, cookie | `X-DPP-CSRF: 1` | 204 | 0 | New (DPP-62) |
| GET | `/api/v1/students` | ADMIN | `q, page, size` | `PageResult` | 1 | Change: add email and status; search email and full name; stable order; return a response type |
| POST | `/api/v1/students` | ADMIN | `email, password, firstName, lastName, phone?, dateOfBirth?, guardianContact?` | 201 student; 409 email taken; 422 guardian | 1 | Exists |
| GET | `/api/v1/students/{id}` | ADMIN; STUDENT own | | student | 1 | Change: fill email; add status, phone, birth date, guardian |
| PUT | `/api/v1/students/{id}` | ADMIN; STUDENT own | `firstName, lastName, phone?, guardianContact?, dateOfBirth?, licenseStage?` | student; 403 non-ADMIN change of birth date or license stage; 422 guardian | 2 | Exists |
| PATCH | `/api/v1/users/{id}/status` | ADMIN | `status` | 204 | 2 | Exists |
| GET | `/api/v1/instructors` | ADMIN | `q, page, size` | `PageResult` | 1 | Exists |
| POST | `/api/v1/instructors` | ADMIN | `email, password, firstName, lastName, phone?, licenseCertNumber?, yearsExperience, specialties, vehicleAssigned?` | 201 instructor | 2 | Exists |
| GET | `/api/v1/instructors/{id}` | ADMIN; INSTRUCTOR own | | `userId, firstName, lastName, specialties` | 1 | Change: add email, status, phone, license, experience, vehicle |
| PUT | `/api/v1/instructors/{id}` | ADMIN; INSTRUCTOR own | `firstName, lastName, phone?, specialties, vehicleAssigned?, licenseCertNumber?, yearsExperience?` | instructor | 2 | Exists; only ADMIN may change license and experience |

### Courses and enrolment

| Method | Path | Roles and ownership | Input | Returns | Phase | Status |
|---|---|---|---|---|---|---|
| GET | `/api/v1/courses` | any signed in | `activeOnly, type, page, size` | `PageResult` | 1 | Exists |
| GET | `/api/v1/courses/{id}` | any signed in | | course | 1 | Exists |
| POST | `/api/v1/courses` | ADMIN | `title, description, courseType, durationHours, price` | 201 course | 2 | Exists |
| PUT | `/api/v1/courses/{id}` | ADMIN | same as create | course, `active` unchanged | 2 | Exists |
| PATCH | `/api/v1/courses/{id}/status` | ADMIN | `active` | course | 2 | Exists |
| GET | `/api/v1/batches` | any signed in | `courseId, instructorId, status, page, size` | `PageResult` of batches with `seatsLeft` | 1 | Exists |
| GET | `/api/v1/batches/{id}` | any signed in | | batch with `seatsLeft` | 1 | Exists |
| POST | `/api/v1/batches` | ADMIN | `courseId, instructorId, startDate, endDate, capacity` | 201 batch | 2 | Exists |
| GET | `/api/v1/batches/{id}/sessions` | any signed in | | array | 2 | Exists |
| POST | `/api/v1/batches/{id}/sessions` | ADMIN | `sessionDate, startTime, endTime, location?` | 201 session | 2 | Exists |
| PUT | `/api/v1/batches/{id}/sessions/{sessionId}` | ADMIN | `sessionDate, startTime, endTime` | session | 2 | Exists |
| DELETE | `/api/v1/batches/{id}/sessions/{sessionId}` | ADMIN | | 204 | 2 | Exists |
| GET | `/api/v1/enrollments` | ADMIN; STUDENT own | `studentId` (required) | array | 1 | Exists |
| POST | `/api/v1/enrollments` | ADMIN | `studentId, batchId` | 201; 409 full, duplicate, inactive or not scheduled | 1 | Exists |
| DELETE | `/api/v1/enrollments/{id}` | ADMIN | | 204 | 2 | Exists |

No endpoint changes a batch's status or marks an enrolment completed. Phase 2 shows status read only and offers no batch edit or cancel.

### Appointments and tests

| Method | Path | Roles and ownership | Input | Returns | Phase | Status |
|---|---|---|---|---|---|---|
| GET | `/api/v1/appointments` | ADMIN; STUDENT and INSTRUCTOR own | `studentId, instructorId, from, to` | array | 1 | Exists |
| POST | `/api/v1/appointments` | ADMIN; STUDENT own | `studentId, instructorId, startAt, endAt, pickupLocation?` | 201; 409 unavailable or booked | 3 | Exists |
| PUT | `/api/v1/appointments/{id}` | ADMIN; STUDENT own | `startAt, endAt` | appointment | 3 | Exists |
| DELETE | `/api/v1/appointments/{id}` | ADMIN; STUDENT own | | 204 | 3 | Exists |
| POST | `/api/v1/appointments/{id}/complete` | ADMIN; INSTRUCTOR own | | 204; 409 before the end time | 3 | Exists |
| GET | `/api/v1/availability` | any signed in | `instructorId` (required) | weekly windows | 3 | Exists |
| POST | `/api/v1/availability` | ADMIN; INSTRUCTOR own | `instructorId, dayOfWeek, startTime, endTime` | 201 window | 3 | Exists |
| PUT | `/api/v1/availability/{id}` | ADMIN; INSTRUCTOR own | times | window | 3 | New |
| DELETE | `/api/v1/availability/{id}` | ADMIN; INSTRUCTOR own | | 204 | 3 | New |
| GET | `/api/v1/availability/slots` | any signed in | `instructorId, from, to` | free times only, no other students | 6 | New |
| GET | `/api/v1/tests` | ADMIN; STUDENT own | `studentId` (required today) | array; `PageResult` from phase 4 | 1 | Exists |
| GET | `/api/v1/tests` | ADMIN all; INSTRUCTOR assigned | `from, to, status` | `PageResult` | 4, 7 | Change: optional `studentId`, instructor scope |
| POST | `/api/v1/tests` | ADMIN | `studentId, testType, scheduledAt, location?, examinerOrInstructorId?` | 201 test | 4 | Exists |
| PUT | `/api/v1/tests/{id}` | ADMIN | `scheduledAt` | test | 4 | Exists |
| DELETE | `/api/v1/tests/{id}` | ADMIN | | 204 | 4 | Exists |
| POST | `/api/v1/tests/{id}/result` | ADMIN; INSTRUCTOR assigned | `result` (PASS or FAIL), `notes?` | 204 | 4 | Exists |

### Billing and messages

| Method | Path | Roles and ownership | Input | Returns | Phase | Status |
|---|---|---|---|---|---|---|
| GET | `/api/v1/invoices` | ADMIN; STUDENT own | `studentId` (required today) | array | 1 | Exists with amount paid and balance (array; `PageResult` from phase 4) |
| GET | `/api/v1/invoices` | ADMIN | `status, page, size` | `PageResult` | 4 | Change: optional `studentId` |
| GET | `/api/v1/invoices/{id}` | ADMIN | | invoice with amount paid and balance | 4 | New |
| POST | `/api/v1/invoices/{id}/payments` | ADMIN | `amount, method` (20 characters), optional `Idempotency-Key` header | 201; 409 paid, cancelled or key reused; 422 overpayment | 1 | Exists |
| GET | `/api/v1/invoices/{id}/payments` | ADMIN; STUDENT own | | array | 4 | New |
| POST | `/api/v1/invoices` | ADMIN | `studentId, enrollmentId?, amount, dueDate` | 201 invoice | 4 | Exists |
| DELETE | `/api/v1/invoices/{id}` | ADMIN | | 204; 409 has payments | 4 | Exists |
| GET | `/api/v1/notifications` | ADMIN all; others own | `userId, eventType, from, to` | array | 5 | Exists |
| GET | `/api/v1/users` | ADMIN | `ids` | id, name and role of each | 5 | New |
| GET | `/api/v1/templates` | ADMIN | | array | 5 | Exists |
| PUT | `/api/v1/templates` | ADMIN | `eventType, channel, subjectTemplate?, bodyTemplate` | template | 5 | Exists |
| GET | `/api/v1/users/{userId}/preferences` | own only, staff included | | array | 5 | Exists |
| PUT | `/api/v1/users/{userId}/preferences` | own only | `preferences[]` | array | 5 | Exists |
| PUT | `/api/v1/users/{userId}/preferences/{eventType}/{channel}` | own only | `enabled` | preference | 5 | Exists |

### Portal additions

| Method | Path | Roles and ownership | Input | Returns | Phase | Status |
|---|---|---|---|---|---|---|
| GET | `/api/v1/instructors/directory` | any signed in | | ids and names only | 6 | New |
| GET | `/api/v1/students/directory` | INSTRUCTOR, own students | | ids and names only | 7 | New |
| POST | `/api/v1/auth/password-reset` | public | `email` | 202 always | 6 | New |
| POST | `/api/v1/auth/password` | public, one-time token | `token, password` | 204 | 6 | New |

user-service requires sign-in for every `/api/*` path except login. Each new public endpoint needs its own `permit` rule for POST in `application.properties`: refresh and logout in phase 0 (DPP-62), the two password endpoints in phase 6.

Paths marked New are proposals; the ticket that builds each one settles the final shape and updates this table. `/internal/recipients` and `/api/v1/preferences/snapshot` are not routed by Traefik and no app calls them.

## 8. Data

**Types.** Each service writes `contracts/openapi/<service>.json` during its build (`quarkus.smallrye-openapi.store-schema-directory` and `store-schema-file-name`; confirm the relative path on the first service). `pnpm gen:api` turns them into `shared/api/generated/<service>.ts`. Both are committed; never edit generated files.

Before types are complete, the services must:

- annotate every method that returns a bare `Response` with its response type;
- return response classes instead of domain objects from student search and instructor list;
- mark non-null fields as required, and declare enums and `ProblemDetail`.

Until student search returns a response class, check the real JSON before relying on field names such as `userId`.

**One shape per endpoint.** In phase 4, `GET /tests` and `GET /invoices` change to `PageResult` both with and without `studentId`; the same ticket updates the student record. Phase 7 reuses that shape.

**Lists** have two shapes. `PageResult {items, page, size, totalElements}` comes from students, instructors, courses and batches. Enrolments, appointments, tests, invoices, sessions, preferences, templates and notifications return plain arrays.

**Query keys** are `[entity, kind, parameters]`: `['students','list',{q,page}]`, `['students','detail',id]`, `['invoices','byStudent',studentId]`.

**After a change**, invalidate:

| Change | Invalidate |
|---|---|
| Register student | `['students']` |
| Enrol or withdraw | `['enrolments','byStudent',id]`, `['batches']`, `['invoices','byStudent',id]` |
| Record payment | `['invoices']` |
| Appointment change | `['appointments']`, `['availability']` |
| Test change | `['tests']` |

**Late results.** After enrolling, the record shows "Invoice is being created" and refetches the student's invoices every 2 seconds until one has the new `enrollmentId`, for at most 30 seconds, then offers a manual refresh. A free course never gets an invoice, but do not decide that from the course price: it can change after enrolment. Wait the same way and, when the time runs out, show "No invoice yet. Free courses have none." with a refresh action.

**Names.** Show names, never IDs. In `office`, fetch each referenced instructor, batch and course by ID through its own query; TanStack Query removes the duplicates. In `portal`, students and instructors are refused each other's profiles, so names come only from the two directory endpoints.

**Defaults:** `staleTime` 30 seconds; no retry for 4xx; one retry for network errors and 5xx on reads; no automatic retry on writes.

**Dates, times and money.**

| Value | Example | Handling |
|---|---|---|
| Date (`startDate`) | `2026-07-12` | Format as a calendar date; never `new Date(value)`, which can shift the day |
| Time (`startTime`) | `09:30:00` | School wall-clock time |
| Instant (`startAt`) | `2026-07-12T13:30:00Z` | Show and enter in the school time zone using `@date-fns/tz` |
| Money (`amount`) | `250.00` | `Intl.NumberFormat`; never add or subtract money in the browser |

The school time zone and currency come from app configuration (`VITE_SCHOOL_TIME_ZONE`, default `America/New_York`, the same as the services' `SCHOOL_TIME_ZONE`; `VITE_CURRENCY`, default `USD`).

## 9. Sign-in, session and security

Built on DPP-62, which defines the server side. Phase 0 cannot finish without it.

| Item | Design |
|---|---|
| Access token | 15-minute JWT, in memory only, sent as a bearer header |
| Refresh token | `dpp_refresh` cookie: `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/v1/auth`, no `Domain`, 12 hours from sign-in |
| Role and user ID | `groups` and `sub` claims, decoded for display and routing only |
| Separation | Each hostname has its own cookie, so office and portal sessions never replace each other |

```ts
export async function authFetch(request: Request): Promise<Response> {
  const retry = request.clone()
  const sentAs = session.current() // { token, userId }
  const response = await send(request, sentAs?.token) // adds the bearer header
  if (response.status !== 401 || !sentAs) return response
  const now = await session.refresh(sentAs.token)
  if (now?.userId === sentAs.userId) return send(retry, now.token)
  resetApp() // queryClient.clear() and reload
  return response
}
```

`session.refresh(stale)` runs inside `navigator.locks.request('dpp-session', ...)`. If the token already differs from `stale`, it returns the current session without calling the server. The cookie can belong to someone else by then (another tab signed in as a different user), so a changed user ID is never retried: the app clears its cache and reloads. Two tabs must never refresh at once: the server treats a replayed token as theft and ends the whole session.

Rules:

- Refresh on page load, and once after a 401. If the server refuses the refresh, show sign-in and keep the address in `next`. On page load, do the same when it cannot answer. After a 401, a network or server failure only fails that request, so a signed-in user keeps their page.
- The token has no email claim: the session knows the email after sign-in, not after a reload.
- Login and logout take the same lock.
- Refresh and logout send `X-DPP-CSRF: 1` and no `Authorization` header, and do not go through `authFetch`.
- After signing in, an app checks the role. On a wrong role it calls logout and says "This account cannot use this app."
- Announce sign-in and sign-out to other tabs with `BroadcastChannel`; on a changed user ID call `queryClient.clear()` and reload.
- Follow `next` only when it resolves to the app's own origin.
- Never store tokens in `localStorage` or `sessionStorage`, and never log them.
- Never render server text as HTML; template previews are plain text.
- nginx sends `Content-Security-Policy: default-src 'self'` (plus the hash of the theme script, inline styles and `data:` images) with `frame-ancestors 'none'`, and `X-Content-Type-Options: nosniff` and `Referrer-Policy: same-origin`.

**Secure cookies on `*.localhost`.** Browsers treat `localhost` as secure over HTTP, but support for `office.localhost` varies. Tested in phase 0 (December 2026): Chrome 160, Edge 159 and Firefox 162 store the cookie on `http://office.localhost:11000` and send it on refresh, so local HTTPS is not needed. Production is always HTTPS.

**Passwords.** In phase 1 staff type a temporary password at registration. It is an ordinary password until changed, so before `portal` opens: add the set-password link (single use, expiring, ends other sessions), and invalidate every student and instructor password set by staff, so those accounts cannot sign in until they use the link. Real email (`NOTIFICATION_EMAIL_PROVIDER=resend`; the default only logs) has been on since phase 5.

## 10. Forms, errors and states

Forms use React Hook Form with `zodResolver`, shadcn field components, `mode: 'onTouched'`. Focus goes to the first error. The submit button shows a spinner and ignores repeat clicks. A failed save keeps what was typed.

The services never fill `errors[]`, so the browser validates each field and a server failure shows one message above the actions.

**Do not show `detail` to users.** Several messages contain raw IDs, such as `Batch at capacity: <uuid>`. Map by status and screen:

| Status | Meaning | Show |
|---|---|---|
| 400 | Malformed request (not `ProblemDetail`) | "Something went wrong. Try again." |
| 401 | Token expired (empty body) | Handled by `authFetch` |
| 403 | Not allowed | "You do not have access to this." |
| 404 | Missing | Not-found block with a link back |
| 409 | Conflict | A sentence written for that action, such as "This batch is full or the student is already in it." |
| 422 | Rule broken | A sentence for that action; sign-in says "Invalid email or password." |
| 500 or network | Failure | "The student was not saved. Check your connection and try again." |

To tell conflicts apart, services should set `ProblemDetail.type` to a stable code such as `urn:dpp:batch-full` (phase 1 backend work). The app then maps codes to sentences.

**Payments** are safe to repeat through this contract:

- The app sends `Idempotency-Key: <UUID>` with `POST /invoices/{id}/payments`. It creates the key when the dialog opens and reuses it for every retry of that payment; a new key is made only after success or when the amount or method changes.
- payment-service stores the key with the payment under a unique constraint, in the same transaction.
- Repeating a key with the same invoice, amount and method returns the first payment. With different values it returns 409.
- A test drops the first response, retries, and finds one payment.

Until the dialog knows the outcome, it stays open and offers only retry or close; closing reloads the invoice.

Loading, empty and error blocks follow `DESIGN.md`: skeleton rows after 300ms, an empty state with the next action, and an error state with "Try again". Each route has an error boundary.

## 11. Design system in code

`theme.css` holds the `DESIGN.md` tokens under their own names and then points shadcn's names at them. Delete the colour variables that `shadcn init` generates.

```css
@import "tailwindcss";
@import "tw-animate-css";
@import "shadcn/tailwind.css";

@custom-variant dark (&:is([data-mode="dark"] *));

@theme {
  --color-background: #F6F7F8;
  --color-text: #17202A;
  --color-surface: #FFFFFF;
  --color-primary: #0F6466;
  /* every light token from DESIGN.md */
}

[data-mode="dark"] {
  --color-background: #111417;
  --color-text: #E6E9ED;
  --color-surface: #191D22;
  --color-primary: #6CC7C8;
  /* every dark token from DESIGN.md */
}
```

| shadcn name | Design token |
|---|---|
| `foreground`, `card-foreground`, `popover-foreground`, `secondary-foreground`, `accent-foreground` | `text` |
| `card`, `secondary`, `sidebar` | `surface` |
| `popover` | `surface-overlay` |
| `muted`, `accent` | `surface-muted` |
| `muted-foreground` | `text-muted` |
| `primary-foreground` | `on-primary` |
| `destructive` | `danger` |
| `input` | `border-strong` |
| `ring` | `primary` |
| `sidebar-accent`, `sidebar-accent-foreground` | `primary-subtle`, `on-primary-subtle` |

Write the aliases in `@theme inline`, for example `--color-foreground: var(--color-text);`. shadcn's `accent` is a hover background, not the brand colour; the brand colour is `primary`.

- `data-theme`, `data-mode` and `data-density` sit on `<html>`. A small inline script in `index.html` sets mode before first paint from `localStorage` or the system setting.
- A new theme is one CSS block per mode, passing the contrast rules. No component changes.
- Components use token classes only, never hex values or Tailwind palette colours such as `teal-700`.
- Add components with `bunx --bun shadcn@latest add <name>`, then adjust height and radius to the density tokens.
- Accessibility: keyboard reachable, visible focus, labelled controls, status changes announced, colour never the only signal.

## 12. Local setup, testing, CI and deployment

### Run it

1. Create the signing key if missing (see the user-service README); `*.pem` is not in git.
2. Start infrastructure and services, with `COURSE_OUTBOX_RELAY_ENABLED=true` so enrolments create invoices.
3. Set the bootstrap admin variables on an empty database.
4. Start Traefik, then in `frontend/`: `pnpm install` and `pnpm --filter office dev`.
5. Open `http://office.localhost:11173`. Vite proxies `/api` to `http://localhost:11000`.

Traefik additions in `local/traefik/dynamic.yml`, with priority 1 so API routes win:

```yaml
    office:
      rule: Host(`office.localhost`)
      service: office
      entryPoints: [web]
      priority: 1
```

A seed script creates a course, an instructor and a batch through the API, for development and end-to-end tests.

### Scripts

```json
{
  "dev": "bun --bun vite",
  "build": "bun --bun tsc -b && bun --bun vite build",
  "typecheck": "bun --bun tsc -b",
  "lint": "bun --bun eslint . && bun --bun prettier --check .",
  "test": "vitest run",
  "e2e": "playwright test",
  "seed": "bun scripts/seed.mjs",
  "gen:api": "bun --bun scripts/gen-api.mjs"
}
```

**Bun is the runtime.** Scripts use `bun --bun`, because most tools' launch scripts otherwise start Node. `pnpm` only installs packages and calls scripts. Phase 0 ran each script under Bun; `test` failed (jsdom needs an `undici` feature Bun lacks) and runs on Node, as noted in `frontend/AGENTS.md`. Playwright stays on Node until phase 0 shows it passes under Bun. Production runs no JavaScript runtime: nginx serves static files.

### Testing

| Level | Tool | Covers |
|---|---|---|
| Rules | Vitest | Every function and schema in `model/` |
| Screens | Testing Library + MSW | Each screen: loading, empty, data, error; form validation; what is sent |
| Flows | Playwright + axe | A few real tasks against the local stack, in light and dark |

Tests find elements by role and label. An unexpected request fails the test.

### CI

Add to `.github/workflows/ci.yml`:

- A `frontend` job for changes under `frontend/` or `contracts/openapi/`, with Bun and Node set up: `pnpm install --frozen-lockfile`, `gen:api`, `git diff --exit-code`, lint, typecheck, test, build.
- In the backend jobs, after `quarkusBuild`: `git diff --exit-code contracts/openapi`. This runs on service and shared-module changes, so a backend-only edit cannot leave stale files.
- Playwright stays with the end-to-end workflow.

### Deployment

Each app builds to `dist/` and ships as an nginx image that only copies that folder, so build before building the image. `nginx.conf` serves `index.html` for unknown paths (`try_files $uri /index.html;`), caches hashed assets for a year and `index.html` not at all. One Helm chart per app, like the services. Production uses one subdomain per app, each routing `/api` to the gateway, with certificates for both.

## 13. Delivery phases

Each phase starts by checking its matrix rows against the code, then designs its screens, then does the backend work, then the screens.

| Phase | Screens | Backend work that gates it | Done when |
|---|---|---|---|
| 0 Foundations | Sign in, shell, empty Students route | DPP-62; Traefik host route and compose service; OpenAPI export, annotations, response classes | Staff sign in, stay signed in past 15 minutes, sign out; CI runs both gates; cookie test passed |
| 1 Register and bill | Students, register, enrol, record, record payment | Student search and detail fields; search by email and full name; seats left; `GET /batches/{id}`; invoice balance; payment idempotency; error codes; refuse `STUDENT` on enrol and withdraw (phase 1 creates student accounts that can already call the API) | A Playwright flow registers, enrols, sees the invoice and records a payment |
| 2 Setup | Courses, batches, sessions, instructors, status changes | Instructor detail, list status, vehicle and name search; course activate and deactivate; office student edits | A school can be set up with no API calls |
| 3 Schedule | Appointments, availability | Edit and delete availability; agree how weekly windows become bookable times; refuse overlapping appointments for one student (today only the instructor is protected) | Staff book, move and cancel without conflicts |
| 4 Tests and payments | Test and payment pages | Office-wide test and invoice lists; one invoice by ID; payment history | Staff find overdue invoices and upcoming tests |
| 5 Messages and home | History, templates, preferences, home | Names for a set of user IDs, for message history; real email provider configured in production (the logging sender records a delivery as sent) | Staff see what was sent |
| 6 Portal students | Student routes | Instructor directory; free slots; set-password and reset | A student sets a password and books on a phone |
| 7 Portal instructors | Instructor routes | Student directory; instructor test list | An instructor completes an appointment and records a result |

With the logging provider, the history screen shows a banner saying deliveries are simulated. Messages cover email only: SMS and push senders only log, so they report success without delivering. Staff cannot change another person's preferences.

Message history returns user IDs only. The app gets names from `GET /users?ids=`. To filter by recipient, staff search students or instructors by name and the app sends that `userId`.

## 14. Rules for AI implementers

Phase 0 creates `frontend/AGENTS.md` containing:

1. Read this document's section for your task, then the `students` feature. Copy its shape.
2. Work on one screen or one operation per ticket (1 to 3 points). The ticket names the files, the matrix rows and the reference file.
3. Do not add dependencies, change versions, or edit `shared/api/generated` or `eslint.config.js`.
4. A task is done only when `pnpm lint`, `pnpm typecheck`, `pnpm test` and `pnpm build` pass. Never skip or delete a failing test, and never use `any`, `as never` or `@ts-ignore` to silence an error.
5. If the API cannot provide something, stop and report it. Do not invent endpoints or fields.

Known traps:

| Wrong | Right |
|---|---|
| `import ... from 'react-router-dom'` | `react-router`; `RouterProvider` from `react-router/dom` |
| `useReactTable`, `getCoreRowModel` | `useTable`, `tableFeatures` |
| `tailwind.config.js`, `@tailwind base` | `@import "tailwindcss"` and `@theme` |
| `.dark` class | `[data-mode="dark"]` |
| `bg-accent` for the brand colour | `bg-primary` |
| `z.string().email()` | `z.email()` |
| `cacheTime`, `isLoading` for first load | `gcTime`, `isPending` |
| `rest.get(...)`, `from 'msw'` handlers | `http.get(...)` from `msw/http` |
| `useEffect` + `fetch` | a TanStack Query hook |
| `new Date('2026-07-12')` | the date helpers in `shared/lib` |
| Showing `error.detail` | the status and code mapping |
| MSW `onUnhandledRequest` | `onUnhandledFrame` |
| `--spacing-md` and similar in `@theme` | `--space-*` variables; `--spacing-*` also changes `max-w-md` |

Review model-written changes for authentication, money and permissions with a stronger model or by hand.
