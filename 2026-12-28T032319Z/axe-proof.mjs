// DPP-112 axe accessibility proof for the register instructor screen and list link.
import { randomUUID } from 'node:crypto'
import { createRequire } from 'node:module'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/112-office-register-instructor/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')
const AxeBuilder = require('@axe-core/playwright').default

const runDir = import.meta.dirname
const baseUrl = 'http://localhost:11173'
const tags = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']
const lines = []
let failures = 0

const browser = await chromium.launch()
const context = await browser.newContext({
  viewport: { width: 1280, height: 1024 },
  colorScheme: 'light',
})
const page = await context.newPage()
const creds = await fetch('http://127.0.0.1:11179/creds').then((response) => response.json())

await page.goto(`${baseUrl}/instructors`)
await page.waitForFunction(
  () => location.pathname.includes('sign-in') || Boolean(document.querySelector('main h1')),
)
if (page.url().includes('/sign-in')) {
  await page.getByLabel('Email').fill(creds.email)
  await page.getByLabel('Password').fill(creds.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}
await page.getByRole('link', { name: 'Register instructor' }).waitFor()

async function scan(name) {
  await page.evaluate(() =>
    Promise.all(
      document.getAnimations().map((animation) => animation.finished.catch(() => {})),
    ),
  )
  const results = await new AxeBuilder({ page }).withTags(tags).analyze()
  lines.push(`${name}: violations=${results.violations.length} passes=${results.passes.length}`)
  for (const violation of results.violations) {
    failures += 1
    lines.push(`  ${violation.id}: ${violation.help} (${violation.nodes.length} nodes)`)
    for (const node of violation.nodes) {
      lines.push(`    target=${JSON.stringify(node.target)} html=${node.html}`)
    }
  }
}

await scan('instructors list with register link light desktop')

await page.getByRole('link', { name: 'Register instructor' }).click()
await page.getByRole('heading', { level: 1, name: 'Register instructor' }).waitFor()
await scan('register instructor form light desktop')

await page.getByRole('button', { name: 'Register instructor' }).click()
await page.getByText('Enter a first name.').waitFor()
await scan('register instructor validation errors light desktop')

await page.reload()
await page.getByRole('heading', { level: 1, name: 'Register instructor' }).waitFor()
await page.route('**/api/v1/instructors', (route) =>
  route.request().method() === 'POST'
    ? route.fulfill({
        status: 409,
        contentType: 'application/problem+json',
        body: JSON.stringify({ status: 409, type: 'urn:dpp:email-already-registered' }),
      })
    : route.continue(),
)
await page.getByLabel('Email').fill('taken@example.test')
await page.getByLabel('Temporary password').fill(randomUUID())
await page.getByLabel('First name').fill('Nadia')
await page.getByLabel('Last name').fill('Bakker')
await page.getByRole('button', { name: 'Register instructor' }).click()
await page.getByRole('alert').waitFor()
await scan('register instructor used-email alert light desktop')
await page.unroute('**/api/v1/instructors')

await page.setViewportSize({ width: 390, height: 844 })
await page.emulateMedia({ colorScheme: 'light' })
await scan('register instructor form light mobile')

await page.setViewportSize({ width: 1280, height: 1024 })
await page.emulateMedia({ colorScheme: 'dark' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('register instructor form dark desktop')

await page.setViewportSize({ width: 390, height: 844 })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('register instructor form dark mobile')

lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'axe.log'), `${lines.join('\n')}\n`)
await browser.close()
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
