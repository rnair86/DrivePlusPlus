import { describe, expect, it } from 'vitest'
import { typeName } from './type-name'

describe('typeName', () => {
  it('writes a course type in sentence case', () => {
    expect(typeName('PRACTICAL')).toBe('Practical')
  })
})
