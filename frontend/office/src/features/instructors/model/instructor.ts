import { z } from 'zod'

// The server stores years in a 32-bit INT and each specialty in a VARCHAR(50) unique per instructor.
const maxYears = 2_147_483_647
const maxSpecialtyLength = 50
const invalidYears = 'Enter a whole number of years, 0 or more.'

export function splitSpecialties(value: string) {
  const items = value
    .split(',')
    .map((specialty) => specialty.trim())
    .filter(Boolean)
  return [...new Set(items)]
}

const profileRules = {
  firstName: z.string().trim().min(1, 'Enter a first name.'),
  lastName: z.string().trim().min(1, 'Enter a last name.'),
  phone: z.string(),
  licenseCertNumber: z.string(),
  yearsExperience: z
    .string()
    .trim()
    .regex(/^\d+$/, { error: invalidYears })
    .refine((value) => Number(value) <= maxYears, invalidYears),
  specialties: z
    .string()
    .refine(
      (value) => splitSpecialties(value).every((item) => item.length <= maxSpecialtyLength),
      'Use at most 50 characters per specialty.',
    ),
  vehicleAssigned: z.string(),
}

export const instructorSchema = z.object({
  email: z.email('Enter a valid email address.'),
  password: z.string().min(8, 'Use at least 8 characters.').max(128, 'Use at most 128 characters.'),
  ...profileRules,
})

export const editInstructorSchema = z.object(profileRules)

export type InstructorValues = z.input<typeof instructorSchema>
export type InstructorProfileValues = z.input<typeof editInstructorSchema>

const orNull = (value: string) => value.trim() || null

export function toRegisterInstructorPayload(values: InstructorValues) {
  const instructor = instructorSchema.parse(values)
  return {
    email: instructor.email,
    password: instructor.password,
    firstName: instructor.firstName,
    lastName: instructor.lastName,
    phone: orNull(instructor.phone),
    licenseCertNumber: orNull(instructor.licenseCertNumber),
    yearsExperience: Number(instructor.yearsExperience),
    specialties: splitSpecialties(instructor.specialties),
    vehicleAssigned: orNull(instructor.vehicleAssigned),
  }
}

type StoredInstructor = {
  firstName: string
  lastName: string
  phone: string | null
  licenseCertNumber: string | null
  yearsExperience: number
  specialties: string[]
  vehicleAssigned: string | null
}

export const toEditInstructorValues = (instructor: StoredInstructor): InstructorProfileValues => ({
  firstName: instructor.firstName,
  lastName: instructor.lastName,
  phone: instructor.phone ?? '',
  licenseCertNumber: instructor.licenseCertNumber ?? '',
  yearsExperience: String(instructor.yearsExperience),
  specialties: instructor.specialties.join(', '),
  vehicleAssigned: instructor.vehicleAssigned ?? '',
})

export function toUpdateInstructorPayload(values: InstructorProfileValues) {
  const instructor = editInstructorSchema.parse(values)
  return {
    firstName: instructor.firstName,
    lastName: instructor.lastName,
    phone: orNull(instructor.phone),
    specialties: splitSpecialties(instructor.specialties),
    vehicleAssigned: orNull(instructor.vehicleAssigned),
    // The API keeps the stored license when this is null; an empty string clears it.
    licenseCertNumber: instructor.licenseCertNumber.trim(),
    yearsExperience: Number(instructor.yearsExperience),
  }
}
