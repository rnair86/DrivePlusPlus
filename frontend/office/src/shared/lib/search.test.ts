import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import { parseSearch } from './search'

const schema = z.object({
  q: z.string().catch(''),
  page: z.coerce.number().int().min(1).catch(1),
})

describe('parseSearch', () => {
  it('reads and converts address values', () => {
    expect(parseSearch(schema, new URLSearchParams('q=ann&page=3'))).toEqual({ q: 'ann', page: 3 })
  })

  it('falls back on missing or bad values', () => {
    expect(parseSearch(schema, new URLSearchParams('page=abc'))).toEqual({ q: '', page: 1 })
  })
})
