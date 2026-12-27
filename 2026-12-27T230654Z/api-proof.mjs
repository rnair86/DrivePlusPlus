// DPP-111 API proof: creates a synthetic batch and sessions, checks the cancel endpoint contracts.
// No credentials in the log.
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

const courseInput = {
  title: `DPP-111 Proof Course ${stamp}`,
  description: 'Synthetic batch for the cancel session proof.',
  courseType: 'PRACTICAL',
  durationHours: 20,
  price: 450,
}
const createdCourse = await call('POST', '/courses', { token, body: courseInput })
check('create proof course', createdCourse.status === 201, `status=${createdCourse.status}`)

const instructorInput = {
  email: `dpp111.instructor.${stamp}@example.test`,
  password: randomUUID(),
  firstName: 'DPP111',
  lastName: 'Instructor',
  yearsExperience: 5,
  specialties: [],
}
const createdInstructor = await call('POST', '/instructors', { token, body: instructorInput })
check('create proof instructor', createdInstructor.status === 201, `status=${createdInstructor.status}`)

const batchInput = {
  courseId: createdCourse.body?.id,
  instructorId: createdInstructor.body?.userId,
  startDate: '2027-03-01',
  endDate: '2027-03-31',
  capacity: 10,
}
const createdBatch = await call('POST', '/batches', { token, body: batchInput })
check('create proof batch', createdBatch.status === 201, `status=${createdBatch.status}`)
const batchId = createdBatch.body?.id

async function createSession(label, sessionDate, startTime, endTime, location) {
  const created = await call('POST', `/batches/${batchId}/sessions`, {
    token,
    body: { sessionDate, startTime, endTime, location },
  })
  check(
    `seed ${label} session`,
    created.status === 201 && created.body?.status === 'PLANNED',
    `status=${created.status} sessionStatus=${created.body?.status}`,
  )
  return { id: created.body?.id, sessionDate, startTime, endTime, location }
}

const success = await createSession('success', '2027-03-02', '09:00:00', '11:00:00', 'Training Yard A')
const dismiss = await createSession('dismiss', '2027-03-04', '10:00:00', '12:00:00', 'City Route 2')
const conflict = await createSession('conflict', '2027-03-06', '14:00:00', '16:00:00', 'Highway Loop')
const alreadyCancelled = await createSession(
  'seeded cancelled',
  '2027-03-08',
  '09:00:00',
  '11:00:00',
  'Training Yard B',
)

const cancelled = await call(`DELETE`, `/batches/${batchId}/sessions/${alreadyCancelled.id}`, { token })
check('DELETE planned session answers 204', cancelled.status === 204, `status=${cancelled.status}`)
const listed = await call('GET', `/batches/${batchId}/sessions`, { token })
const cancelledRow = listed.body?.find((item) => item.id === alreadyCancelled.id)
check(
  'cancelled session stays in the list with status CANCELLED',
  listed.status === 200 && cancelledRow?.status === 'CANCELLED',
  `status=${listed.status} sessionStatus=${cancelledRow?.status}`,
)
const dates = listed.body?.map((item) => item.sessionDate) ?? []
check(
  'GET sessions keeps date order',
  JSON.stringify(dates) ===
    JSON.stringify(['2027-03-02', '2027-03-04', '2027-03-06', '2027-03-08']),
  `dates=${JSON.stringify(dates)}`,
)
const refused = await call(`DELETE`, `/batches/${batchId}/sessions/${alreadyCancelled.id}`, { token })
check(
  'DELETE a non-planned session answers 409 urn:dpp:session-not-planned',
  refused.status === 409 && refused.body?.type === 'urn:dpp:session-not-planned',
  `status=${refused.status} type=${refused.body?.type}`,
)
const unknown = await call(`DELETE`, `/batches/${batchId}/sessions/${randomUUID()}`, { token })
check('DELETE an unknown session answers 404', unknown.status === 404, `status=${unknown.status}`)

const data = {
  course: { id: createdCourse.body?.id, ...courseInput },
  instructor: { id: createdInstructor.body?.userId, name: 'DPP111 Instructor' },
  batch: { id: batchId, ...batchInput },
  sessions: {
    success,
    dismiss,
    conflict,
    alreadyCancelled: { ...alreadyCancelled, status: 'CANCELLED' },
  },
}
writeFileSync(join(runDir, 'proof-data.json'), `${JSON.stringify(data, null, 2)}\n`)
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
