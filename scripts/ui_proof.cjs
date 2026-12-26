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

  await button('Deactivate course').dblclick()
  await button('Activate course').waitFor()
  await page.getByText('Inactive', { exact: true }).waitFor()
  await page.getByText('Course deactivated.').first().waitFor()
  say('toast: Course deactivated.')
  await shot('02-inactive')
  say(`after double click: PATCH bodies ${JSON.stringify(patches)}`)

  await page.reload()
  await button('Activate course').waitFor()
  await page.getByText('Inactive', { exact: true }).waitFor()
  say('after reload: still inactive')

  await button('Activate course').focus()
  await page.keyboard.press('Enter')
  await button('Deactivate course').waitFor()
  say('activated again with the keyboard')

  let release
  const held = new Promise((resolve) => (release = resolve))
  await page.route('**/status', async (route) => {
    await held
    await route.fulfill({ status: 500, contentType: 'application/json', body: '{"status":500}' })
  })
  await button('Deactivate course').click()
  await page.locator('button:disabled', { hasText: /^Deactivate course$/ }).waitFor({ timeout: 5000 })
  say('while sending: the button is disabled')
  await shot('03-sending')
  release()
  await page.getByRole('alert').waitFor()
  say(`failure message: ${await page.getByRole('alert').textContent()}`)
  say(`after failure: still Active=${await page.getByText('Active', { exact: true }).isVisible()}, button enabled=${await button('Deactivate course').isEnabled()}`)
  await shot('04-failure')

  await page.setViewportSize({ width: 390, height: 844 })
  await shot('05-mobile-failure')
  say(`mobile horizontal overflow: ${await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth)}`)
  await page.unroute('**/status')
  await button('Deactivate course').click()
  await button('Activate course').waitFor()
  await page.getByText('Inactive', { exact: true }).waitFor()
  await shot('06-mobile-inactive')
  say(`alert cleared after success: ${(await page.getByRole('alert').count()) === 0}`)
  await button('Activate course').click()
  await button('Deactivate course').waitFor()
  say(`console errors: ${JSON.stringify(consoleErrors)}`)
  await browser.close()
})().catch((error) => {
  console.error(error.message)
  process.exit(1)
})
