import { afterEach, describe, expect, it } from 'vitest'
import { ApiError } from './errors'
import { queryClient } from './query-client'

afterEach(() => queryClient.clear())

async function calls(error: Error) {
  let count = 0
  await queryClient
    .fetchQuery({
      queryKey: [error.message],
      retryDelay: 0,
      queryFn: () => {
        count += 1
        throw error
      },
    })
    .catch(() => {})
  return count
}

describe('queryClient', () => {
  it.each([
    ['a 4xx answer', 1, new ApiError(422)],
    ['a server failure', 2, new ApiError(500)],
    ['a network failure', 2, new TypeError('Failed to fetch')],
  ])('reads %s: %i time(s) in total', async (_name, expected, error) => {
    expect(await calls(error)).toBe(expected)
  })

  it('does not retry writes', () => {
    expect(queryClient.getDefaultOptions().mutations?.retry ?? 0).toBe(0)
  })
})
