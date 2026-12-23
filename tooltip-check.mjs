// Reports which tooltip is showing after a menu or the drawer closes.
import { readFileSync } from 'node:fs'
import { pathToFileURL } from 'node:url'

const { chromium } = await import(pathToFileURL(process.argv[2]).href)
const { email, password } = JSON.parse(readFileSync(new URL('./creds.json', import.meta.url)))
const browser = await chromium.launch({ channel: 'chrome' })
const page = await browser.newPage({ baseURL: 'http://office.localhost:8000' })
await page.goto('/')
await page.getByLabel('Email').fill(email)
await page.getByLabel('Password').fill(password)
await page.getByRole('button', { name: 'Sign in' }).click()
await page.getByRole('heading', { name: 'Students' }).waitFor()

const report = async (step) => {
  await page.mouse.move(600, 600)
  await page.waitForTimeout(500)
  console.log(step, JSON.stringify(await page.getByRole('tooltip').allTextContents()))
}
await page.getByRole('button', { name: 'Colour mode' }).click()
await page.getByRole('menuitemradio', { name: 'Light' }).click()
await report('after choosing a mode with the mouse:')
await page.setViewportSize({ width: 390, height: 800 })
await page.getByRole('button', { name: 'Open navigation' }).click()
await page.getByRole('dialog').getByRole('link', { name: 'Students' }).click()
await report('after choosing a screen in the drawer:')
await browser.close()
