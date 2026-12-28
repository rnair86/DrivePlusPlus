import { useQueryClient } from '@tanstack/react-query'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { Dialog } from 'radix-ui'
import { useRef, useState } from 'react'
import { toast } from 'sonner'
import { ApiError } from '@/shared/api/errors'
import type { components } from '@/shared/api/generated/user'
import { cn } from '@/shared/lib/utils'
import { Button } from '@/shared/ui/button'
import { useSetAccountStatus } from '../api/mutations'

type AccountStatus = components['schemas']['AccountStatus']

type Account = {
  userId: string
  name: string
  status: AccountStatus
  queryKey: readonly unknown[]
}

function failureMessage(error: Error) {
  const { status } = error instanceof ApiError ? error : {}
  if (status === 403) return 'You do not have access to this.'
  if (status === 404) return 'The account was not found.'
  if (status === 400 || status === 422) return 'Something went wrong. Try again.'
  return 'The account was not changed. Check your connection and try again.'
}

/** The trigger and dialog for a student or instructor record header. */
export function AccountStatusAction({ userId, name, status, queryKey }: Account) {
  const [open, setOpen] = useState(false)
  if (status === 'ARCHIVED') return null
  const suspending = status === 'ACTIVE'

  return (
    <>
      <Button
        type="button"
        variant="secondary"
        className={
          suspending
            ? 'border-error-text text-error-text hover:bg-error-bg active:bg-error-bg'
            : undefined
        }
        onClick={() => setOpen(true)}
      >
        {suspending ? 'Suspend account' : 'Reactivate account'}
      </Button>
      {open && (
        <AccountStatusDialog
          userId={userId}
          name={name}
          status={status}
          queryKey={queryKey}
          onClose={() => setOpen(false)}
        />
      )}
    </>
  )
}

/** Mount it to open: closes on success and returns focus to the opener. */
export function AccountStatusDialog({
  userId,
  name,
  status,
  queryKey,
  onClose,
}: Account & { onClose: () => void }) {
  const client = useQueryClient()
  const change = useSetAccountStatus(queryKey)
  // A second confirm can arrive before `isPending` has re-rendered the button as disabled.
  const sending = useRef(false)
  const [opener] = useState(() => document.activeElement as HTMLElement | null)
  const pending = change.isPending
  const suspending = status === 'ACTIVE'

  function close() {
    if (pending) return
    // The server may have applied a failed or lost answer; reload the record so it shows the truth.
    if (change.isError) void client.invalidateQueries({ queryKey })
    onClose()
  }

  function confirm() {
    if (sending.current) return
    sending.current = true
    change.mutate(
      { id: userId, status: suspending ? 'SUSPENDED' : 'ACTIVE' },
      {
        onSuccess: () => {
          toast.success(suspending ? 'Account suspended.' : 'Account reactivated.')
          onClose()
        },
        onError: () => {
          sending.current = false
        },
      },
    )
  }

  return (
    <Dialog.Root open onOpenChange={(open) => !open && close()}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-40 bg-black/45 data-[state=open]:animate-in data-[state=open]:fade-in-0 dark:bg-black/65" />
        <Dialog.Content
          onCloseAutoFocus={(event) => {
            event.preventDefault()
            opener?.focus()
          }}
          className="fixed top-1/2 left-1/2 z-50 flex max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-md -translate-x-1/2 -translate-y-1/2 flex-col gap-5 overflow-y-auto overscroll-contain rounded-lg bg-popover p-6 text-popover-foreground shadow-[0_12px_32px_rgb(0_0_0/0.18)] data-[state=open]:animate-in data-[state=open]:duration-180 data-[state=open]:fade-in-0 data-[state=open]:motion-safe:zoom-in-95 dark:border dark:shadow-none"
        >
          <Dialog.Title className="text-xl font-semibold">
            {suspending ? `Suspend ${name}?` : `Reactivate ${name}?`}
          </Dialog.Title>
          <Dialog.Description className="text-sm text-text-muted">
            {suspending
              ? 'They cannot sign in or renew a session. A token already issued works until it expires.'
              : 'They can sign in and renew a session again.'}
          </Dialog.Description>
          {change.error && (
            <p
              role="alert"
              className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
            >
              <CircleAlert aria-hidden className="size-4 shrink-0" />
              {failureMessage(change.error)}
            </p>
          )}
          <div className="flex justify-end gap-2" onMouseDown={(event) => event.preventDefault()}>
            <Button type="button" variant="secondary" onClick={close} disabled={pending}>
              Cancel
            </Button>
            <Button
              type="button"
              variant={suspending ? 'destructive' : 'default'}
              onClick={confirm}
              disabled={pending}
              className="relative"
            >
              {/* The label stays in place, unseen, so the button keeps its width. */}
              <span className={cn(pending && 'opacity-0')}>
                {suspending ? 'Suspend account' : 'Reactivate account'}
              </span>
              {pending && (
                <LoaderCircle aria-hidden className="absolute motion-safe:animate-spin" />
              )}
            </Button>
          </div>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  )
}
