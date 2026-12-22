import { http, HttpResponse } from 'msw/http'
import { server } from './server'

/** An unsigned access token with the claims user-service sets. */
export function token(userId: string, role = 'ADMIN', version = 1) {
  const part = (value: object) =>
    btoa(JSON.stringify(value)).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')
  return `${part({ alg: 'RS256' })}.${part({ sub: userId, groups: [role], version })}.sig`
}

/** Serves one auth endpoint and records what was sent to it. */
export function serveAuth(path: 'login' | 'refresh' | 'logout', respond: () => Response) {
  const calls: Request[] = []
  server.use(
    http.post(`*/api/v1/auth/${path}`, ({ request }) => {
      calls.push(request.clone())
      return respond()
    }),
  )
  return calls
}

export const signedIn = (accessToken: string) => () => HttpResponse.json({ token: accessToken })
export const signedOut = () => new HttpResponse(null, { status: 204 })
export const rejected = (status: number) => () => HttpResponse.json({ status }, { status })
