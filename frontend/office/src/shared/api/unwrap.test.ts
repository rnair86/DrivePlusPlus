import { http, HttpResponse } from 'msw/http'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server } from '../testing/server'
import { setApiFetch, userApi } from './clients'
import { ApiError } from './errors'
import { unwrap } from './unwrap'

// The contract marks the optional filters as required and nullable; nulls are left off the address.
const students = () =>
  userApi.GET('/api/v1/students', { params: { query: { q: null, page: null, size: null } } })
const respond = (response: Response) => server.use(http.get('*/api/v1/students', () => response))

afterEach(() => setApiFetch((request) => fetch(request)))

describe('unwrap', () => {
  it('returns the data', async () => {
    respond(HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0 }))
    const page = unwrap(await students())
    expect(page.totalElements).toBe(0)
  })

  it('returns nothing for 204', async () => {
    respond(new HttpResponse(null, { status: 204 }))
    expect(unwrap(await students())).toBeUndefined()
  })

  it('throws the status and ProblemDetail', async () => {
    respond(HttpResponse.json({ status: 409, title: 'Conflict' }, { status: 409 }))
    const result = await students()
    expect(() => unwrap(result)).toThrow(ApiError)
    expect(() => unwrap(result)).toThrow(
      expect.objectContaining({ status: 409, problem: { status: 409, title: 'Conflict' } }),
    )
  })

  it.each([
    [401, null],
    [400, 'Bad Request'],
  ])('throws %i without a ProblemDetail', async (status, body) => {
    respond(new HttpResponse(body, { status }))
    const result = await students()
    expect(() => unwrap(result)).toThrow(expect.objectContaining({ status, problem: undefined }))
  })
})

describe('api clients', () => {
  it('send requests to the app origin through the pluggable fetch', async () => {
    const seen: string[] = []
    setApiFetch(async (request) => {
      seen.push(request.url)
      return Response.json({})
    })
    await students()
    expect(seen).toEqual([`${window.location.origin}/api/v1/students`])
  })

  it('fails a test on a request nothing handles', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    // A plain network failure also rejects, so check that MSW's error strategy caused it.
    await expect(students()).rejects.toMatchObject({
      cause: { message: expect.stringContaining('"error" strategy') },
    })
  })
})
