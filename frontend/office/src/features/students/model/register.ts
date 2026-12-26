import { z } from 'zod'

export function isMinor(dateOfBirth: string, today: string): boolean {
  if (!dateOfBirth) return false
  const year = Number(today.slice(0, 4)) - 18
  return dateOfBirth > `${year}${today.slice(4)}`
}

export const nameRules = {
  firstName: z.string().trim().min(1, 'Enter a first name.'),
  lastName: z.string().trim().min(1, 'Enter a last name.'),
}

export const guardianMissing = 'Enter a guardian contact. Students under 18 need one.'

export function guardianRule(today: string) {
  const check = (v: { dateOfBirth: string; guardianContact: string }) =>
    !isMinor(v.dateOfBirth, today) || v.guardianContact.trim() !== ''
  const params = {
    path: ['guardianContact'],
    message: guardianMissing,
    // Object rules are skipped while any field is invalid; this one must show on blur.
    when: () => true,
  }
  return [check, params] as const
}

export const registerStudentSchema = (today: string) =>
  z
    .object({
      email: z.email('Enter a valid email address.'),
      password: z.string().min(8, 'Use at least 8 characters.'),
      ...nameRules,
      phone: z.string(),
      dateOfBirth: z.string(),
      guardianContact: z.string(),
    })
    .refine(...guardianRule(today))

export type RegisterStudentValues = z.input<ReturnType<typeof registerStudentSchema>>

export const orNull = (value: string) => value.trim() || null

export function toRegisterStudentPayload(values: RegisterStudentValues) {
  return {
    ...values,
    phone: orNull(values.phone),
    dateOfBirth: orNull(values.dateOfBirth),
    guardianContact: orNull(values.guardianContact),
  }
}
