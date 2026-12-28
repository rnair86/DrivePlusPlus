// DPP-114 API proof: creates a synthetic batch and sessions, checks the reschedule endpoint contracts.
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
  title: `DPP-114 Proof Course ${stamp}`,
  description: 'Synthetic batch for the move session proof.',
  courseType: 'PRACTICAL',
  durationHours: 20,
  price: 450,
}
const createdCourse = await call('POST', '/courses', { token, body: courseInput })
check('create proof course', createdCourse.status === 201, `status=${createdCourse.status}`)

const instructorInput = {
  email: `dpp114.instructor.${stamp}@example.test`,
  password: randomUUID(),
  firstName: 'DPP114',
  lastName: 'Instructor',
  yearsExperience: 5,
  specialties: [],
}
const createdInstructor = await call('POST', '/instructors', { token, body: instructorInput })
check('create proof instructor', createdInstructor.status === 201, `status=${createdInstructor.status}`)

const batchInput = {
  courseId: createdCourse.body?.id,
  instructorId: createdInstructor.body?.userId,
  startDate: '2027-04-05',
  endDate: '2027-05-08',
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

const move = await createSession('move', '2027-04-12', '09:00:00', '11:00:00', 'Training Yard A')
const conflict = await createSession('conflict', '2027-04-15', '10:00:00', '12:00:00', 'City Route 2')
const dismiss = await createSession('dismiss', '2027-04-18', '13:00:00', '15:00:00', 'City Route 1')
const other = await createSession('other', '2027-04-20', '14:00:00', '16:00:00', 'Highway Loop')
const alreadyCancelled = await createSession(
  'seeded cancelled',
  '2027-04-22',
  '09:00:00',
  '11:00:00',
  'Training Yard B',
)
const held = await createSession('held', '2027-04-28', '14:00:00', '16:00:00', 'Training Yard C')
const api = await createSession('api', '2027-04-30', '09:00:00', '11:00:00', 'Training Yard D')

const cancelled = await call('DELETE', `/batches/${batchId}/sessions/${alreadyCancelled.id}`, { token })
check('cancel seeded session answers 204', cancelled.status === 204, `status=${cancelled.status}`)

const moved = await call('PUT', `/batches/${batchId}/sessions/${api.id}`, {
  token,
  body: { sessionDate: '2027-04-29', startTime: '10:30', endTime: '12:30' },
})
check(
  'PUT planned session answers 200 with date/time updated and location preserved',
  moved.status === 200 &&
    moved.body?.sessionDate === '2027-04-29' &&
    moved.body?.startTime === '10:30:00' &&
    moved.body?.endTime === '12:30:00' &&
    moved.body?.location === 'Training Yard D',
  `status=${moved.status} date=${moved.body?.sessionDate} start=${moved.body?.startTime} end=${moved.body?.endTime} location=${moved.body?.location}`,
)
check(
  'PUT response body has no location input used',
  moved.body?.location === 'Training Yard D',
  `location=${moved.body?.location}`,
)

const outside = await call('PUT', `/batches/${batchId}/sessions/${move.id}`, {
  token,
  body: { sessionDate: '2027-04-04', startTime: '09:00', endTime: '11:00' },
})
check(
  'PUT date outside batch answers 422 urn:dpp:session-outside-batch',
  outside.status === 422 && outside.body?.type === 'urn:dpp:session-outside-batch',
  `status=${outside.status} type=${outside.body?.type}`,
)
const interval = await call('PUT', `/batches/${batchId}/sessions/${move.id}`, {
  token,
  body: { sessionDate: '2027-04-12', startTime: '11:00', endTime: '11:00' },
})
check(
  'PUT end not after start answers 422 urn:dpp:invalid-session-interval',
  interval.status === 422 && interval.body?.type === 'urn:dpp:invalid-session-interval',
  `status=${interval.status} type=${interval.body?.type}`,
)
const notPlanned = await call('PUT', `/batches/${batchId}/sessions/${alreadyCancelled.id}`, {
  token,
  body: { sessionDate: '2027-04-23', startTime: '09:00', endTime: '11:00' },
})
check(
  'PUT cancelled session answers 409 urn:dpp:session-not-planned',
  notPlanned.status === 409 && notPlanned.body?.type === 'urn:dpp:session-not-planned',
  `status=${notPlanned.status} type=${notPlanned.body?.type}`,
)
const unknown = await call('PUT', `/batches/${batchId}/sessions/${randomUUID()}`, {
  token,
  body: { sessionDate: '2027-04-23', startTime: '09:00', endTime: '11:00' },
})
check('PUT unknown session answers 404', unknown.status === 404, `status=${unknown.status}`)

const listed = await call('GET', `/batches/${batchId}/sessions`, { token })
const dates = listed.body?.map((item) => item.sessionDate) ?? []
check(
  'GET sessions keeps date order after move',
  JSON.stringify(dates) ===
    JSON.stringify([
      '2027-04-12',
      '2027-04-15',
      '2027-04-18',
      '2027-04-20',
      '2027-04-22',
      '2027-04-28',
      '2027-04-29',
    ]),
  `dates=${JSON.stringify(dates)}`,
)

const data = {
  course: { id: createdCourse.body?.id, ...courseInput },
  instructor: { id: createdInstructor.body?.userId, name: 'DPP114 Instructor' },
  batch: { id: batchId, ...batchInput },
  sessions: {
    move,
    conflict,
    dismiss,
    other,
    api: { ...api, sessionDate: '2027-04-29', startTime: '10:30:00', endTime: '12:30:00' },
    held,
    alreadyCancelled: { ...alreadyCancelled, status: 'CANCELLED' },
  },
}
writeFileSync(join(runDir, 'proof-data.json'), `${JSON.stringify(data, null, 2)}\n`)
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
