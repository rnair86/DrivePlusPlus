import { CircleAlert } from 'lucide-react'
import { useRef } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import { useRegisterInstructor } from '../api/mutations'
import { toRegisterInstructorPayload } from '../model/instructor'
import { InstructorForm } from './instructor-form'

function failureMessage(error: Error) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:email-already-registered') {
    return 'A user with this email already exists.'
  }
  if (status === 400) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return 'The instructor was not saved. Check your connection and try again.'
}

export function Component() {
  const navigate = useNavigate()
  const registration = useRegisterInstructor()
  // A second submit can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)

  return (
    <main className="p-4 md:p-6">
      <div className="flex max-w-140 flex-col gap-6">
        <h1 className="text-2xl font-semibold">Register instructor</h1>
        <InstructorForm
          submitLabel="Register instructor"
          cancelTo="/instructors"
          pending={registration.isPending}
          failure={
            registration.error && (
              <p
                role="alert"
                className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
              >
                <CircleAlert aria-hidden className="size-4 shrink-0" />
                {failureMessage(registration.error)}
              </p>
            )
          }
          onSubmit={(values) => {
            if (sending.current) return
            sending.current = true
            registration.mutate(toRegisterInstructorPayload(values), {
              onSuccess: ({ userId }) => {
                toast.success(`${values.firstName} ${values.lastName} registered.`)
                void navigate(`/instructors/${userId}`)
              },
              onError: () => {
                sending.current = false
              },
            })
          }}
        />
      </div>
    </main>
  )
}
