import { z } from 'zod'

// The server stores years in a 32-bit INT.
const maxYears = 2_147_483_647
const invalidYears = 'Enter a whole number of years, 0 or more.'

export const instructorSchema = z.object({
  email: z.email('Enter a valid email address.'),
  password: z.string().min(8, 'Use at least 8 characters.'),
  firstName: z.string().trim().min(1, 'Enter a first name.'),
  lastName: z.string().trim().min(1, 'Enter a last name.'),
  phone: z.string(),
  licenseCertNumber: z.string(),
  yearsExperience: z
    .string()
    .trim()
    .regex(/^\d+$/, { error: invalidYears })
    .refine((value) => Number(value) <= maxYears, invalidYears),
  specialties: z.string(),
  vehicleAssigned: z.string(),
})

export type InstructorValues = z.input<typeof instructorSchema>

export function splitSpecialties(value: string) {
  return value
    .split(',')
    .map((specialty) => specialty.trim())
    .filter(Boolean)
}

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
