// DPP-110 API proof: creates synthetic proof course/instructor/batch, seeds sessions,
// and checks the schedule endpoint contracts the dialog relies on. No credentials logged.
import { randomUUID } from 'node:crypto'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const runDir = process.argv[2] ?? import.meta.dirname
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
  title: `DPP-110 Proof Course ${stamp}`,
  description: 'Synthetic batch for the add session dialog proof.',
  courseType: 'PRACTICAL',
  durationHours: 20,
  price: 450,
}
const createdCourse = await call('POST', '/courses', { token, body: courseInput })
check('create proof course', createdCourse.status === 201, `status=${createdCourse.status}`)

const instructorInput = {
  email: `dpp110.instructor.${stamp}@example.test`,
  password: randomUUID(),
  firstName: 'DPP110',
  lastName: 'Instructor',
  yearsExperience: 5,
  specialties: [],
}
const createdInstructor = await call('POST', '/instructors', { token, body: instructorInput })
check('create proof instructor', createdInstructor.status === 201, `status=${createdInstructor.status}`)

const batchStart = '2027-01-12'
const batchEnd = '2027-02-20'
const batchInput = {
  courseId: createdCourse.body?.id,
  instructorId: createdInstructor.body?.userId,
  startDate: batchStart,
  endDate: batchEnd,
  capacity: 10,
}
const createdBatch = await call('POST', '/batches', { token, body: batchInput })
check('create proof batch', createdBatch.status === 201, `status=${createdBatch.status}`)
const batchId = createdBatch.body?.id

// Contract checks for server-side refusals the dialog maps to sentences.
const outside = await call('POST', `/batches/${batchId}/sessions`, {
  token,
  body: {
    sessionDate: '2027-01-11',
    startTime: '09:00',
    endTime: '11:00',
    location: null,
  },
})
check(
  'outside-batch date answers 422 urn:dpp:session-outside-batch',
  outside.status === 422 && outside.body?.type === 'urn:dpp:session-outside-batch',
  `status=${outside.status} type=${outside.body?.type}`,
)
const badInterval = await call('POST', `/batches/${batchId}/sessions`, {
  token,
  body: {
    sessionDate: '2027-01-12',
    startTime: '11:00',
    endTime: '11:00',
    location: null,
  },
})
check(
  'end equal to start answers 422 urn:dpp:invalid-session-interval',
  badInterval.status === 422 && badInterval.body?.type === 'urn:dpp:invalid-session-interval',
  `status=${badInterval.status} type=${badInterval.body?.type}`,
)

// Seed two sessions through the API; hours/minutes without seconds prove the service accepts
// the values exactly as the HTML time input sends them.
const seedOne = await call('POST', `/batches/${batchId}/sessions`, {
  token,
  body: {
    sessionDate: '2027-01-25',
    startTime: '10:00',
    endTime: '12:00',
    location: 'City Route 2',
  },
})
check(
  'seed session 25 Jan accepts HH:MM and blank optional fields elsewhere',
  seedOne.status === 201 && seedOne.body?.status === 'PLANNED',
  `status=${seedOne.status} sessionStatus=${seedOne.body?.status}`,
)
const seedTwo = await call('POST', `/batches/${batchId}/sessions`, {
  token,
  body: {
    sessionDate: '2027-01-20',
    startTime: '13:30',
    endTime: '15:30',
    location: 'Training Yard A',
  },
})
check(
  'seed session 20 Jan',
  seedTwo.status === 201 && seedTwo.body?.status === 'PLANNED',
  `status=${seedTwo.status} sessionStatus=${seedTwo.body?.status}`,
)
const listed = await call('GET', `/batches/${batchId}/sessions`, { token })
const dates = Array.isArray(listed.body) ? listed.body.map((item) => item.sessionDate) : []
check(
  'GET sessions returns seeded sessions in date order',
  listed.status === 200 && JSON.stringify(dates) === JSON.stringify(['2027-01-20', '2027-01-25']),
  `status=${listed.status} dates=${JSON.stringify(dates)}`,
)

const data = {
  course: { id: createdCourse.body?.id, ...courseInput },
  instructor: { id: createdInstructor.body?.userId, name: 'DPP110 Instructor' },
  batch: { id: batchId, startDate: batchStart, endDate: batchEnd, ...batchInput },
  sessions: { seed20: seedTwo.body?.id, seed25: seedOne.body?.id },
}
writeFileSync(join(runDir, 'proof-data.json'), `${JSON.stringify(data, null, 2)}\n`)
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
