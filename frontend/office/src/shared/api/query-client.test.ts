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
    ['a 4xx answer', new ApiError(422), 1],
    ['a server failure', new ApiError(500), 2],
    ['a network failure', new TypeError('Failed to fetch'), 2],
  ])('reads %s %#: that many times', async (_name, error, expected) => {
    expect(await calls(error)).toBe(expected)
  })

  it('does not retry writes', () => {
    expect(queryClient.getDefaultOptions().mutations?.retry ?? 0).toBe(0)
  })
})
