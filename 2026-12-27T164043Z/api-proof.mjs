// DPP-109 API proof: creates synthetic active and inactive proof courses and checks the
// existing course read/update endpoints the edit screen uses. No credentials in the log.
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

const activeInput = {
  title: `DPP-109 Proof Course ${stamp}`,
  description: 'Original description for proof.',
  courseType: 'PRACTICAL',
  durationHours: 20,
  price: 450,
}
const inactiveInput = {
  title: `DPP-109 Inactive Course ${stamp}`,
  description: 'Starts inactive so the edit screen can prove the state stays.',
  courseType: 'THEORY',
  durationHours: 10,
  price: 200.5,
}

const createdActive = await call('POST', '/courses', { token, body: activeInput })
check('create active proof course', createdActive.status === 201, `status=${createdActive.status}`)
const createdInactive = await call('POST', '/courses', { token, body: inactiveInput })
check('create inactive proof course', createdInactive.status === 201, `status=${createdInactive.status}`)
const deactivate = await call('PATCH', `/courses/${createdInactive.body?.id}/status`, {
  token,
  body: { active: false },
})
check(
  'deactivate second proof course',
  deactivate.status === 200 && deactivate.body?.active === false,
  `status=${deactivate.status} active=${deactivate.body?.active}`,
)

for (const [label, id, input, expectedActive] of [
  ['active', createdActive.body?.id, activeInput, true],
  ['inactive', createdInactive.body?.id, inactiveInput, false],
]) {
  const got = await call('GET', `/courses/${id}`, { token })
  const expected = { id, ...input, active: expectedActive }
  check(
    `GET ${label} course returns saved fields with active=${expectedActive}`,
    got.status === 200 && same(got.body, expected),
    `status=${got.status} body=${JSON.stringify(got.body)}`,
  )
}

// The PUT body has no active field; the service must keep the stored value.
const putBody = {
  title: `DPP-109 API updated ${stamp}`,
  description: 'Updated by the API proof.',
  courseType: 'COMBO',
  durationHours: 30,
  price: 650.5,
}
const put = await call('PUT', `/courses/${createdInactive.body?.id}`, { token, body: putBody })
check(
  'PUT updates five fields and keeps inactive',
  put.status === 200 && put.body?.active === false && same(
    { ...put.body, active: undefined },
    { id: createdInactive.body?.id, ...putBody, active: undefined },
  ),
  `status=${put.status} active=${put.body?.active}`,
)

const unknownId = '00000000-0000-0000-0000-000000000999'
const unknown = await call('GET', `/courses/${unknownId}`, { token })
check('unknown course id answers 404', unknown.status === 404, `status=${unknown.status}`)
const badId = await call('GET', '/courses/not-a-uuid', { token })
check('non-UUID course id answers 404', badId.status === 404, `status=${badId.status}`)

const data = {
  active: { id: createdActive.body.id, ...activeInput, active: true },
  inactive: {
    id: createdInactive.body.id,
    ...putBody,
    active: false,
  },
  unknownId,
  badId: 'not-a-uuid',
}
writeFileSync(join(dir, 'proof-data.json'), `${JSON.stringify(data, null, 2)}\n`)
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(dir, 'api-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
