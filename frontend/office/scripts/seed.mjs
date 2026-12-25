// Creates what an enrolment needs: a course, an instructor and a scheduled batch.
// Safe to run again: it creates only what is missing.
import { randomUUID } from 'node:crypto'
import process from 'node:process'

const {
  BASE_URL = 'http://office.localhost:11000',
  DPP_BOOTSTRAP_ADMIN_EMAIL: email,
  DPP_BOOTSTRAP_ADMIN_PASSWORD: password,
} = process.env

if (!email || !password) {
  throw new Error('Set DPP_BOOTSTRAP_ADMIN_EMAIL and DPP_BOOTSTRAP_ADMIN_PASSWORD.')
}

const courseTitle = 'Phase 1 sample course'
const instructor = {
  email: 'phase1.instructor@example.test',
  firstName: 'Sample',
  lastName: 'Instructor',
}

let token

async function call(path, body) {
  const response = await globalThis.fetch(new URL(`/api/v1${path}`, BASE_URL), {
    method: body ? 'POST' : 'GET',
    headers: {
      'Content-Type': 'application/json',
      ...(token && { Authorization: `Bearer ${token}` }),
    },
    body: body && JSON.stringify(body),
  })
  if (!response.ok) {
    throw new Error(`${path} answered ${response.status}: ${await response.text()}`)
  }
  return response.json()
}

async function find(path, matches) {
  const separator = path.includes('?') ? '&' : '?'
  for (let page = 0; ; page++) {
    const { items, size, totalElements } = await call(`${path}${separator}page=${page}&size=100`)
    const found = items.find(matches)
    if (found || (page + 1) * size >= totalElements) return found
  }
}

const isoDay = (daysAhead) =>
  new Date(Date.now() + daysAhead * 86_400_000).toISOString().slice(0, 10)

token = (await call('/auth/login', { email, password })).token

const course =
  (await find('/courses?activeOnly=true', (c) => c.title === courseTitle && c.price === 450)) ??
  (await call('/courses', {
    title: courseTitle,
    description: 'Created by the seed script.',
    courseType: 'PRACTICAL',
    durationHours: 20,
    price: 450,
  }))

const { userId: instructorId } =
  (await find('/instructors', (i) => i.email === instructor.email)) ??
  (await call('/instructors', {
    ...instructor,
    // Nobody signs in as this instructor.
    password: randomUUID(),
    yearsExperience: 5,
    specialties: [],
  }))

const batch =
  (await find(
    `/batches?courseId=${course.id}&instructorId=${instructorId}&status=SCHEDULED`,
    (b) => b.seatsLeft > 0 && b.startDate > isoDay(0),
  )) ??
  (await call('/batches', {
    courseId: course.id,
    instructorId,
    startDate: isoDay(14),
    endDate: isoDay(44),
    capacity: 10,
  }))

console.log(
  JSON.stringify({
    courseId: course.id,
    courseTitle,
    instructorId,
    instructorName: `${instructor.firstName} ${instructor.lastName}`,
    batchId: batch.id,
    batchStartDate: batch.startDate,
  }),
)
