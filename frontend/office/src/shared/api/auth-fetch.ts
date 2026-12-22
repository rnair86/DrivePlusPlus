import { reload } from '../lib/reload'
import { queryClient } from './query-client'
import { session } from './session'

function send(request: Request, token?: string) {
  if (token) request.headers.set('Authorization', `Bearer ${token}`)
  return fetch(request)
}

/** fetch with the access token, retried once after a 401 with a refreshed one. */
export async function authFetch(request: Request): Promise<Response> {
  const retry = request.clone()
  const sentAs = session.current()
  const response = await send(request, sentAs?.token)
  if (response.status !== 401 || !sentAs) return response
  const now = await session.refresh(sentAs.token)
  if (now?.userId === sentAs.userId) return send(retry, now.token)
  // Signed out, or the cookie is someone else's now: never repeat the request as them.
  queryClient.clear()
  reload()
  return response
}
