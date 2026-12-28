// Cancels one proof session through the real API for the simultaneous-change scenario.
// No credentials in the log.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const runDir = import.meta.dirname
const data = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))
const key = process.argv[2] ?? 'conflict'
const session = data.sessions[key]
if (!session?.id) throw new Error(`Unknown session ${key}`)

async function call(method, path, { token, body } = {}) {
  const response = await fetch(new URL(`/api/v1${path}`, baseUrl), {
    method,
    headers: {
      ...(body !== undefined && { 'Content-Type': 'application/json' }),
      ...(token && { Authorization: `Bearer ${token}` }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  return { status: response.status, body: text ? JSON.parse(text) : undefined }
}

const login = await call('POST', '/auth/login', { body: { email, password } })
if (login.status !== 200 || typeof login.body?.token !== 'string') {
  throw new Error(`Admin login failed: ${login.status}`)
}
const cancelled = await call('DELETE', `/batches/${data.batch.id}/sessions/${session.id}`, {
  token: login.body.token,
})
console.log(`cancel ${key} ${session.id}: ${cancelled.status}`)
process.exit(cancelled.status === 204 ? 0 : 1)
