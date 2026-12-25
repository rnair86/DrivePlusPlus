import { describe, expect, it } from 'vitest'
import { instructorListSearch } from './search'

describe('instructorListSearch', () => {
  it.each(['0', '-1', 'abc', '1.5', '100001'])('reads page %s as the first page', (page) => {
    expect(instructorListSearch.parse({ page })).toEqual({ q: '', page: 1 })
  })

  it('keeps a valid search', () => {
    expect(instructorListSearch.parse({ q: 'ada', page: '3' })).toEqual({ q: 'ada', page: 3 })
  })
})
