// DPP-112 API proof: verifies the instructor registered through the browser form and the 409 contract.
// No credentials or passwords in the log or proof data.
import { randomUUID } from 'node:crypto'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const instructorId = process.env.PROOF_INSTRUCTOR_ID
const instructorEmail = process.env.PROOF_INSTRUCTOR_EMAIL
if (!instructorId || !instructorEmail) throw new Error('Set PROOF_INSTRUCTOR_ID and PROOF_INSTRUCTOR_EMAIL')

const runDir = import.meta.dirname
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
  let answer
  try {
    answer = text ? JSON.parse(text) : undefined
  } catch {
    answer = text
  }
  return { status: response.status, body: answer }
}

const login = await call('POST', '/auth/login', { body: { email, password } })
check('admin login', login.status === 200 && typeof login.body?.token === 'string', `status=${login.status}`)
if (login.status !== 200) {
  writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
  process.exit(1)
}
const token = login.body.token

const fetched = await call('GET', `/instructors/${instructorId}`, { token })
check('GET registered instructor answers 200', fetched.status === 200, `status=${fetched.status}`)
const record = fetched.body ?? {}
check(
  'persisted values match the form',
  record.firstName === 'Priya' &&
    record.lastName === 'Sharma' &&
    record.email === instructorEmail &&
    record.phone === '555-0101' &&
    record.licenseCertNumber === 'LIC-112' &&
    record.yearsExperience === 5 &&
    record.vehicleAssigned === 'Car 4' &&
    record.status === 'ACTIVE',
  `name=${record.firstName} ${record.lastName} years=${record.yearsExperience} status=${record.status}`,
)
check(
  'blank specialties were stored as an empty list',
  Array.isArray(record.specialties) && record.specialties.length === 0,
  `specialties=${JSON.stringify(record.specialties)}`,
)

const listed = await call('GET', '/instructors?q=Priya&page=0&size=20', { token })
check(
  'list search finds the new instructor',
  listed.status === 200 && listed.body?.items?.some((item) => item.userId === instructorId),
  `status=${listed.status} matches=${listed.body?.items?.filter((item) => item.userId === instructorId).length}`,
)

const duplicate = await call('POST', '/instructors', {
  token,
  body: {
    email: instructorEmail,
    password: randomUUID(),
    firstName: 'Duplicate',
    lastName: 'Attempt',
    yearsExperience: 1,
    specialties: [],
  },
})
check(
  'duplicate email answers 409 urn:dpp:email-already-registered',
  duplicate.status === 409 && duplicate.body?.type === 'urn:dpp:email-already-registered',
  `status=${duplicate.status} type=${duplicate.body?.type}`,
)

const data = {
  instructor: {
    id: instructorId,
    email: instructorEmail,
    firstName: 'Priya',
    lastName: 'Sharma',
    phone: '555-0101',
    licenseCertNumber: 'LIC-112',
    yearsExperience: 5,
    specialties: [],
    vehicleAssigned: 'Car 4',
    status: 'ACTIVE',
  },
}
writeFileSync(join(runDir, 'proof-data.json'), `${JSON.stringify(data, null, 2)}\n`)
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
