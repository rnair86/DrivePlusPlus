// DPP-113 axe accessibility proof for both pages and the account status dialog.
import { createRequire } from 'node:module'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/113-office-suspend-reactivate-account/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')
const AxeBuilder = require('@axe-core/playwright').default

const runDir = import.meta.dirname
const base = 'http://localhost:11173'
const studentUrl = `${base}/students/42aed7c9-490f-48fe-8ce5-80e8e9d6a0c3`
const instructorUrl = `${base}/instructors/0195ca3a-dd01-42ed-bd3f-c3e03192aeba`
const tags = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']

const browser = await chromium.launch()
const context = await browser.newContext({
  viewport: { width: 1280, height: 1024 },
  colorScheme: 'light',
})
const page = await context.newPage()
const creds = await fetch('http://127.0.0.1:11179/creds').then((response) => response.json())

await page.goto(studentUrl)
await page.waitForFunction(
  () =>
    location.pathname.includes('sign-in') || Boolean(document.querySelector('h1')),
)
if (page.url().includes('/sign-in')) {
  await page.getByLabel('Email').fill(creds.email)
  await page.getByLabel('Password').fill(creds.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}
await page.getByRole('heading', { level: 1, name: 'Maya Thompson' }).waitFor()
await page.getByRole('button', { name: 'Suspend account' }).waitFor()

const lines = []
let failures = 0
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

await scan('student record active light desktop')
await page.getByRole('button', { name: 'Suspend account' }).click()
const studentDialog = page.getByRole('dialog', { name: 'Suspend Maya Thompson?' })
await studentDialog.waitFor()
await scan('student suspend dialog light desktop')

await page.route('**/api/v1/users/*/status', (route) =>
  route.request().method() === 'PATCH'
    ? route.fulfill({
        status: 500,
        contentType: 'application/json',
        body: JSON.stringify({ status: 500 }),
      })
    : route.continue(),
)
await studentDialog.getByRole('button', { name: 'Suspend account' }).click()
await studentDialog.getByRole('alert').waitFor()
await scan('student suspend dialog error light desktop')
await page.unroute('**/api/v1/users/*/status')

await page.emulateMedia({ colorScheme: 'dark' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('student suspend dialog error dark desktop')
await page.setViewportSize({ width: 390, height: 844 })
await scan('student suspend dialog error dark mobile')
await page.emulateMedia({ colorScheme: 'light' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'light')
await scan('student suspend dialog error light mobile')
await studentDialog.getByRole('button', { name: 'Cancel' }).click()
await studentDialog.waitFor({ state: 'detached' })
await scan('student record active light mobile')

await page.setViewportSize({ width: 1280, height: 1024 })
await page.goto(instructorUrl)
await page.getByRole('heading', { level: 1, name: 'Nora Bennett' }).waitFor()
await page.getByRole('button', { name: 'Suspend account' }).waitFor()
await scan('instructor detail active light desktop')
await page.getByRole('button', { name: 'Suspend account' }).click()
const instructorDialog = page.getByRole('dialog', { name: 'Suspend Nora Bennett?' })
await instructorDialog.waitFor()
await scan('instructor suspend dialog light desktop')
await instructorDialog.getByRole('button', { name: 'Cancel' }).click()
await instructorDialog.waitFor({ state: 'detached' })

await browser.close()
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} VIOLATIONS`}`)
writeFileSync(join(runDir, 'axe.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
