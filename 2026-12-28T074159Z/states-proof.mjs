// DPP-113 browser proof for pending, failure and offline states.
// Uses Playwright with local admin credentials from the localhost helper; no credentials are logged.
import { createRequire } from 'node:module'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/113-office-suspend-reactivate-account/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')

const runDir = import.meta.dirname
const base = 'http://localhost:11173'
const studentId = '42aed7c9-490f-48fe-8ce5-80e8e9d6a0c3'
const lines = []
let failures = 0
const check = (name, ok, detail = '') => {
  lines.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` - ${detail}` : ''}`)
  if (!ok) failures++
}

const creds = await fetch('http://127.0.0.1:11179/creds').then((response) => response.json())

async function api(method, path, token, body) {
  const response = await fetch(new URL(`/api/v1${path}`, 'http://localhost:11000'), {
    method,
    headers: {
      ...(body !== undefined && { 'Content-Type': 'application/json' }),
      ...(token && { Authorization: `Bearer ${token}` }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  return { status: response.status, body: text ? JSON.parse(text) : undefined }
}

const login = await api('POST', '/auth/login', undefined, {
  email: creds.email,
  password: creds.password,
})
const token = login.body?.token
if (!token) throw new Error(`Admin login failed: ${login.status}`)

const browser = await chromium.launch()
const context = await browser.newContext({
  viewport: { width: 1280, height: 1024 },
  colorScheme: 'light',
})
const page = await context.newPage()
await page.goto(`${base}/students/${studentId}`)
await page.waitForFunction(
  () => location.pathname.includes('sign-in') || Boolean(document.querySelector('h1')),
)
if (page.url().includes('/sign-in')) {
  await page.getByLabel('Email').fill(creds.email)
  await page.getByLabel('Password').fill(creds.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}
await page.getByRole('heading', { level: 1, name: 'Maya Thompson' }).waitFor()
await page.getByRole('button', { name: 'Suspend account' }).waitFor()

// Pending: hold the real PATCH, check disabled controls and blocked Escape, then release.
let release
const hold = new Promise((resolve) => {
  release = resolve
})
let patchCount = 0
let requestBody = null
await page.route('**/api/v1/users/*/status', async (route) => {
  if (route.request().method() !== 'PATCH') return route.continue()
  patchCount += 1
  requestBody = route.request().postDataJSON()
  await hold
  await route.continue()
})
await page.getByRole('button', { name: 'Suspend account' }).click()
const pendingDialog = page.getByRole('dialog', { name: 'Suspend Maya Thompson?' })
await pendingDialog.waitFor()
const confirm = pendingDialog.getByRole('button', { name: 'Suspend account' })
await confirm.click()
await page.waitForFunction(
  () => {
    const button = [...document.querySelectorAll('[role="dialog"] button')].find(
      (candidate) => candidate.textContent === 'Suspend account',
    )
    return Boolean(button?.disabled)
  },
  undefined,
  { timeout: 5000 },
)
check('pending disables confirm', await confirm.isDisabled())
check(
  'pending disables Cancel',
  await pendingDialog.getByRole('button', { name: 'Cancel' }).isDisabled(),
)
await page.keyboard.press('Escape')
check('pending keeps dialog open on Escape', await pendingDialog.isVisible())
await page.screenshot({ path: join(runDir, '15-pending-disabled.png'), fullPage: true })
release()
await page.getByRole('button', { name: 'Reactivate account' }).waitFor({ timeout: 10000 })
check(
  'pending sends one PATCH with SUSPENDED',
  patchCount === 1 && requestBody?.status === 'SUSPENDED',
  `count=${patchCount} body=${JSON.stringify(requestBody)}`,
)
await page.unroute('**/api/v1/users/*/status')
const restore = await api('PATCH', `/users/${studentId}/status`, token, { status: 'ACTIVE' })
check('restore student via API', restore.status === 204, `status=${restore.status}`)
await page.reload()
await page.getByRole('button', { name: 'Suspend account' }).waitFor()

// Failure: 500 keeps the dialog open with a message and leaves the status unchanged.
await page.route('**/api/v1/users/*/status', (route) =>
  route.request().method() === 'PATCH'
    ? route.fulfill({
        status: 500,
        contentType: 'application/json',
        body: JSON.stringify({ status: 500 }),
      })
    : route.continue(),
)
await page.getByRole('button', { name: 'Suspend account' }).click()
const failedDialog = page.getByRole('dialog', { name: 'Suspend Maya Thompson?' })
await failedDialog.waitFor()
await failedDialog.getByRole('button', { name: 'Suspend account' }).click()
const alert = failedDialog.getByRole('alert')
await alert.waitFor()
check(
  '500 shows message and keeps dialog open',
  (await alert.textContent()) ===
    'The account was not changed. Check your connection and try again.' &&
    (await failedDialog.isVisible()),
  await alert.textContent(),
)
await page.screenshot({ path: join(runDir, '16-server-error.png'), fullPage: true })
await failedDialog.getByRole('button', { name: 'Cancel' }).click()
await failedDialog.waitFor({ state: 'detached' })
const afterFailure = await page
  .getByRole('heading', { level: 1 })
  .evaluate((heading) => heading.parentElement.textContent)
check(
  'status unchanged after failure',
  afterFailure.includes('Active') && afterFailure.includes('Suspend account'),
  afterFailure,
)
await page.unroute('**/api/v1/users/*/status')

// Refusals: 403 and 404 map to their sentences and stay open.
for (const [status, message] of [
  [403, 'You do not have access to this.'],
  [404, 'The account was not found.'],
]) {
  await page.route('**/api/v1/users/*/status', (route) =>
    route.request().method() === 'PATCH'
      ? route.fulfill({
          status,
          contentType: 'application/json',
          body: JSON.stringify({ status }),
        })
      : route.continue(),
  )
  await page.getByRole('button', { name: 'Suspend account' }).click()
  const refusalDialog = page.getByRole('dialog', { name: 'Suspend Maya Thompson?' })
  await refusalDialog.waitFor()
  await refusalDialog.getByRole('button', { name: 'Suspend account' }).click()
  const refusalAlert = refusalDialog.getByRole('alert')
  await refusalAlert.waitFor()
  check(
    `${status} shows message and keeps dialog open`,
    (await refusalAlert.textContent()) === message && (await refusalDialog.isVisible()),
    await refusalAlert.textContent(),
  )
  await refusalDialog.getByRole('button', { name: 'Cancel' }).click()
  await refusalDialog.waitFor({ state: 'detached' })
  await page.unroute('**/api/v1/users/*/status')
}

// Offline: fails at once instead of queueing the write.
await context.setOffline(true)
try {
  await page.getByRole('button', { name: 'Suspend account' }).click()
  const offlineDialog = page.getByRole('dialog', { name: 'Suspend Maya Thompson?' })
  await offlineDialog.waitFor()
  await offlineDialog.getByRole('button', { name: 'Suspend account' }).click()
  const offlineAlert = offlineDialog.getByRole('alert')
  await offlineAlert.waitFor({ timeout: 5000 })
  check(
    'offline fails at once with message and keeps dialog open',
    (await offlineAlert.textContent()) ===
      'The account was not changed. Check your connection and try again.' &&
      (await offlineDialog.isVisible()),
    await offlineAlert.textContent(),
  )
  await page.screenshot({ path: join(runDir, '17-offline.png'), fullPage: true })
  await offlineDialog.getByRole('button', { name: 'Cancel' }).click()
  await offlineDialog.waitFor({ state: 'detached' })
} finally {
  await context.setOffline(false)
}
const afterOffline = await page
  .getByRole('heading', { level: 1 })
  .evaluate((heading) => heading.parentElement.textContent)
check(
  'status unchanged after offline failure',
  afterOffline.includes('Active') && afterOffline.includes('Suspend account'),
  afterOffline,
)

// Unconfirmed change (QA2): the server applies SUSPENDED but the answer is 500.
// Closing the failed dialog refreshes the record, so the header shows the stored status.
await page.route('**/api/v1/users/*/status', async (route) => {
  if (route.request().method() !== 'PATCH') return route.continue()
  const upstream = await route.fetch()
  check(
    'upstream accepted unconfirmed status change',
    upstream.status() === 204,
    `status=${upstream.status()}`,
  )
  await route.fulfill({
    status: 500,
    contentType: 'application/json',
    body: JSON.stringify({ status: 500 }),
  })
})
await page.getByRole('button', { name: 'Suspend account' }).click()
const lostDialog = page.getByRole('dialog', { name: 'Suspend Maya Thompson?' })
await lostDialog.waitFor()
await lostDialog.getByRole('button', { name: 'Suspend account' }).click()
await lostDialog.getByRole('alert').waitFor()
await lostDialog.getByRole('button', { name: 'Cancel' }).click()
await lostDialog.waitFor({ state: 'detached' })
await page.getByRole('button', { name: 'Reactivate account' }).waitFor({ timeout: 10000 })
const afterLost = await page
  .getByRole('heading', { level: 1 })
  .evaluate((heading) => heading.parentElement.textContent)
check(
  'closing after a failed answer refreshes the changed record',
  afterLost.includes('Suspended') && afterLost.includes('Reactivate account'),
  afterLost,
)
await page.screenshot({
  path: join(runDir, '18-close-after-failure-refresh.png'),
  fullPage: true,
})
await page.unroute('**/api/v1/users/*/status')
const restoreAfterLost = await api('PATCH', `/users/${studentId}/status`, token, {
  status: 'ACTIVE',
})
check(
  'restore student after unconfirmed check',
  restoreAfterLost.status === 204,
  `status=${restoreAfterLost.status}`,
)
await page.reload()
await page.getByRole('button', { name: 'Suspend account' }).waitFor()

await browser.close()
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'states-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
