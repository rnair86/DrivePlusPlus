// DPP-115 API proof: verifies the edited instructor persisted and the update contract.
// No credentials or passwords in the log or proof data.
import { randomUUID } from 'node:crypto'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const env = Object.fromEntries(
  readFileSync('D:/Projects/DrivePlusPlus/.env', 'utf8')
    .split(/\r?\n/)
    .map((line) => line.match(/^\s*([^#=]+)=(.*)$/))
    .filter(Boolean)
    .map((match) => [match[1].trim(), match[2].trim().replace(/^"|"$/g, '')]),
)
const runDir = import.meta.dirname
const { instructorId, instructorEmail } = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))
const baseUrl = 'http://localhost:11000'
const lines = []
let failures = 0
const check = (name, ok, detail = '') => {
  lines.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` - ${detail}` : ''}`)
  if (!ok) failures++
}

async function call(method, path, { token, body } = {}) {
  const response = await fetch(`${baseUrl}/api/v1${path}`, {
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

const login = await call('POST', '/auth/login', {
  body: { email: env.ADMIN_USER_NAME, password: env.ADMIN_PASSWORD },
})
check('admin login', login.status === 200 && typeof login.body?.token === 'string', `status=${login.status}`)
if (login.status !== 200) {
  writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
  process.exit(1)
}
const token = login.body.token

const fetched = await call('GET', `/instructors/${instructorId}`, { token })
check('GET instructor answers 200', fetched.status === 200, `status=${fetched.status}`)
const record = fetched.body ?? {}
check(
  'persisted values show changed license and years with untouched fields intact',
  record.firstName === 'Maya' &&
    record.lastName === 'Kapoor' &&
    record.email === instructorEmail &&
    record.phone === '555-0115' &&
    record.licenseCertNumber === 'LIC-115-EDIT' &&
    record.yearsExperience === 12 &&
    JSON.stringify(record.specialties) === JSON.stringify(['Category B', 'Manual']) &&
    record.vehicleAssigned === 'Car 15' &&
    record.status === 'ACTIVE',
  `license=${record.licenseCertNumber} years=${record.yearsExperience} status=${record.status}`,
)

// Empty string clears the license number; restore it afterwards.
const cleared = await call('PUT', `/instructors/${instructorId}`, {
  token,
  body: {
    firstName: record.firstName,
    lastName: record.lastName,
    phone: record.phone,
    specialties: record.specialties,
    vehicleAssigned: record.vehicleAssigned,
    licenseCertNumber: '',
    yearsExperience: record.yearsExperience,
  },
})
check('PUT with empty license answers 200', cleared.status === 200, `status=${cleared.status}`)
const afterClear = await call('GET', `/instructors/${instructorId}`, { token })
check(
  'empty string cleared the stored license number',
  afterClear.status === 200 && afterClear.body?.licenseCertNumber === '',
  `license=${JSON.stringify(afterClear.body?.licenseCertNumber)}`,
)

const restored = await call('PUT', `/instructors/${instructorId}`, {
  token,
  body: {
    firstName: record.firstName,
    lastName: record.lastName,
    phone: record.phone,
    specialties: record.specialties,
    vehicleAssigned: record.vehicleAssigned,
    licenseCertNumber: 'LIC-115-EDIT',
    yearsExperience: record.yearsExperience,
  },
})
check('PUT restoring license answers 200', restored.status === 200 && restored.body?.licenseCertNumber === 'LIC-115-EDIT', `status=${restored.status}`)

const negative = await call('PUT', `/instructors/${instructorId}`, {
  token,
  body: {
    firstName: record.firstName,
    lastName: record.lastName,
    phone: record.phone,
    specialties: record.specialties,
    vehicleAssigned: record.vehicleAssigned,
    licenseCertNumber: record.licenseCertNumber,
    yearsExperience: -1,
  },
})
check('PUT with negative years answers 422', negative.status === 422, `status=${negative.status}`)
const afterNegative = await call('GET', `/instructors/${instructorId}`, { token })
check(
  'negative years did not change the stored years',
  afterNegative.body?.yearsExperience === 12,
  `years=${afterNegative.body?.yearsExperience}`,
)

const unknown = await call('GET', `/instructors/${randomUUID()}`, { token })
check('GET unknown instructor answers 404', unknown.status === 404, `status=${unknown.status}`)

const listed = await call('GET', '/instructors?q=Maya&page=0&size=20', { token })
check(
  'list search finds the edited instructor',
  listed.status === 200 && listed.body?.items?.some((item) => item.userId === instructorId),
  `status=${listed.status} matches=${listed.body?.items?.filter((item) => item.userId === instructorId).length}`,
)

lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)

