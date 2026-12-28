// DPP-113 API proof: seeds synthetic accounts and checks the status update contract.
// No credentials or passwords are written to the log or proof data.
import { randomUUID } from 'node:crypto'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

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
const stamp = Date.now().toString(36)

async function student(firstName, lastName, tag) {
  const email = `dpp113.${tag}.${stamp}@example.test`
  const created = await call('POST', '/students', {
    token,
    body: {
      email,
      password: randomUUID(),
      firstName,
      lastName,
      phone: '555-0113',
      dateOfBirth: '1990-01-01',
      guardianContact: null,
    },
  })
  check(`create ${tag} student`, created.status === 201, `status=${created.status}`)
  return { id: created.body?.userId, email, firstName, lastName, status: created.body?.status }
}

async function instructor(firstName, lastName, tag) {
  const email = `dpp113.${tag}.${stamp}@example.test`
  const created = await call('POST', '/instructors', {
    token,
    body: {
      email,
      password: randomUUID(),
      firstName,
      lastName,
      phone: '555-0114',
      licenseCertNumber: 'LIC-113',
      yearsExperience: 6,
      specialties: ['Category B'],
      vehicleAssigned: 'Car 113',
    },
  })
  check(`create ${tag} instructor`, created.status === 201, `status=${created.status}`)
  return { id: created.body?.userId, email, firstName, lastName, status: created.body?.status }
}

async function setStatus(id, status) {
  return call('PATCH', `/users/${id}/status`, { token, body: { status } })
}

const activeStudent = await student('Maya', 'Thompson', 'student')
const archivedStudent = await student('Arlo', 'Reid', 'archived-student')
const suspendedInstructor = await instructor('Nora', 'Bennett', 'instructor')
const archivedInstructor = await instructor('Iris', 'Vale', 'archived-instructor')

const archiveStudent = await setStatus(archivedStudent.id, 'ARCHIVED')
check('archive student answers 204', archiveStudent.status === 204, `status=${archiveStudent.status}`)
const suspendInstructor = await setStatus(suspendedInstructor.id, 'SUSPENDED')
check(
  'suspend instructor answers 204',
  suspendInstructor.status === 204,
  `status=${suspendInstructor.status}`,
)
const archiveInstructor = await setStatus(archivedInstructor.id, 'ARCHIVED')
check('archive instructor answers 204', archiveInstructor.status === 204, `status=${archiveInstructor.status}`)

const readArchivedStudent = await call('GET', `/students/${archivedStudent.id}`, { token })
check(
  'archived student persisted',
  readArchivedStudent.status === 200 && readArchivedStudent.body?.status === 'ARCHIVED',
  `status=${readArchivedStudent.status} stored=${readArchivedStudent.body?.status}`,
)
const readSuspendedInstructor = await call('GET', `/instructors/${suspendedInstructor.id}`, { token })
check(
  'suspended instructor persisted',
  readSuspendedInstructor.status === 200 && readSuspendedInstructor.body?.status === 'SUSPENDED',
  `status=${readSuspendedInstructor.status} stored=${readSuspendedInstructor.body?.status}`,
)
const readArchivedInstructor = await call('GET', `/instructors/${archivedInstructor.id}`, { token })
check(
  'archived instructor persisted',
  readArchivedInstructor.status === 200 && readArchivedInstructor.body?.status === 'ARCHIVED',
  `status=${readArchivedInstructor.status} stored=${readArchivedInstructor.body?.status}`,
)

const missing = await setStatus(randomUUID(), 'SUSPENDED')
check('unknown user status update answers 404', missing.status === 404, `status=${missing.status}`)

const data = {
  student: { ...activeStudent, status: 'ACTIVE' },
  archivedStudent: { ...archivedStudent, status: 'ARCHIVED' },
  instructor: { ...suspendedInstructor, status: 'SUSPENDED' },
  archivedInstructor: { ...archivedInstructor, status: 'ARCHIVED' },
}
writeFileSync(join(runDir, 'proof-data.json'), `${JSON.stringify(data, null, 2)}\n`)
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
