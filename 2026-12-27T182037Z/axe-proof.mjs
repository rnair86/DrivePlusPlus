// DPP-110 axe accessibility proof for the batch page and Add session dialog.
import { createRequire } from 'node:module'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'

const require = createRequire(
  'D:/Projects/DrivePlusPlus/.worktrees/110-office-add-session/frontend/office/package.json',
)
const { chromium } = require('@playwright/test')
const AxeBuilder = require('@axe-core/playwright').default

const runDir = import.meta.dirname
const base = 'http://localhost:11173'
const batchUrl = `${base}/batches/07198fc0-928d-4ec6-9714-a15ae3eff91b`
const tags = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']

const browser = await chromium.launch()
const context = await browser.newContext({ viewport: { width: 1280, height: 1024 }, colorScheme: 'light' })
const page = await context.newPage()
const creds = await fetch('http://127.0.0.1:11179/creds').then((response) => response.json())

await page.goto(batchUrl)
await page.waitForURL(/sign-in/)
await page.getByLabel('Email').fill(creds.email)
await page.getByLabel('Password').fill(creds.password)
await page.getByRole('button', { name: 'Sign in' }).click()
await page.getByRole('heading', { level: 1 }).waitFor()

const lines = []
let failures = 0
async function scan(name) {
  const results = await new AxeBuilder({ page }).withTags(tags).analyze()
  lines.push(`${name}: violations=${results.violations.length} passes=${results.passes.length}`)
  for (const violation of results.violations) {
    failures += 1
    lines.push(`  ${violation.id}: ${violation.help} (${violation.nodes.length} nodes)`)
    for (const node of violation.nodes) {
      lines.push(`    target=${JSON.stringify(node.target)} html=${node.html}`)
      lines.push(`    summary=${node.failureSummary?.replace(/\n/g, ' ')}`)
    }
  }
}

await scan('batch page light desktop')
await page.getByRole('button', { name: 'Add session' }).click()
const dialog = page.getByRole('dialog', { name: 'Add session' })
await dialog.waitFor()
await page.evaluate(() => Promise.all(document.getAnimations().map((a) => a.finished.catch(() => {}))))
await scan('add session dialog light desktop')
await dialog.getByRole('button', { name: 'Add session' }).click()
await dialog.getByText('Enter a date.').waitFor()
await scan('add session dialog validation errors light')

await page.emulateMedia({ colorScheme: 'dark' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'dark')
await scan('add session dialog dark')

await page.setViewportSize({ width: 390, height: 844 })
await scan('add session dialog dark mobile')
await page.emulateMedia({ colorScheme: 'light' })
await page.waitForFunction(() => document.documentElement.dataset.mode === 'light')
await scan('add session dialog light mobile')

await browser.close()
lines.push(`RESULT ${failures === 0 ? 'ALL PASSED' : `${failures} VIOLATIONS`}`)
writeFileSync(join(runDir, 'axe.log'), `${lines.join('\n')}\n`)
console.log(lines.join('\n'))
process.exit(failures === 0 ? 0 : 1)
