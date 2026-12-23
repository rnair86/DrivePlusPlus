// Screenshots the office shell at each layout width and checks keyboard use.
import { readFileSync } from 'node:fs'
import { pathToFileURL } from 'node:url'

const { chromium } = await import(pathToFileURL(process.argv[2]).href)
const { email, password } = JSON.parse(readFileSync(new URL('./creds.json', import.meta.url)))
const out = new URL('./proof/run2/', import.meta.url)
const shot = (page, name) => page.screenshot({ path: new URL(`${name}.png`, out).pathname.slice(1) })

const browser = await chromium.launch({ channel: 'chrome' })
const page = await browser.newPage({ baseURL: 'http://office.localhost:8000', colorScheme: 'light' })
const problems = []
page.on('console', (m) => ['error', 'warning'].includes(m.type()) && problems.push(m.text()))

await page.setViewportSize({ width: 1440, height: 900 })
await page.goto('/')
await page.getByLabel('Email').fill(email)
await page.getByLabel('Password').fill(password)
await page.getByRole('button', { name: 'Sign in' }).click()
await page.getByRole('heading', { name: 'Students' }).waitFor()
console.log('after sign-in from /:', new URL(page.url()).pathname)
problems.length = 0

const report = async (name) => {
  await page.waitForTimeout(300)
  const size = await page.evaluate(() => ({
    overflow: document.documentElement.scrollWidth > innerWidth,
    sidebar: Math.round(document.querySelector('aside').getBoundingClientRect().width),
  }))
  console.log(name, JSON.stringify(size))
  await shot(page, name)
}

await report('desktop-light')
await page.getByRole('button', { name: 'Account' }).click()
await page.waitForTimeout(300)
await shot(page, 'desktop-account-menu')
await page.keyboard.press('Escape')
await page.getByRole('button', { name: 'Colour mode' }).focus()
await page.keyboard.press('Enter')
await page.waitForTimeout(300)
await shot(page, 'desktop-mode-menu')
await page.keyboard.press('ArrowDown')
await page.keyboard.press('Enter')
console.log('keyboard chose mode:', await page.getAttribute('html', 'data-mode'))
await report('desktop-dark')

await page.setViewportSize({ width: 1000, height: 800 })
await page.getByRole('link', { name: 'Students' }).hover()
await page.getByRole('tooltip').waitFor()
await report('tablet-rail-tooltip')

await page.setViewportSize({ width: 390, height: 800 })
await page.mouse.move(300, 500)
await report('phone')
await page.getByRole('button', { name: 'Open navigation' }).click()
await report('phone-drawer')
await page.getByRole('dialog').getByRole('link', { name: 'Students' }).click()
console.log('drawer closed after choosing:', (await page.getByRole('dialog').count()) === 0)

await page.goto('/nowhere')
await page.getByRole('heading', { name: 'Page not found' }).waitFor()
await page.setViewportSize({ width: 1440, height: 900 })
await report('desktop-not-found')
console.log('console problems:', JSON.stringify(problems))
await browser.close()
