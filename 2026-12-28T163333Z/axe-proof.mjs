// DPP-114 axe accessibility proof for the batch page and Move session dialog.
import { createRequire } from 'node:module'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/114-office-move-session/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')
const AxeBuilder = require('@axe-core/playwright').default

const runDir = import.meta.dirname
const data = JSON.parse(readFileSync(join(runDir, 'proof-data.json'), 'utf8'))
const base = 'http://localhost:11173'
const batchUrl = `${base}/batches/${data.batch.id}`
const tags = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']

const browser = await chromium.launch()
const context = await browser.newContext({
  viewport: { width: 1280, height: 1024 },
  colorScheme: 'light',
})
const page = await context.newPage()
const creds = await fetch('http://127.0.0.1:11179/creds').then((response) => response.json())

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

await scan('batch page light desktop')
await page.getByRole('button', { name: 'Move session on 20 Apr 2027 at 2:00 PM' }).click()
const dialog = page.getByRole('dialog', { name: 'Move session' })
await dialog.waitFor()
await scan('move dialog light desktop')

await page.route('**/api/v1/batches/*/sessions/*', (route) =>
  route.request().method() === 'PUT'
    ? route.fulfill({
        status: 500,
        contentType: 'application/json',
        body: JSON.stringify({ status: 500 }),
      })
    : route.continue(),
)
await dialog.getByRole('button', { name: 'Move session' }).click()
await dialog.getByRole('alert').waitFor()
await scan('move dialog error light desktop')
await page.unroute('**/api/v1/batches/*/sessions/*')

await page.emulateMedia({ colorScheme: 'dark' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('move dialog error dark desktop')
await page.setViewportSize({ width: 390, height: 844 })
await scan('move dialog error dark mobile')
await page.emulateMedia({ colorScheme: 'light' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'light')
await scan('move dialog error light mobile')
await dialog.getByRole('button', { name: 'Cancel' }).click()
await dialog.waitFor({ state: 'detached' })
await scan('batch page light mobile')

await page.setViewportSize({ width: 1280, height: 1024 })
await page.emulateMedia({ colorScheme: 'dark' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('batch page dark desktop')

await browser.close()
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} VIOLATIONS`}`)
writeFileSync(join(runDir, 'axe.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
