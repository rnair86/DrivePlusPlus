import { AccountStatusAction } from '@/features/accounts/ui/account-status-dialog'
import { InstructorPage } from '@/features/instructors/ui/instructor-page'

export function Component() {
  return (
    <InstructorPage
      action={(instructor) => (
        <AccountStatusAction
          userId={instructor.userId}
          name={`${instructor.firstName} ${instructor.lastName}`}
          status={instructor.status}
          queryKey={['instructors']}
        />
      )}
    />
  )
}
