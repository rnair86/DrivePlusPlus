// Usage: node ac3.mjs <browser zone> [school zone]. TZ is set here because Git Bash does not pass it to Windows node.
const [zone, school] = process.argv.slice(2)
process.env.TZ = zone
if (school) process.env.VITE_SCHOOL_TIME_ZONE = school
const { createRequire } = await import('node:module')
const { pathToFileURL } = await import('node:url')
const require = createRequire(`${process.cwd()}/package.json`)
const { createServer } = await import(pathToFileURL(require.resolve('vite')).href)
const server = await createServer({ server: { middlewareMode: true }, logLevel: 'silent' })
const d = await server.ssrLoadModule('/src/shared/lib/dates.ts')
console.log(`TZ=${Intl.DateTimeFormat().resolvedOptions().timeZone} school=${d.schoolTimeZone} date=${d.formatDate('2026-07-12')} instant=${d.formatInstant('2026-07-12T13:30:00Z')}`)
await server.close()
