// Signs in on office.localhost in each installed browser, reloads, and reports the refresh cookie.
import { readFileSync } from 'node:fs'
import puppeteer from 'puppeteer-core'

const { email, password } = JSON.parse(readFileSync('../creds.json', 'utf8'))
const base = 'http://office.localhost:8000'
const browsers = {
  chrome: ['chrome', 'C:/Program Files/Google/Chrome/Application/chrome.exe'],
  edge: ['chrome', 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'],
  firefox: ['firefox', 'C:/Program Files/Mozilla Firefox/firefox.exe'],
}

for (const [name, [browser, executablePath]] of Object.entries(browsers)) {
  const instance = await puppeteer.launch({ browser, executablePath, headless: true })
  try {
    console.log(`\n== ${name}: ${await instance.version()}`)
    const page = await instance.newPage()
    page.on('console', (m) => ['error', 'warn'].includes(m.type()) && console.log(`console ${m.type()}: ${m.text()}`))
    page.on('response', (r) => {
      const { pathname } = new URL(r.url())
      if (pathname.startsWith('/api/')) console.log(`${r.request().method()} ${pathname} ${r.status()}`)
    })
    const onStudents = () => page.waitForFunction(() => location.pathname === '/students', { timeout: 20000 })

    await page.goto(`${base}/students`, { waitUntil: 'networkidle0' })
    await page.type('input[type=email]', email)
    await page.type('input[type=password]', password)
    await page.click('button[type=submit]')
    await onStudents()

    const cookie = (await instance.cookies()).find((c) => c.name === 'dpp_refresh')
    console.log(
      'cookie:',
      cookie && JSON.stringify({ domain: cookie.domain, path: cookie.path, secure: cookie.secure, httpOnly: cookie.httpOnly, sameSite: cookie.sameSite }),
    )

    console.log('-- reload')
    const refresh = page.waitForResponse((r) => r.url().endsWith('/api/v1/auth/refresh'), { timeout: 20000 })
    await page.reload({ waitUntil: 'networkidle0' })
    console.log(`refresh after reload: ${(await refresh).status()}`)
    await onStudents()
    console.log(`path after reload: ${new URL(page.url()).pathname}`)
    await page.screenshot({ path: `../proof/${name}-after-reload.png` })
  } catch (error) {
    console.log(`FAILED: ${error.message}`)
    process.exitCode = 1
  } finally {
    await instance.close()
  }
}
