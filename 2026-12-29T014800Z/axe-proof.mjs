// DPP-115 axe accessibility proof for the edit instructor screen.
import { createRequire } from 'node:module'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/115-office-edit-instructor/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')
const AxeBuilder = require('@axe-core/playwright').default

const runDir = import.meta.dirname
const baseUrl = 'http://localhost:11173'
const { instructorId } = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))
const tags = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']
const lines = []
let failures = 0

const browser = await chromium.launch()
const context = await browser.newContext({
  viewport: { width: 1280, height: 1024 },
  colorScheme: 'light',
})
const page = await context.newPage()
const creds = await fetch('http://127.0.0.1:19999/creds').then((response) => response.json())

await page.goto(`${baseUrl}/instructors/${instructorId}`)
await page.waitForFunction(
  () => location.pathname.includes('sign-in') || Boolean(document.querySelector('main h1')),
)
if (page.url().includes('/sign-in')) {
  await page.getByLabel('Email').fill(creds.email)
  await page.getByLabel('Password').fill(creds.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}
await page.getByRole('link', { name: 'Edit' }).waitFor()

async function scan(name) {
  await page.evaluate(() =>
    Promise.all(document.getAnimations().map((animation) => animation.finished.catch(() => {}))),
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

await scan('instructor detail with edit link light desktop')
await page.getByRole('link', { name: 'Edit' }).click()
await page.getByRole('heading', { level: 1, name: 'Edit instructor' }).waitFor()
await scan('edit instructor prefilled light desktop')

await page.getByLabel('Years of experience').fill('-1')
await page.getByRole('button', { name: 'Save changes' }).click()
await page.getByText('Enter a whole number of years, 0 or more.').waitFor()
await scan('edit instructor validation error light desktop')

await page.reload()
await page.getByRole('heading', { level: 1, name: 'Edit instructor' }).waitFor()
await page.route('**/api/v1/instructors/*', (route) =>
  route.request().method() === 'PUT'
    ? route.fulfill({
        status: 500,
        contentType: 'application/problem+json',
        body: JSON.stringify({ status: 500 }),
      })
    : route.continue(),
)
await page.getByLabel('First name').fill('Maya Updated')
await page.getByRole('button', { name: 'Save changes' }).click()
await page.getByRole('alert').waitFor()
await scan('edit instructor save failure alert light desktop')
await page.unroute('**/api/v1/instructors/*')

await page.setViewportSize({ width: 390, height: 844 })
await page.emulateMedia({ colorScheme: 'light' })
await scan('edit instructor form light mobile')

await page.setViewportSize({ width: 1280, height: 1024 })
await page.emulateMedia({ colorScheme: 'dark' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('edit instructor form dark desktop')

await page.setViewportSize({ width: 390, height: 844 })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('edit instructor form dark mobile')

await page.goto(`${baseUrl}/instructors/00000000-0000-0000-0000-000000000999/edit`)
await page.getByRole('heading', { name: 'Instructor not found' }).waitFor()
await scan('edit instructor not found dark mobile')

lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} FAILED`}`)
writeFileSync(join(runDir, 'axe.log'), `${lines.join('\n')}\n`)
await browser.close()
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
