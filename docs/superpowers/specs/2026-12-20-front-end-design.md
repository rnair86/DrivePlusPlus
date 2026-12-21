# Office front end: register and enrol a student

Status: approved. This covers the first task only; the [front-end system design](../../system-design/front-end-system-design.md) covers the whole front end and wins where they differ.

## Intent

Drive Plus Plus has services but no user interface. Office staff are the first users, then students and instructors. The first slice is one complete task: find, register, enrol and bill a student.

- Visual design: `docs/design/DESIGN.md`
- Screens: Stitch project `10916399518038650784` (Students list, light and dark; Register student; Enrol in a course; Student record). The screens show layout. Where they differ from `DESIGN.md`, the document wins.

## Goals

- Staff sign in and complete the task above without any other tool.
- Light, dark and system modes from the start, themeable through semantic tokens.

## Non-goals

- Student and instructor screens.
- Home, Instructors, Courses, Schedule, Tests, Payments and Messages pages. Their navigation items are hidden until built.
- Creating courses or batches in the UI. They must already exist.
- A search box in the top bar.

## Anti-goals

- Showing raw IDs to staff.
- Screens that display data the services do not hold.

## Approaches

| Approach | Trade-off |
|---|---|
| Static app behind Traefik (chosen) | Nothing new to run. The browser combines data from several services and holds the token. |
| A backend-for-frontend service | Cleaner screen data and an `httpOnly` cookie, but one more service to build and run. |
| A framework with its own server, such as Next.js | Acts as the backend-for-frontend, but adds a server process and moves that logic to TypeScript. |

## Application

- React, TypeScript and Vite, in `frontend/office/`, using `pnpm` and `bun`.
- Built to static files and served on the same origin as the API, so no CORS setup is needed.
- Locally, Traefik gets a lowest-priority route for the host `office.localhost`, so the existing `/api/v1/...` routes are unchanged. During development, the Vite server proxies `/api` to `localhost:8000`.
- Theme tokens are CSS custom properties, as described in `DESIGN.md`.
- Sign-in is described below. The app admits only the `ADMIN` group.

## Sign-in and session

Tracked in DPP-62.

| Item | Design |
|---|---|
| Access token | The existing 15-minute JWT, held in memory only and sent as a bearer header |
| Refresh token | Random opaque value in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie limited to `/api/v1/auth` |
| Storage | user-service keeps only a hash, with user, expiry and revoked time, added by a Flyway migration |
| Lifetime | 12 hours from sign-in; refreshing does not extend it |

- `POST /api/v1/auth/login` keeps its response and also sets the cookie.
- `POST /api/v1/auth/refresh` returns a new access token and replaces the refresh token. It refuses expired or revoked tokens and accounts that are not active.
- `POST /api/v1/auth/logout` revokes the token and clears the cookie.
- Refresh and logout require the header `X-DPP-CSRF: 1`, which another origin cannot send without CORS.
- Outside `localhost` the app must be served over HTTPS, or the browser drops the `Secure` cookie.
- Using an already replaced refresh token revokes every token from that sign-in.
- Suspending or archiving an account revokes its refresh tokens. An access token already issued stays valid for up to 15 minutes.
- The app refreshes on page load and once after a 401, then retries the request. If refresh fails, it shows sign-in and keeps the page to come back to.
- Only one refresh runs at a time across browser tabs (Web Locks API), so two tabs do not replay the same token.

## Screens and data

| Screen | Calls |
|---|---|
| Students | `GET /students?q&page&size` |
| Register student | `POST /students` |
| Enrol | `GET /courses?activeOnly=true`, `GET /batches?courseId&status=SCHEDULED`, `GET /instructors/{id}` for names, `POST /enrollments` |
| Student record | `GET /students/{id}`, `GET /enrollments?studentId`, `GET /courses/{id}`, `GET /appointments?studentId`, `GET /tests?studentId`, `GET /invoices?studentId`, `POST /invoices/{id}/payments` |

Behaviour:

- The invoice is created by payment-service from the enrolment event. The app never creates it. The record shows "Invoice is being created" and re-checks every 2 seconds for 30 seconds, then offers a manual refresh.
- "Skip for now" opens the record with no enrolment.
- "Record payment" opens a dialog with amount and method.
- A failed call keeps what was typed and says what happened.

## Service changes needed

Not ticketed yet. The screens cannot be built as drawn without these.

| Service | Change | Why |
|---|---|---|
| user-service | Return email and account status in student search | Both are list columns; search returns neither |
| user-service | Return email, account status, phone, date of birth and guardian contact for one student | The record shows them; today email is empty and the rest are missing |
| user-service | Search by email as well as name | Search matches names only |
| course-service | Return seats left on a batch | Staff need it to choose a batch |
| course-service | Add `GET /batches/{id}` | The record needs batch dates and instructor from an enrolment |

## Testing

- Component tests for forms, status badges and the invoice waiting state.
- One browser test of the whole task against the local stack, in light and dark mode, with an accessibility check.

## Left to the builder

Routing, data-fetching and component libraries, folder layout inside `frontend/office/`, and the Dockerfile. All are now settled in the system design.
