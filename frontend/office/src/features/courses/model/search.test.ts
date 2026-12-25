import { describe, expect, it } from 'vitest'
import { courseListSearch } from './search'

describe('courseListSearch', () => {
  it.each(['0', '-1', 'abc', '1.5', '100001'])('reads page %s as the first page', (page) => {
    expect(courseListSearch.parse({ page })).toEqual({ page: 1 })
  })

  it('keeps a valid page', () => {
    expect(courseListSearch.parse({ page: '3' })).toEqual({ page: 3 })
  })
})
