// DPP-114 browser proof for pending, failure and offline states of the Move session dialog.
// Uses Playwright with local admin credentials from the localhost helper; no credentials are logged.
import { createRequire } from 'node:module'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/114-office-move-session/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')

const runDir = import.meta.dirname
const data = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))
const base = 'http://localhost:11173'
const batchUrl = `${base}/batches/${data.batch.id}`
const other = data.sessions.other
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
await page.goto(batchUrl)
await page.waitForFunction(
  () => location.pathname.includes('sign-in') || Boolean(document.querySelector('h1')),
)
if (page.url().includes('/sign-in')) {
  await page.getByLabel('Email').fill(creds.email)
  await page.getByLabel('Password').fill(creds.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}
await page.getByRole('table', { name: 'Sessions' }).waitFor({ timeout: 15000 })
await page
  .getByRole('button', { name: 'Move session on 20 Apr 2027 at 2:00 PM' })
  .waitFor()

async function openMove() {
  await page.getByRole('button', { name: 'Move session on 20 Apr 2027 at 2:00 PM' }).click()
  const dialog = page.getByRole('dialog', { name: 'Move session' })
  await dialog.waitFor()
  return dialog
}

async function setValues(dialog, date, start, end) {
  await dialog.getByLabel('Date').fill(date)
  await dialog.getByLabel('Start time').fill(start)
  await dialog.getByLabel('End time').fill(end)
}

// Pending: hold the real PUT, check disabled controls and blocked Escape, then release.
let release
const hold = new Promise((resolve) => {
  release = resolve
})
let putCount = 0
await page.route('**/api/v1/batches/*/sessions/*', async (route) => {
  if (route.request().method() !== 'PUT') return route.continue()
  putCount += 1
  await hold
  await route.continue()
})
const pendingDialog = await openMove()
await setValues(pendingDialog, '2027-04-21', '09:00', '10:30')
await pendingDialog.getByRole('button', { name: 'Move session' }).click()
await page.waitForFunction(
  () => {
    const button = [...document.querySelectorAll('[role="dialog"] button')].find(
      (candidate) => candidate.textContent === 'Move session',
    )
    return Boolean(button?.disabled)
  },
  undefined,
  { timeout: 5000 },
)
check('pending disables submit', await pendingDialog.getByRole('button', { name: 'Move session' }).isDisabled())
check(
  'pending disables Cancel',
  await pendingDialog.getByRole('button', { name: 'Cancel' }).isDisabled(),
)
check('pending disables date field', await pendingDialog.getByLabel('Date').isDisabled())
await page.keyboard.press('Escape')
check('pending keeps dialog open on Escape', await pendingDialog.isVisible())
await page.screenshot({ path: join(runDir, '12-pending-disabled.png'), fullPage: true })
release()
await pendingDialog.waitFor({ state: 'detached', timeout: 10000 })
await page
  .getByRole('button', { name: 'Move session on 21 Apr 2027 at 9:00 AM' })
  .waitFor({ timeout: 10000 })
check('pending sends one PUT and updates the row', putCount === 1, `puts=${putCount}`)
check('pending success shows the moved toast', (await page.locator('[data-sonner-toast]').first().textContent()) === 'Session moved.')
await page.unroute('**/api/v1/batches/*/sessions/*')
const restore = await api('PUT', `/batches/${data.batch.id}/sessions/${other.id}`, token, {
  sessionDate: '2027-04-20',
  startTime: '14:00',
  endTime: '16:00',
})
check('restore moved session via API', restore.status === 200, `status=${restore.status}`)
await page.reload()
await page.getByRole('table', { name: 'Sessions' }).waitFor({ timeout: 15000 })
await page
  .getByRole('button', { name: 'Move session on 20 Apr 2027 at 2:00 PM' })
  .waitFor()

// Failure mapping: 500/403/404/400/409-other/422-other/422-outside/422-interval.
for (const [status, type, message] of [
  [500, undefined, 'The session was not moved. Check your connection and try again.'],
  [403, undefined, 'You do not have access to this.'],
  [404, undefined, 'This session was not found.'],
  [400, undefined, 'Something went wrong. Try again.'],
  [409, 'urn:dpp:other', 'Something went wrong. Try again.'],
  [422, 'urn:dpp:other', 'Something went wrong. Try again.'],
  [422, 'urn:dpp:session-outside-batch', 'Date must be within the batch dates.'],
  [422, 'urn:dpp:invalid-session-interval', 'End time must be after the start time.'],
]) {
  await page.route('**/api/v1/batches/*/sessions/*', (route) =>
    route.request().method() === 'PUT'
      ? route.fulfill({
          status,
          contentType: 'application/json',
          body: JSON.stringify({ status, type, detail: `secret ${data.batch.id}` }),
        })
      : route.continue(),
  )
  const dialog = await openMove()
  await setValues(dialog, '2027-04-24', '09:00', '10:30')
  await dialog.getByRole('button', { name: 'Move session' }).click()
  const alert = dialog.getByRole('alert')
  await alert.waitFor()
  const alertText = await alert.textContent()
  const text = await dialog.textContent()
  check(
    `${status} ${type ?? ''} shows mapped message and keeps dialog open`,
    alertText === message &&
      !text.includes('secret') &&
      (await dialog.isVisible()) &&
      (await dialog.getByLabel('Date').inputValue()) === '2027-04-24' &&
      (await dialog.getByLabel('Start time').inputValue()) === '09:00' &&
      (await dialog.getByLabel('End time').inputValue()) === '10:30' &&
      (await dialog.getByLabel('Location').inputValue()) === 'Highway Loop' &&
      (await dialog.getByLabel('Location').getAttribute('readonly')) !== null &&
      !(await dialog.getByRole('button', { name: 'Move session' }).isDisabled()),
    alertText,
  )
  if (status === 500) {
    await page.screenshot({ path: join(runDir, '13-server-error.png'), fullPage: true })
  }
  await dialog.getByRole('button', { name: 'Cancel' }).click()
  await dialog.waitFor({ state: 'detached' })
  await page.unroute('**/api/v1/batches/*/sessions/*')
}

// Offline: fails at once instead of queueing the write.
const offlineDialog = await openMove()
await setValues(offlineDialog, '2027-04-24', '09:00', '10:30')
await context.setOffline(true)
try {
  await offlineDialog.getByRole('button', { name: 'Move session' }).click()
  const alert = offlineDialog.getByRole('alert')
  await alert.waitFor({ timeout: 5000 })
  check(
    'offline fails at once with message and keeps dialog open',
    (await alert.textContent()) ===
      'The session was not moved. Check your connection and try again.' &&
      (await offlineDialog.isVisible()),
    await alert.textContent(),
  )
  await page.screenshot({ path: join(runDir, '14-offline.png'), fullPage: true })
  await offlineDialog.getByRole('button', { name: 'Cancel' }).click()
  await offlineDialog.waitFor({ state: 'detached' })
} finally {
  await context.setOffline(false)
}

await page
  .getByRole('button', { name: 'Move session on 20 Apr 2027 at 2:00 PM' })
  .waitFor()
check('row unchanged after failed attempts', true)

await browser.close()
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'states-proof.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
