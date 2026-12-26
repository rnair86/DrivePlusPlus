import { useRef } from 'react'
import type { FieldValues, Path, Resolver, UseFormReturn } from 'react-hook-form'

type DatedValues = FieldValues & { dateOfBirth: string; guardianContact: string }

/** The date of birth input: what it holds is checked, and it re-checks the guardian rule. */
export function useDateOfBirth<T extends DatedValues>() {
  const input = useRef<HTMLInputElement | null>(null)

  // A half-typed date reads as empty, so only the input itself knows it is wrong.
  const checked =
    (validate: Resolver<T>): Resolver<T> =>
    async (...args) => {
      const result = await validate(...args)
      if (input.current?.validity.valid !== false) return result
      const dateOfBirth = { type: 'date', message: 'Enter a valid date of birth.' }
      return { values: {}, errors: Object.assign({ ...result.errors }, { dateOfBirth }) }
    }

  // Call from the JSX: fields are focused on error in the order they were registered.
  const register = ({ register, getFieldState, trigger }: UseFormReturn<T>) => {
    const guardian = 'guardianContact' as Path<T>
    const { ref, ...field } = register('dateOfBirth' as Path<T>, {
      onChange: () => {
        const { isTouched, error } = getFieldState(guardian)
        if (isTouched || error) void trigger(guardian)
      },
    })
    return {
      ...field,
      ref: (element: HTMLInputElement | null) => {
        ref(element)
        input.current = element
      },
    }
  }

  return { checked, register }
}
