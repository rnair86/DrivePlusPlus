// DPP-111 axe accessibility proof for the batch page and cancel session dialog.
import { createRequire } from 'node:module'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/111-office-cancel-session/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')
const AxeBuilder = require('@axe-core/playwright').default

const runDir = import.meta.dirname
const batchUrl = 'http://localhost:11173/batches/2523a345-398d-4ebb-a665-0ae5c1220d97'
const tags = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']

const browser = await chromium.launch()
const context = await browser.newContext({ viewport: { width: 1280, height: 1024 }, colorScheme: 'light' })
const page = await context.newPage()
const creds = await fetch('http://127.0.0.1:11179/creds').then((response) => response.json())

await page.goto(batchUrl)
await page.waitForFunction(
  () =>
    location.pathname.includes('sign-in') || Boolean(document.querySelector('table[aria-label="Sessions"]')),
)
if (page.url().includes('/sign-in')) {
  await page.getByLabel('Email').fill(creds.email)
  await page.getByLabel('Password').fill(creds.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}
await page.getByRole('table', { name: 'Sessions' }).waitFor()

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

const trigger = page.getByRole('button', { name: 'Cancel session on 4 Mar 2027 at 10:00 AM' })
const dialog = page.getByRole('dialog', { name: 'Cancel session?' })
await trigger.click()
await dialog.waitFor()
await scan('cancel session dialog light desktop')

await page.route('**/api/v1/batches/*/sessions/*', (route) =>
  route.request().method() === 'DELETE'
    ? route.fulfill({
        status: 409,
        contentType: 'application/json',
        body: JSON.stringify({ status: 409, type: 'urn:dpp:session-not-planned' }),
      })
    : route.continue(),
)
await dialog.getByRole('button', { name: 'Cancel session' }).click()
await dialog.getByRole('alert').waitFor()
await scan('cancel session dialog not-planned error light')
await page.unroute('**/api/v1/batches/*/sessions/*')
await dialog.getByRole('button', { name: 'Keep session' }).click()
await dialog.waitFor({ state: 'detached' })

await trigger.click()
await dialog.waitFor()
await page.emulateMedia({ colorScheme: 'dark' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('cancel session dialog dark desktop')

await page.setViewportSize({ width: 390, height: 844 })
await scan('cancel session dialog dark mobile')
await page.emulateMedia({ colorScheme: 'light' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'light')
await scan('cancel session dialog light mobile')

await browser.close()
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} VIOLATIONS`}`)
writeFileSync(join(runDir, 'axe.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
