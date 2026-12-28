import { zodResolver } from '@hookform/resolvers/zod'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { Dialog } from 'radix-ui'
import { useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/course'
import { cn } from '@/shared/lib/utils'
import { Button } from '@/shared/ui/button'
import { Field } from '@/shared/ui/field'
import { useAddSession, useMoveSession } from '../api/mutations'
import {
  moveSessionSchema,
  sessionSchema,
  toAddSessionPayload,
  toMoveSessionPayload,
  type SessionValues,
} from '../model/session'

type Batch = Pick<components['schemas']['BatchResponse'], 'id' | 'startDate' | 'endDate'>
type Session = components['schemas']['SessionResponse']

function failureMessage(error: Error, moving: boolean) {
  const { status, problem } = error instanceof ApiError ? error : {}
  if (problem?.type === 'urn:dpp:session-outside-batch') {
    return 'Date must be within the batch dates.'
  }
  if (problem?.type === 'urn:dpp:invalid-session-interval') {
    return 'End time must be after the start time.'
  }
  if (moving && problem?.type === 'urn:dpp:session-not-planned') {
    return 'This session is no longer planned.'
  }
  if (status === 404) return moving ? 'This session was not found.' : 'This batch was not found.'
  if (status === 400 || status === 409 || status === 422) return 'Something went wrong. Try again.'
  if (status === 403) return 'You do not have access to this.'
  return moving
    ? 'The session was not moved. Check your connection and try again.'
    : 'The session was not added. Check your connection and try again.'
}

/** Mount it to open: each opening starts with a fresh form. Pass session to move it. */
export function SessionDialog({
  batch,
  session,
  onClose,
  focusAfterClose,
}: {
  batch: Batch
  session?: Session
  onClose: () => void
  focusAfterClose?: () => void
}) {
  const addition = useAddSession(batch.id)
  const movement = useMoveSession(batch.id)
  const moving = Boolean(session)
  const change = session ? movement : addition
  // A second submit can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)
  const [opener] = useState(() => document.activeElement as HTMLElement | null)
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<SessionValues>({
    resolver: zodResolver(session ? moveSessionSchema(batch) : sessionSchema(batch), undefined, {
      raw: true,
    }),
    mode: 'onTouched',
    defaultValues: session
      ? {
          sessionDate: session.sessionDate,
          startTime: session.startTime,
          endTime: session.endTime,
          location: session.location ?? '',
        }
      : { sessionDate: '', startTime: '', endTime: '', location: '' },
  })
  const pending = change.isPending
  const title = moving ? 'Move session' : 'Add session'

  function close() {
    if (pending) return
    onClose()
  }

  const submit = handleSubmit((values) => {
    if (sending.current) return
    sending.current = true
    if (session) {
      movement.mutate(
        { sessionId: session.id, body: toMoveSessionPayload(batch, values) },
        {
          onSuccess: () => {
            toast.success('Session moved.')
            onClose()
          },
          onError: () => {
            sending.current = false
          },
        },
      )
      return
    }
    addition.mutate(toAddSessionPayload(batch, values), {
      onSuccess: () => {
        toast.success('Session added.')
        onClose()
      },
      onError: () => {
        sending.current = false
      },
    })
  })

  return (
    <Dialog.Root open onOpenChange={(open) => !open && close()}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-40 bg-black/45 data-[state=open]:animate-in data-[state=open]:fade-in-0 dark:bg-black/65" />
        <Dialog.Content
          aria-describedby={undefined}
          onCloseAutoFocus={(event) => {
            event.preventDefault()
            if (opener?.isConnected) opener.focus()
            else focusAfterClose?.()
          }}
          className="fixed top-1/2 left-1/2 z-50 flex max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-md -translate-x-1/2 -translate-y-1/2 flex-col gap-5 overflow-y-auto overscroll-contain rounded-lg bg-popover p-6 text-popover-foreground shadow-[0_12px_32px_rgb(0_0_0/0.18)] data-[state=open]:animate-in data-[state=open]:duration-180 data-[state=open]:fade-in-0 data-[state=open]:motion-safe:zoom-in-95 dark:border dark:shadow-none"
        >
          <Dialog.Title className="text-xl font-semibold">{title}</Dialog.Title>
          <form noValidate onSubmit={(event) => void submit(event)} className="flex flex-col gap-3">
            <fieldset disabled={pending} className="flex min-w-0 flex-col gap-3">
              <Field
                label="Date"
                type="date"
                required
                error={errors.sessionDate}
                {...register('sessionDate')}
              />
              <Field
                label="Start time"
                type="time"
                required
                error={errors.startTime}
                {...register('startTime')}
              />
              <Field
                label="End time"
                type="time"
                required
                error={errors.endTime}
                {...register('endTime')}
              />
              {session ? (
                <Field
                  label="Location"
                  name="location"
                  value={session.location?.trim() || '-'}
                  readOnly
                  className="bg-surface-muted"
                />
              ) : (
                <Field
                  label="Location"
                  optional
                  placeholder="e.g., Training Yard A"
                  error={errors.location}
                  {...register('location')}
                />
              )}
            </fieldset>
            {change.error && (
              <p
                role="alert"
                className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
              >
                <CircleAlert aria-hidden className="size-4 shrink-0" />
                {failureMessage(change.error, moving)}
              </p>
            )}
            {/* Keeps focus in the field: an error shown on blur would move these mid-click. */}
            <div
              className="flex justify-end gap-2 pt-2"
              onMouseDown={(event) => event.preventDefault()}
            >
              <Button type="button" variant="secondary" onClick={close} disabled={pending}>
                Cancel
              </Button>
              <Button type="submit" disabled={pending} className="relative">
                {/* The label stays in place, unseen, so the button keeps its width. */}
                <span className={cn(pending && 'opacity-0')}>{title}</span>
                {pending && (
                  <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />
                )}
              </Button>
            </div>
          </form>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  )
}
