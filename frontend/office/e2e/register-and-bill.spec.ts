import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { expect, test } from '@playwright/test'
import { format, parseISO } from 'date-fns'
import { expectAccessibleInBothModes } from './accessibility'

const email = process.env.E2E_ADMIN_EMAIL
const password = process.env.E2E_ADMIN_PASSWORD

let seeded: { courseTitle: string; instructorName: string; batchStartDate: string }

test.beforeAll(() => {
  if (!email || !password) throw new Error('Set E2E_ADMIN_EMAIL and E2E_ADMIN_PASSWORD.')
  const script = fileURLToPath(new URL('../scripts/seed.mjs', import.meta.url))
  // Bun, as `pnpm seed` uses: Node's fetch on Windows does not resolve *.localhost names.
  const output = execFileSync('bun', [script], {
    encoding: 'utf8',
    env: {
      ...process.env,
      BASE_URL: test.info().project.use.baseURL,
      DPP_BOOTSTRAP_ADMIN_EMAIL: email,
      DPP_BOOTSTRAP_ADMIN_PASSWORD: password,
    },
  })
  seeded = JSON.parse(output)
})

test('registers a student, enrols them and records their payment', async ({ page }) => {
  // The invoice is made from a message, so it can take a while.
  test.setTimeout(90_000)
  const run = Date.now()
  const student = { name: `Phase One${run}`, email: `phase1.student.${run}@example.test` }

  await page.goto('/sign-in')
  await page.getByLabel('Email').fill(email!)
  await page.getByLabel('Password').fill(password!)
  await page.getByRole('button', { name: 'Sign in' }).click()

  await expect(page.getByRole('heading', { name: 'Students' })).toBeVisible()
  const list = page.getByRole('table', { name: 'Students' })
  await expect(
    list.or(page.getByRole('status').filter({ hasText: 'No students yet.' })),
  ).toBeVisible()
  await expectAccessibleInBothModes(page)
  await page.getByRole('link', { name: 'Register student' }).first().click()

  await expect(page.getByRole('heading', { name: 'Register student' })).toBeVisible()
  await expectAccessibleInBothModes(page)
  await page.getByLabel('First name').fill('Phase')
  await page.getByLabel('Last name').fill(`One${run}`)
  await page.getByLabel('Email').fill(student.email)
  await page.getByLabel('Temporary password').fill(`Temporary-${run}`)
  await page.getByRole('button', { name: 'Register student' }).click()

  await expect(page).toHaveURL(/\/students\/[0-9a-f-]+\/enrol$/)
  // The price sets the course apart from one of the same name that was edited since.
  const course = new RegExp(`^${seeded.courseTitle} .*\\$450\\.00$`)
  await page.getByRole('radio', { name: course }).check()
  // The batch the seed returned: an older one with seats left may still be listed.
  const startDate = format(parseISO(seeded.batchStartDate), 'd MMM yyyy')
  const batch = page.getByRole('radio', {
    name: new RegExp(`^${startDate} .* ${seeded.instructorName}$`),
    disabled: false,
  })
  const batchRow = page.getByRole('row').filter({ has: batch })
  await expect(batchRow).toContainText(seeded.instructorName)
  // Seats left is the only cell that holds a bare number.
  await expect(batchRow.getByRole('cell', { name: /^[1-9]\d*$/ })).toBeVisible()
  await batch.check()
  await expectAccessibleInBothModes(page)
  await page.getByRole('button', { name: 'Enrol student' }).click()

  await expect(page).toHaveURL(/\/students\/[0-9a-f-]+$/)
  const invoice = page
    .getByRole('region', { name: 'Invoice table' })
    .getByRole('row')
    .filter({ hasText: '$450.00' })
  await expect(invoice).toContainText('Pending', { timeout: 30_000 })
  await expect(
    page.getByRole('status').filter({ hasText: 'Invoice is being created' }),
  ).toBeHidden()
  // Every card has its content, so the audit does not run on skeletons.
  const enrolments = page.getByRole('region', { name: 'Enrolments' })
  await expect(enrolments).toContainText(seeded.courseTitle)
  await expect(enrolments).toContainText(seeded.instructorName)
  await expect(page.getByRole('region', { name: 'Appointments' })).toContainText(
    'No appointments yet.',
  )
  await expect(page.getByRole('region', { name: 'Tests' })).toContainText('No tests scheduled yet.')
  await expectAccessibleInBothModes(page)

  await invoice.getByRole('button', { name: /^Record payment/ }).click()
  const dialog = page.getByRole('dialog', { name: 'Record payment' })
  await dialog.getByLabel('Amount').fill('450.00')
  await dialog.getByLabel('Method').selectOption({ label: 'Cash' })
  await expectAccessibleInBothModes(page)
  await dialog.getByRole('button', { name: 'Record payment' }).click()

  await expect(dialog).toBeHidden()
  // The third cell is the balance. The paid cell also reads $0.00 until the row refreshes.
  await expect(invoice.getByRole('cell').nth(2)).toHaveText('$0.00')
  await expect(invoice.getByRole('cell', { name: 'Paid', exact: true })).toBeVisible()

  await page.getByRole('link', { name: 'Students' }).click()
  await page.getByRole('searchbox', { name: 'Search by name or email' }).fill(student.email)
  const found = page.getByRole('row').filter({ hasText: student.email })
  await expect(found.getByRole('link', { name: student.name })).toBeVisible()
})
