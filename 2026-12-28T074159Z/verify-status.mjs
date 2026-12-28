// DPP-113 status check: reads one proof account and checks its stored status.
// Usage: bun verify-status.mjs <student|instructor> <ACTIVE|SUSPENDED|ARCHIVED>
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const [who, expected] = process.argv.slice(2)
const runDir = import.meta.dirname
const data = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))
const record = who === 'student' ? data.student : data.instructor
if (!record) throw new Error('Unknown account kind')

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
if (login.status !== 200) throw new Error(`Admin login failed: ${login.status}`)
const token = login.body.token
const path = who === 'student' ? `/students/${record.id}` : `/instructors/${record.id}`
const fetched = await call('GET', path, { token })
const stored = fetched.body?.status
const line = `${who} ${record.firstName} ${record.lastName} GET status=${fetched.status} stored=${stored} expected=${expected}`
const logFile = join(runDir, 'status.log')
const payload = `${line}\n`
writeFileSync(logFile, payload, { flag: 'a' })
console.log(line)
process.exit(fetched.status === 200 && stored === expected ? 0 : 1)
