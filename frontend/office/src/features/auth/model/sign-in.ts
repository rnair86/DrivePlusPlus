import { z } from 'zod'

export const signInSchema = z.object({
  email: z.email('Enter a valid email address.'),
  password: z.string().min(1, 'Enter your password.'),
})

export type SignInValues = z.infer<typeof signInSchema>

const HOME = '/students'

/** The path to open after sign-in: only ever one on this app's own origin. */
export function safeNextUrl(next: string | null): string {
  const { origin } = window.location
  const url = next ? URL.parse(next, origin) : null
  // A path such as //host reads as another site when the router uses it on its own.
  if (url?.origin !== origin || url.pathname.startsWith('//')) return HOME
  if (url.pathname.startsWith('/sign-in')) return HOME
  return url.pathname + url.search
}
