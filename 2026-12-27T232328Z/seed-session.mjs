// DPP-111 fix-2 proof: adds a planned session to the proof batch for the not-planned dismissal focus check.
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const runDir = import.meta.dirname
const batchId = '2523a345-398d-4ebb-a665-0ae5c1220d97'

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
const session = await call('POST', `/batches/${batchId}/sessions`, {
  token,
  body: {
    sessionDate: '2027-03-10',
    startTime: '09:00:00',
    endTime: '11:00:00',
    location: 'Training Yard C',
  },
})
console.log(`seed extra session: status=${session.status} id=${session.body?.id} sessionStatus=${session.body?.status}`)
writeFileSync(join(runDir, 'extra-session.json'), `${JSON.stringify(session.body, null, 2)}\n`)
process.exit(session.status === 201 ? 0 : 1)
