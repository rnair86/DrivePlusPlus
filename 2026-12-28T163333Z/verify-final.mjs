// DPP-114 final persisted-state check after browser moves and cancellation.
// No credentials in the log.
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const runDir = import.meta.dirname
const data = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))
const lines = []
let failures = 0
const check = (name, ok, detail = '') => {
  lines.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` - ${detail}` : ''}`)
  if (!ok) failures++
}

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
if (login.status !== 200) throw new Error(`Admin login failed: ${login.status}`)
const token = login.body.token
const listed = await call('GET', `/batches/${data.batch.id}/sessions`, { token })
check('GET sessions answers 200', listed.status === 200, `status=${listed.status}`)
const rows = listed.body ?? []
const byId = (id) => rows.find((row) => row.id === id)
const dates = rows.map((row) => row.sessionDate)
check(
  'final order matches stored date/time sorting',
  JSON.stringify(dates) ===
    JSON.stringify([
      '2027-04-15',
      '2027-04-18',
      '2027-04-22',
      '2027-04-25',
      '2027-04-26',
      '2027-04-28',
      '2027-04-29',
    ]),
  `dates=${JSON.stringify(dates)}`,
)
const moved = byId(data.sessions.move.id)
check(
  'Playwright-moved session persisted with location preserved',
  moved?.sessionDate === '2027-04-25' &&
    moved?.startTime === '10:15:00' &&
    moved?.endTime === '12:00:00' &&
    moved?.location === 'Training Yard A' &&
    moved?.status === 'PLANNED',
  `date=${moved?.sessionDate} start=${moved?.startTime} end=${moved?.endTime} location=${moved?.location} status=${moved?.status}`,
)
const chromeMoved = byId(data.sessions.other.id)
check(
  'Chrome-moved session persisted with location preserved',
  chromeMoved?.sessionDate === '2027-04-26' &&
    chromeMoved?.startTime === '10:00:00' &&
    chromeMoved?.endTime === '11:30:00' &&
    chromeMoved?.location === 'Highway Loop' &&
    chromeMoved?.status === 'PLANNED',
  `date=${chromeMoved?.sessionDate} start=${chromeMoved?.startTime} end=${chromeMoved?.endTime} location=${chromeMoved?.location} status=${chromeMoved?.status}`,
)
const conflict = byId(data.sessions.conflict.id)
check('conflict session is CANCELLED', conflict?.status === 'CANCELLED', `status=${conflict?.status}`)
const cancelled = byId(data.sessions.alreadyCancelled.id)
check('seeded cancelled session is CANCELLED', cancelled?.status === 'CANCELLED', `status=${cancelled?.status}`)
const held = byId(data.sessions.held.id)
check('held session is HELD', held?.status === 'HELD', `status=${held?.status}`)
const apiMoved = byId(data.sessions.api.id)
check(
  'API-moved session is untouched by browser flows',
  apiMoved?.sessionDate === '2027-04-29' &&
    apiMoved?.startTime === '10:30:00' &&
    apiMoved?.endTime === '12:30:00' &&
    apiMoved?.location === 'Training Yard D',
  `date=${apiMoved?.sessionDate} start=${apiMoved?.startTime} end=${apiMoved?.endTime} location=${apiMoved?.location}`,
)

lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'final-state.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
