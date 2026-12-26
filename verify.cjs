// Usage: node verify.cjs <worktree>/frontend/office <repo-root>/.env <output-dir>
const { createRequire } = require('node:module')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const [office, envFile, out] = process.argv.slice(2)
const load = createRequire(path.join(office, 'package.json'))
const { chromium, expect } = load('@playwright/test')
const { default: AxeBuilder } = load('@axe-core/playwright')

const env = Object.fromEntries(
  readFileSync(envFile, 'utf8').split(/\r?\n/).filter((l) => /^\w+=/.test(l))
    .map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1).replace(/^["']|["']$/g, '')]),
)
const base = 'http://localhost:11173'
const run = Date.now()
const log = (...a) => console.log(...a)

async function axe(page, name) {
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze()
  log(`axe ${name}:`, violations.length ? violations.map((v) => `${v.id}(${v.impact})`).join(',') : 'no violations')
}
const shot = (page, name) => page.screenshot({ path: path.join(out, `${name}.png`), fullPage: true })

;(async () => {
  const browser = await chromium.launch({ channel: 'chrome' })
  const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, colorScheme: 'light' })
  const page = await context.newPage()
  const puts = []
  let token
  page.on('request', (r) => {
    token = r.headers().authorization ?? token
    if (r.method() === 'PUT') { log('PUT', r.url().replace(base, ''), 'postData:', r.postData()); puts.push(r.postDataJSON()) }
  })
  page.on('response', (r) => r.request().method() === 'PUT' && log('PUT response', r.status()))

  await page.goto(`${base}/sign-in`)
  await page.getByLabel('Email').fill(env.ADMIN_USER_NAME)
  await page.getByLabel('Password').fill(env.ADMIN_PASSWORD)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('heading', { name: 'Students' })).toBeVisible()

  // A synthetic adult student, registered through the app.
  await page.getByRole('link', { name: 'Register student' }).first().click()
  await page.getByLabel('First name').fill('Proof')
  await page.getByLabel('Last name').fill(`Student${run}`)
  await page.getByLabel('Email').fill(`proof.${run}@example.test`)
  await page.getByLabel('Temporary password').fill(`Temp-${run}`)
  await page.getByLabel('Phone').fill('555-0100')
  await page.getByLabel('Date of birth').fill('1990-03-14')
  await page.getByRole('button', { name: 'Register student' }).click()
  await page.waitForURL(/\/enrol$/)
  const id = page.url().split('/').at(-2)

  // AC1: prefilled, reached through the record's Edit link.
  await page.goto(`${base}/students/${id}`)
  await page.getByRole('link', { name: 'Edit', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Edit student' })).toBeVisible()
  for (const label of ['First name', 'Last name', 'Email', 'Phone', 'Date of birth', 'Guardian contact', 'License stage']) {
    log(`prefill ${label}:`, JSON.stringify(await page.getByLabel(label).inputValue()))
  }
  log('email read only:', await page.getByLabel('Email').getAttribute('readonly') !== null)
  await shot(page, 'ac1-prefilled-desktop')
  await axe(page, 'edit light')

  // AC3: a minor without a guardian sends nothing.
  await page.getByLabel('Date of birth').fill('2015-01-01')
  await page.getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByText('Students under 18 need one.')).toBeVisible()
  log('AC3 PUT requests sent:', puts.length)
  await shot(page, 'ac3-minor-needs-guardian')
  await axe(page, 'edit with error')

  // Blanking a stored date of birth.
  await page.getByLabel('Date of birth').fill('')
  await page.getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByText('Enter a date of birth.')).toBeVisible()
  log('blank date PUT requests sent:', puts.length)
  await shot(page, 'blank-date-refused')

  // AC2: valid changes show on the record, and persist.
  await page.getByLabel('First name').fill('Corrected')
  await page.getByLabel('Phone').fill('')
  await page.getByLabel('Date of birth').fill('2015-01-01')
  await page.getByLabel('Guardian contact').fill('Guardian 555-0199')
  await page.getByLabel('License stage').selectOption('PROVISIONAL')
  await page.getByRole('button', { name: 'Save changes' }).click()
  await page.waitForURL(`${base}/students/${id}`)
  await expect(page.getByText('Student details saved.')).toBeVisible()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`Corrected Student${run}`)
  log('PUT body:', JSON.stringify(puts.at(-1)))
  await shot(page, 'ac2-record-after-save')
  await page.reload()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`Corrected Student${run}`)
  const stored = await (await context.request.get(`${base}/api/v1/students/${id}`, { headers: { authorization: token } })).json()
  const { firstName, phone, dateOfBirth, guardianContact, licenseStage } = stored
  log('GET after save:', JSON.stringify({ firstName, phone, dateOfBirth, guardianContact, licenseStage }))

  // Server 422 still shows the guardian message if the browser rule is bypassed.
  await page.goto(`${base}/students/${id}/edit`)
  await expect(page.getByRole('heading', { name: 'Edit student' })).toBeVisible()
  await page.route('**/api/v1/students/*', (route) =>
    route.request().method() === 'PUT'
      ? route.continue({ postData: JSON.stringify({ ...route.request().postDataJSON(), guardianContact: null }) })
      : route.continue())
  await page.getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByRole('alert')).toBeVisible()
  log('422 alert:', await page.getByRole('alert').textContent())
  await shot(page, 'server-422-guardian')
  await page.unroute('**/api/v1/students/*')

  // Failed save keeps what was typed.
  await page.route('**/api/v1/students/*', (route) =>
    route.request().method() === 'PUT' ? route.abort() : route.continue())
  await page.getByLabel('Last name').fill('KeptAfterFailure')
  await page.getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByRole('alert')).toContainText('was not saved')
  log('network failure keeps input:', await page.getByLabel('Last name').inputValue())
  await shot(page, 'save-network-failure')
  await page.unroute('**/api/v1/students/*')

  // CS2: fields are locked while a save is pending.
  let release
  const held = new Promise((resolve) => (release = resolve))
  await page.route('**/api/v1/students/*', async (route) => {
    if (route.request().method() === 'PUT') await held
    await route.continue()
  })
  await page.getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByLabel('First name')).toBeDisabled()
  await expect(page.getByLabel('License stage')).toBeDisabled()
  log('fields disabled while saving: true')
  await shot(page, 'saving-fields-locked')
  release()
  await page.waitForURL(`${base}/students/${id}`)
  await page.unroute('**/api/v1/students/*')

  // CS1: a cached record is not editable when the fresh read fails.
  await page.route('**/api/v1/students/*', (route) =>
    route.request().method() === 'GET' ? route.abort() : route.continue())
  await page.getByRole('link', { name: 'Edit', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Try again' })).toBeVisible({ timeout: 15000 })
  log('save button when the fresh read fails:', await page.getByRole('button', { name: 'Save changes' }).count())
  await shot(page, 'fresh-read-failed-no-form')
  await page.unroute('**/api/v1/students/*')

  await page.setViewportSize({ width: 390, height: 844 })
  await page.emulateMedia({ colorScheme: 'dark' })
  await page.goto(`${base}/students/${id}/edit`)
  await expect(page.getByRole('heading', { name: 'Edit student' })).toBeVisible()
  log('mobile horizontal overflow:', await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth))
  await shot(page, 'edit-mobile-dark')
  await axe(page, 'edit mobile dark')
  await page.goto(`${base}/students/${id}`)
  await expect(page.getByRole('link', { name: 'Edit', exact: true })).toBeVisible()
  await shot(page, 'record-mobile-dark')

  // AC4: unknown id.
  await page.setViewportSize({ width: 1280, height: 900 })
  await page.emulateMedia({ colorScheme: 'light' })
  await page.goto(`${base}/students/00000000-0000-0000-0000-00000000dead/edit`)
  await expect(page.getByRole('heading', { name: 'Student not found' })).toBeVisible()
  log('AC4: Student not found shown')
  await shot(page, 'ac4-not-found')

  await browser.close()
})().catch((e) => { console.error(String(e)); process.exit(1) })
