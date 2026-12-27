// DPP-108 API proof: creates synthetic instructors and checks GET /api/v1/instructors/{id}
// returns the fields the instructor detail screen shows. Keeps credentials out of the log.
import { randomUUID } from 'node:crypto'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseUrl = process.env.PROOF_BASE_URL ?? 'http://localhost:11000'
const email = process.env.DPP_ADMIN_EMAIL
const password = process.env.DPP_ADMIN_PASSWORD
if (!email || !password) throw new Error('Set DPP_ADMIN_EMAIL and DPP_ADMIN_PASSWORD')

const dir = import.meta.dirname
const lines = []
let failures = 0
const check = (name, ok, detail = '') => {
  lines.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` - ${detail}` : ''}`)
  if (!ok) failures++
}
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b)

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
  writeFileSync(join(dir, 'api-proof.log'), `${lines.join('\n')}\n`)
  process.exit(1)
}
const token = login.body.token
const stamp = Date.now().toString(36)

const fullInput = {
  email: `proof.dpp108.full.${stamp}@example.test`,
  password: randomUUID(),
  firstName: 'Hannah',
  lastName: 'Lindqvist',
  phone: '0412 555 019',
  licenseCertNumber: 'LIC-88421-B',
  yearsExperience: 8,
  specialties: ['Category B', 'Manual', 'Highway'],
  vehicleAssigned: 'Toyota Corolla (ABC-123)',
}
const sparseInput = {
  email: `proof.dpp108.sparse.${stamp}@example.test`,
  password: randomUUID(),
  firstName: 'Sam',
  lastName: 'Okafor',
  phone: null,
  licenseCertNumber: null,
  yearsExperience: 0,
  specialties: [],
  vehicleAssigned: null,
}

const created = {}
for (const [key, input] of [
  ['full', fullInput],
  ['sparse', sparseInput],
]) {
  const result = await call('POST', '/instructors', { token, body: input })
  check(`create ${key} instructor`, result.status === 201 && typeof result.body?.userId === 'string', `status=${result.status}`)
  created[key] = result.body
}

for (const [key, input] of [
  ['full', fullInput],
  ['sparse', sparseInput],
]) {
  const id = created[key]?.userId
  if (!id) continue
  const got = await call('GET', `/instructors/${id}`, { token })
  const expected = {
    userId: id,
    email: input.email,
    status: 'ACTIVE',
    firstName: input.firstName,
    lastName: input.lastName,
    phone: input.phone,
    licenseCertNumber: input.licenseCertNumber,
    yearsExperience: input.yearsExperience,
    specialties: input.specialties,
    vehicleAssigned: input.vehicleAssigned,
  }
  check(`GET ${key} instructor returns the saved fields`, got.status === 200 && same(got.body, expected), `status=${got.status} body=${JSON.stringify(got.body)}`)
}

const suspend = await call('PATCH', `/users/${created.sparse.userId}/status`, {
  token,
  body: { status: 'SUSPENDED' },
})
check('suspend sparse instructor', suspend.status === 204, `status=${suspend.status}`)
const suspended = await call('GET', `/instructors/${created.sparse.userId}`, { token })
check('suspended instructor reads back as SUSPENDED', suspended.body?.status === 'SUSPENDED', `status=${suspended.body?.status}`)

const unknownId = '00000000-0000-0000-0000-000000000999'
const unknown = await call('GET', `/instructors/${unknownId}`, { token })
check('unknown instructor id answers 404', unknown.status === 404, `status=${unknown.status}`)
const badId = await call('GET', '/instructors/not-a-uuid', { token })
check('non-UUID instructor id answers 404', badId.status === 404, `status=${badId.status}`)

const data = {
  full: { ...created.full, name: 'Hannah Lindqvist' },
  sparse: { ...created.sparse, name: 'Sam Okafor', status: 'SUSPENDED' },
  unknownId,
  badId: 'not-a-uuid',
}
writeFileSync(join(dir, 'proof-data.json'), `${JSON.stringify(data, null, 2)}\n`)
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(dir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
