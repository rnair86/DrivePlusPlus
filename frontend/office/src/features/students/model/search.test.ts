import { describe, expect, it } from 'vitest'
import { studentListSearch } from './search'

describe('studentListSearch', () => {
  it.each(['0', '-1', 'abc', '1.5', '100001'])('reads page %s as the first page', (page) => {
    expect(studentListSearch.parse({ page })).toEqual({ q: '', page: 1 })
  })

  it('keeps a valid search', () => {
    expect(studentListSearch.parse({ q: 'ada', page: '3' })).toEqual({ q: 'ada', page: 3 })
  })
})
