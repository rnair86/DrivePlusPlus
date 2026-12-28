// Serves the local admin test credentials to the localhost dev origin for browser sign-in.
// Reads the gitignored repo .env at request time so no secret is written to disk here.
import { readFileSync } from 'node:fs'

const envPath = 'D:\\Projects\\DrivePlusPlus\\.env'
const env = {}
for (const line of readFileSync(envPath, 'utf8').split(/\r?\n/)) {
  const match = line.match(/^([^=]+)=(.*)$/)
  if (match) env[match[1]] = match[2]
}

Bun.serve({
  hostname: '127.0.0.1',
  port: 11179,
  fetch(request) {
    if (new URL(request.url).pathname !== '/creds') return new Response('not found', { status: 404 })
    return Response.json(
      { email: env.ADMIN_USER_NAME, password: env.ADMIN_PASSWORD },
      { headers: { 'Access-Control-Allow-Origin': '*' } },
    )
  },
})
console.log('cred helper listening on 127.0.0.1:11179')
