async (page) => {
  const dir = 'D:/Projects/DrivePlusPlus/.playwright-mcp/dpp104/run2/'
  const out = []
  const log = (name, data) => out.push({ name, ...data })
  const shot = (n) => page.screenshot({ path: dir + n + '.png', fullPage: true })
  const posts = []
  const record = (r) => {
    if (r.method() === 'POST' && r.url().endsWith('/api/v1/courses')) posts.push(r.postDataJSON())
  }
  page.on('request', record)
  const stamp = Date.now()
  const f = (label) => page.getByLabel(label)
  const create = () => page.getByRole('button', { name: 'Create course' })
  const alert = () => page.getByRole('alert')
  const fill = async (title, price) => {
    await f('Title').fill(title)
    await f('Duration in hours').fill('20')
    await f('Price').fill(price)
  }
  const openForm = async () => {
    await page.getByRole('link', { name: 'Courses', exact: true }).first().click()
    await page.getByRole('link', { name: 'New course' }).first().click()
    await create().waitFor()
  }

  await page.setViewportSize({ width: 1280, height: 900 })
  await page.getByRole('link', { name: 'New course' }).first().waitFor()
  await shot('list-with-new-course')
  await page.getByRole('link', { name: 'New course' }).first().click()
  await create().waitFor()
  log('open form', { url: page.url() })
  await page.emulateMedia({ colorScheme: 'light' })
  await shot('form-desktop-light')
  await page.setViewportSize({ width: 390, height: 844 })
  await page.waitForTimeout(500)
  await shot('form-mobile-light')
  await page.setViewportSize({ width: 1280, height: 900 })
  await page.emulateMedia({ colorScheme: null })
  await shot('form-desktop')

  await f('Duration in hours').fill('20')
  await f('Price').fill('-5')
  await create().click()
  await page.getByText('Enter a title.').waitFor()
  await page.getByText('The price cannot be negative.').waitFor()
  log('empty title and negative price', {
    posts: posts.length,
    focused: await page.evaluate(() => document.activeElement.id),
  })
  await shot('field-errors')

  await fill(`Proof course ${stamp}`, '0')
  await f('Description').fill('Created by the DPP-104 live check.')
  await f('Course type').selectOption('PRACTICAL')
  await create().click()
  await page.getByRole('heading', { name: `Proof course ${stamp}` }).waitFor()
  await page.getByText('Course created.').waitFor()
  log('valid with price 0', { url: page.url(), posts: posts.slice() })
  await shot('course-page-after-create')
  await page.reload()
  await page.getByRole('heading', { name: `Proof course ${stamp}` }).waitFor()
  log('after reload', { main: (await page.locator('main').innerText()).replace(/\n+/g, ' | ') })

  await openForm()
  posts.length = 0
  await fill(`Proof double click ${stamp}`, '650.50')
  await create().dblclick()
  await page.getByRole('heading', { name: `Proof double click ${stamp}` }).waitFor()
  await page.waitForTimeout(1000)
  log('double click', { posts: posts.length })

  await openForm()
  posts.length = 0
  await fill(`Proof nul ${stamp}`, '10')
  await f('Description').fill('a\u0000b')
  const answered = page.waitForResponse((r) => r.request().method() === 'POST')
  await create().click()
  const response = await answered
  await alert().waitFor()
  log('real server rejection', {
    status: response.status(),
    type: (await response.json()).type,
    message: await alert().innerText(),
    sentNul: posts[0]?.description.includes('\u0000'),
    title: await f('Title').inputValue(),
  })
  await shot('server-rejected')

  await f('Description').fill('Kept after a failure.')
  await page.route('**/api/v1/courses', (route) =>
    route.request().method() === 'POST' ? route.abort('failed') : route.continue(),
  )
  await create().click()
  await page.getByText('The course was not saved.').waitFor()
  log('network failure', {
    message: await alert().innerText(),
    title: await f('Title').inputValue(),
    description: await f('Description').inputValue(),
    price: await f('Price').inputValue(),
    url: page.url(),
  })
  await shot('network-failure')
  await page.unroute('**/api/v1/courses')

  let release
  await page.route('**/api/v1/courses', async (route) => {
    if (route.request().method() !== 'POST') return route.continue()
    await new Promise((resolve) => (release = resolve))
    await route.abort('failed')
  })
  await create().click()
  await page.waitForTimeout(500)
  log('while sending', { disabled: await create().isDisabled() })
  await shot('sending')
  release()
  await page.getByText('The course was not saved.').waitFor()
  await page.unroute('**/api/v1/courses')

  await page.emulateMedia({ colorScheme: 'dark' })
  await page.setViewportSize({ width: 390, height: 844 })
  await page.waitForTimeout(500)
  const overflow = () =>
    page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  log('form 390 dark', { overflow: await overflow() })
  await shot('form-mobile-dark')
  await page.getByRole('link', { name: 'Cancel' }).click()
  await page.getByRole('link', { name: 'New course' }).first().waitFor()
  log('cancel, list 390 dark', { url: page.url(), overflow: await overflow() })
  await shot('list-mobile-dark')
  await page.emulateMedia({ colorScheme: null })
  await page.setViewportSize({ width: 1280, height: 900 })
  page.off('request', record)
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    page.evaluate((text) => {
      const link = document.createElement('a')
      link.href = URL.createObjectURL(new Blob([text], { type: 'text/plain' }))
      link.download = 'verify.log'
      link.click()
    }, out.map((entry) => JSON.stringify(entry)).join('\n') + '\n'),
  ])
  await download.saveAs(dir + 'verify.log')
  return out
}
