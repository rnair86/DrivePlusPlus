const { createRequire } = require('node:module')
const fs = require('node:fs')
const [office, envFile, outDir, courseId] = process.argv.slice(2)
const { chromium } = createRequire(office + '/package.json')('@playwright/test')
const env = Object.fromEntries(
  fs.readFileSync(envFile, 'utf8').split(/\r?\n/).filter((l) => l.includes('=') && !l.startsWith('#'))
    .map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1).replace(/^"|"$/g, '')]),
)
const base = 'http://localhost:11173'
;(async () => {
  const browser = await chromium.launch()
  const page = await browser.newPage({ viewport: { width: 1280, height: 800 } })
  const consoleErrors = []
  page.on('console', (m) => m.type() === 'error' && consoleErrors.push(m.text()))
  const patches = []
  page.on('request', (r) => r.method() === 'PATCH' && patches.push(r.postData()))
  const shot = (name) => page.screenshot({ path: `${outDir}/${name}.png`, fullPage: true })
  const button = (name) => page.getByRole('button', { name, exact: true })
  const say = (text) => console.log(text)

  await page.goto(`${base}/courses/${courseId}`)
  await page.getByLabel(/email/i).fill(env.ADMIN_USER_NAME)
  await page.getByLabel(/password/i).fill(env.ADMIN_PASSWORD)
  await page.getByRole('button', { name: /sign in/i }).click()

  await button('Deactivate course').waitFor()
  await shot('01-active')

  const seen = []
  page.on('request', (r) => r.url().includes('/api/') && seen.push(`> ${r.method()} ${r.url().slice(base.length)} body=${r.postDataBuffer()?.toString() ?? '-'}`))
  page.on('response', (r) => r.url().includes('/api/') && seen.push(`< ${r.status()} ${r.request().method()} ${r.url().slice(base.length)}`))
  await button('Deactivate course').dblclick()
  await button('Activate course').waitFor()
  await page.getByText('Inactive', { exact: true }).waitFor()
  await page.waitForTimeout(1500)
  say(seen.filter((l) => l.includes('/status')).join('\n'))
  await button('Activate course').click()
  await button('Deactivate course').waitFor()
  await browser.close()
})()
