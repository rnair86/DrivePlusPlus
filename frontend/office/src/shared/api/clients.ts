import createClient from 'openapi-fetch'
import type { paths as AppointmentPaths } from './generated/appointment'
import type { paths as CoursePaths } from './generated/course'
import type { paths as PaymentPaths } from './generated/payment'
import type { paths as TestPaths } from './generated/test'
import type { paths as UserPaths } from './generated/user'

type ApiFetch = (request: Request) => Promise<Response>

let apiFetch: ApiFetch = (request) => fetch(request)

/** Lets the sign-in session replace the transport with one that adds the token. */
export function setApiFetch(next: ApiFetch) {
  apiFetch = next
}

const options = { baseUrl: window.location.origin, fetch: (request: Request) => apiFetch(request) }

export const userApi = createClient<UserPaths>(options)
export const courseApi = createClient<CoursePaths>(options)
export const paymentApi = createClient<PaymentPaths>(options)
export const appointmentApi = createClient<AppointmentPaths>(options)
export const testApi = createClient<TestPaths>(options)
