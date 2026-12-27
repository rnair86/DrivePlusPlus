// DPP-111 browser proof helper: cancels the conflict session through the API while its dialog is open.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const runDir = import.meta.dirname
const data = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))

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
  let answer
  try {
    answer = text ? JSON.parse(text) : undefined
  } catch {
    answer = text
  }
  return { status: response.status, body: answer }
}

const login = await call('POST', '/auth/login', { body: { email, password } })
if (login.status !== 200) process.exit(1)
const token = login.body.token
const cancelled = await call('DELETE', `/batches/${data.batch.id}/sessions/${data.sessions.conflict.id}`, {
  token,
})
console.log(`conflict session cancelled through API: status=${cancelled.status}`)
process.exit(cancelled.status === 204 ? 0 : 1)
