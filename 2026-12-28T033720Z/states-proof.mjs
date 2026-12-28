// DPP-112 browser proof for pending and server-error states using Playwright route interception.
// No credentials or passwords are logged or saved.
import { randomUUID } from 'node:crypto'
import { createRequire } from 'node:module'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/112-office-register-instructor/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')

const runDir = import.meta.dirname
const baseUrl = 'http://localhost:11173'
const lines = []
let failures = 0
const check = (name, ok, detail = '') => {
  lines.push(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` - ${detail}` : ''}`)
  if (!ok) failures++
}

const browser = await chromium.launch()
const context = await browser.newContext({
  viewport: { width: 1280, height: 1024 },
  colorScheme: 'light',
})
const page = await context.newPage()
const creds = await fetch('http://127.0.0.1:11179/creds').then((response) => response.json())

await page.goto(`${baseUrl}/instructors/new`)
await page.waitForFunction(
  () => location.pathname.includes('sign-in') || Boolean(document.querySelector('#email')),
)
if (page.url().includes('/sign-in')) {
  await page.getByLabel('Email').fill(creds.email)
  await page.getByLabel('Password').fill(creds.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}
await page.getByRole('heading', { level: 1, name: 'Register instructor' }).waitFor()

let release
const held = new Promise((resolve) => (release = resolve))
await page.route('**/api/v1/instructors', async (route) => {
  if (route.request().method() !== 'POST') return route.continue()
  await held
  await route.fulfill({
    status: 500,
    contentType: 'application/problem+json',
    body: JSON.stringify({ status: 500, title: 'Server error' }),
  })
})

await page.getByLabel('Email').fill(`dpp112.states.${Date.now()}@example.test`)
await page.getByLabel('Temporary password').fill(randomUUID())
await page.getByLabel('First name').fill('Nadia')
await page.getByLabel('Last name').fill('Bakker')
await page.getByLabel('Specialties').fill('Category B, Manual')
const submit = page.getByRole('button', { name: 'Register instructor' })
await submit.click()
await page.waitForFunction(() => document.querySelector('form fieldset')?.disabled === true)
await page.screenshot({ path: join(runDir, '11-pending-disabled.png') })
const pending = await page.evaluate(() => {
  const button = [...document.querySelectorAll('form button')].find((b) =>
    b.textContent?.includes('Register instructor'),
  )
  return {
    buttonDisabled: button?.disabled,
    spinner: Boolean(
      [...(button?.querySelectorAll('svg') ?? [])].some((svg) =>
        svg.getAttribute('class')?.includes('animate-spin'),
      ),
    ),
    fieldsetDisabled: document.querySelector('form fieldset')?.disabled,
    firstName: document.querySelector('#firstName')?.value,
    url: location.pathname,
  }
})
check(
  'pending state disables the button and fields and shows the spinner',
  pending.buttonDisabled === true &&
    pending.spinner === true &&
    pending.fieldsetDisabled === true &&
    pending.firstName === 'Nadia' &&
    pending.url === '/instructors/new',
  `buttonDisabled=${pending.buttonDisabled} spinner=${pending.spinner} fieldsetDisabled=${pending.fieldsetDisabled}`,
)

release()
await page.getByRole('alert').waitFor()
await page.waitForFunction(
  () => getComputedStyle(document.querySelector('#firstName')).backgroundColor === 'rgb(255, 255, 255)',
)
await page.screenshot({ path: join(runDir, '12-server-error.png') })
const failed = await page.evaluate(() => {
  const input = document.querySelector('#firstName')
  return {
    alert: document.querySelector('[role=alert]')?.textContent?.trim(),
    fieldsetDisabled: document.querySelector('form fieldset')?.disabled,
    firstName: input?.value,
    specialties: document.querySelector('#specialties')?.value,
    url: location.pathname,
    inputBg: input ? getComputedStyle(input).backgroundColor : null,
    inputOpacity: input ? getComputedStyle(input).opacity : null,
  }
})
check(
  'server failure shows the message, re-enables the fields and keeps values',
  failed.alert === 'The instructor was not saved. Check your connection and try again.' &&
    failed.fieldsetDisabled === false &&
    failed.firstName === 'Nadia' &&
    failed.specialties === 'Category B, Manual' &&
    failed.url === '/instructors/new' &&
    failed.inputBg === 'rgb(255, 255, 255)' &&
    failed.inputOpacity === '1',
  `alert="${failed.alert}" fieldsetDisabled=${failed.fieldsetDisabled} inputBg=${failed.inputBg} url=${failed.url}`,
)

lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'states-proof.log'), `${lines.join('\n')}\n`)
await browser.close()
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
