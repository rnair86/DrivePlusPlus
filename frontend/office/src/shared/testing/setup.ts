import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll } from 'vitest'
import { server } from './server'

// Assertions expect US formats whatever the machine's locale is.
for (const name of ['DateTimeFormat', 'NumberFormat'] as const) {
  const Real = Intl[name] as new (locales?: string, options?: object) => object
  Object.assign(Intl, {
    [name]: function (locales?: string, options?: object) {
      return new Real(locales ?? 'en-US', options)
    },
  })
}

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => {
  cleanup()
  server.resetHandlers()
})
afterAll(() => server.close())
