import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'

it('allows the inline theme script in the nginx content security policy', () => {
  // Browsers normalise newlines before hashing, and a Windows checkout has CRLF.
  const html = readFileSync('index.html', 'utf8').replaceAll('\r\n', '\n')
  const script = html.match(/<script>([\s\S]*?)<\/script>/)![1]!
  const hash = createHash('sha256').update(script).digest('base64')

  expect(readFileSync('nginx.conf', 'utf8')).toContain(`'sha256-${hash}'`)
})
