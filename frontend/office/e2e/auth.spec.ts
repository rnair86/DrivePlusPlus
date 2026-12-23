import AxeBuilder from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'

const email = process.env.E2E_ADMIN_EMAIL
const password = process.env.E2E_ADMIN_PASSWORD

test.beforeAll(() => {
  if (!email || !password) throw new Error('Set E2E_ADMIN_EMAIL and E2E_ADMIN_PASSWORD.')
})

async function expectAccessible(page: Page) {
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze()
  const serious = violations.filter(({ impact }) => impact === 'serious' || impact === 'critical')
  expect(serious).toEqual([])
}

async function chooseMode(page: Page, name: 'Light' | 'Dark' | 'System') {
  await page.getByRole('button', { name: 'Colour mode' }).click()
  await page.getByRole('menuitemradio', { name }).click()
  await expect(page.getByRole('menu')).toBeHidden()
}

test('signs in, stays signed in across a reload, and signs out', async ({ page }) => {
  const root = page.locator('html')
  const students = page.getByRole('heading', { name: 'Students' })
  const signIn = page.getByRole('heading', { name: 'Sign in' })

  await page.emulateMedia({ colorScheme: 'light' })
  await page.goto('/students')
  await expect(page).toHaveURL('/sign-in?next=%2Fstudents')
  await expect(signIn).toBeVisible()
  await expectAccessible(page)

  await page.emulateMedia({ colorScheme: 'dark' })
  await expect(root).toHaveAttribute('data-mode', 'dark')
  await expectAccessible(page)

  await page.getByLabel('Email').fill(email!)
  await page.getByLabel('Password').fill(password!)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(students).toBeVisible()

  await chooseMode(page, 'Light')
  await expect(root).toHaveAttribute('data-mode', 'light')
  await expectAccessible(page)

  await chooseMode(page, 'Dark')
  await expect(root).toHaveAttribute('data-mode', 'dark')
  await expectAccessible(page)

  await page.setViewportSize({ width: 1000, height: 800 })
  await expectAccessible(page)
  await page.setViewportSize({ width: 390, height: 800 })
  await page.getByRole('button', { name: 'Open navigation' }).click()
  await expectAccessible(page)
  await page.getByRole('dialog').getByRole('link', { name: 'Students' }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
  await page.setViewportSize({ width: 1280, height: 720 })

  // With the app's scripts held back, only the inline script in index.html can set the mode.
  await page.emulateMedia({ colorScheme: 'light' })
  await page.route('**/assets/*.js', (route) => route.abort())
  await page.reload()
  await expect(root).toHaveAttribute('data-mode', 'dark')
  await page.unroute('**/assets/*.js')

  const refresh = page.waitForResponse('**/api/v1/auth/refresh')
  await page.reload()
  expect((await refresh).status()).toBe(200)
  await expect(students).toBeVisible()

  await page.getByRole('button', { name: 'Account' }).click()
  await page.getByRole('menuitem', { name: 'Sign out' }).click()
  await expect(signIn).toBeVisible()

  await page.goto('/students')
  await expect(page).toHaveURL('/sign-in?next=%2Fstudents')
})
