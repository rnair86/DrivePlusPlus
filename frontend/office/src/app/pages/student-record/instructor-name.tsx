import { useQuery } from '@tanstack/react-query'
import { instructorDetailQuery } from '@/features/instructors/api/queries'

export function InstructorName({ id }: { id: string }) {
  const { data, error } = useQuery(instructorDetailQuery(id))
  if (data) return `${data.firstName} ${data.lastName}`
  return error ? 'Name not loaded' : 'Loading…'
}
