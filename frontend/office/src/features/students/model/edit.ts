import { z } from 'zod'
import { guardianRule, nameRules, orNull } from './register'

type StoredStudent = {
  firstName: string
  lastName: string
  phone: string | null
  dateOfBirth: string | null
  guardianContact: string | null
  licenseStage: 'LEARNER' | 'PROVISIONAL' | 'FULL'
}

export const editStudentSchema = (today: string, storedDateOfBirth: string | null) =>
  z
    .object({
      ...nameRules,
      phone: z.string(),
      // The API keeps the stored date when sent null, so blanking it would change nothing.
      dateOfBirth: storedDateOfBirth ? z.string().min(1, 'Enter a date of birth.') : z.string(),
      guardianContact: z.string(),
      licenseStage: z.enum(['LEARNER', 'PROVISIONAL', 'FULL']),
    })
    .refine(...guardianRule(today))

export type EditStudentValues = z.input<ReturnType<typeof editStudentSchema>>

export const toEditStudentValues = (student: StoredStudent): EditStudentValues => ({
  firstName: student.firstName,
  lastName: student.lastName,
  phone: student.phone ?? '',
  dateOfBirth: student.dateOfBirth ?? '',
  guardianContact: student.guardianContact ?? '',
  licenseStage: student.licenseStage,
})

export function toUpdateStudentPayload(values: EditStudentValues) {
  return {
    ...values,
    phone: orNull(values.phone),
    dateOfBirth: orNull(values.dateOfBirth),
    guardianContact: orNull(values.guardianContact),
  }
}
