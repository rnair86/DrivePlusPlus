import {
  BookOpen,
  CircleAlert,
  CircleUser,
  IdCard,
  Menu,
  Monitor,
  Moon,
  Sun,
  Users,
  X,
} from 'lucide-react'
import { Dialog, DropdownMenu, Tooltip } from 'radix-ui'
import { useState, type ComponentProps } from 'react'
import { NavLink, Outlet, useMatches, useNavigate } from 'react-router'
import { session } from '@/shared/api/session'
import { getMode, setMode, type Mode } from '@/shared/lib/theme'
import { Button } from '@/shared/ui/button'

// Only screens that exist. Each phase adds its own.
const screens = [
  { to: '/students', label: 'Students', icon: Users },
  { to: '/instructors', label: 'Instructors', icon: IdCard },
  { to: '/courses', label: 'Courses', icon: BookOpen },
]

const modes = [
  { value: 'light', label: 'Light', icon: Sun },
  { value: 'dark', label: 'Dark', icon: Moon },
  { value: 'system', label: 'System', icon: Monitor },
] as const

const iconButton = 'w-(--control-height) px-0 text-foreground'
const tooltip = 'z-50 rounded-md border bg-popover px-2 py-1 text-popover-foreground shadow-md'
const menu =
  'z-50 min-w-40 rounded-md border bg-popover p-1 text-popover-foreground shadow-md data-[state=open]:animate-in data-[state=open]:fade-in-0'
const menuItem =
  'flex h-(--control-height) cursor-default items-center gap-2 rounded-sm px-2 select-none focus-visible:-outline-offset-2 data-[highlighted]:bg-accent'
const navItem =
  'flex h-(--control-height) items-center gap-2 rounded-md px-3 font-medium hover:bg-accent aria-[current=page]:bg-sidebar-accent aria-[current=page]:text-sidebar-accent-foreground'
// Between 768px and 1199px the sidebar is a rail of icons, named by a tooltip.
const railItem = 'max-[1200px]:justify-center max-[1200px]:px-0'

// Forwards the props a menu or dialog trigger adds.
function IconButton({ label, ...props }: ComponentProps<typeof Button> & { label: string }) {
  return (
    <Tooltip.Root>
      <Tooltip.Trigger
        asChild
        // A closing menu hands focus back: only keyboard focus should show the name.
        onFocus={(event) => {
          if (!event.currentTarget.matches(':focus-visible')) event.preventDefault()
        }}
      >
        <Button variant="ghost" className={iconButton} aria-label={label} {...props} />
      </Tooltip.Trigger>
      <Tooltip.Portal>
        <Tooltip.Content sideOffset={4} className={tooltip}>
          {label}
        </Tooltip.Content>
      </Tooltip.Portal>
    </Tooltip.Root>
  )
}

function Navigation({ rail, onSelect }: { rail?: boolean; onSelect?: () => void }) {
  return (
    <nav aria-label="Main" className="flex flex-col gap-1 p-2">
      {screens.map(({ to, label, icon: Icon }) => {
        const link = (
          <NavLink to={to} onClick={onSelect} className={`${navItem} ${rail ? railItem : ''}`}>
            <Icon aria-hidden className="size-4 shrink-0" />
            <span className={rail ? 'max-[1200px]:sr-only' : undefined}>{label}</span>
          </NavLink>
        )
        if (!rail) return <div key={to}>{link}</div>
        return (
          <Tooltip.Root key={to}>
            <Tooltip.Trigger asChild>{link}</Tooltip.Trigger>
            <Tooltip.Portal>
              <Tooltip.Content
                side="right"
                sideOffset={4}
                className={`${tooltip} max-md:hidden min-[1200px]:hidden`}
              >
                {label}
              </Tooltip.Content>
            </Tooltip.Portal>
          </Tooltip.Root>
        )
      })}
    </nav>
  )
}

function Drawer() {
  const [open, setOpen] = useState(false)
  return (
    <Dialog.Root open={open} onOpenChange={setOpen}>
      <Dialog.Trigger asChild>
        <IconButton label="Open navigation" className={`${iconButton} md:hidden`}>
          <Menu aria-hidden />
        </IconButton>
      </Dialog.Trigger>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-40 bg-black/45 dark:bg-black/65" />
        <Dialog.Content
          aria-describedby={undefined}
          // Not the close button: focusing it would open its tooltip over the menu.
          onOpenAutoFocus={(event) => {
            event.preventDefault()
            ;(event.target as HTMLElement).focus()
          }}
          className="fixed inset-y-0 left-0 z-50 w-60 overscroll-contain border-r bg-sidebar outline-none data-[state=open]:animate-in data-[state=open]:motion-safe:slide-in-from-left"
        >
          <div className="flex h-14 items-center justify-between border-b px-3">
            <Dialog.Title className="font-semibold">Navigation</Dialog.Title>
            <Dialog.Close asChild>
              <IconButton label="Close navigation">
                <X aria-hidden />
              </IconButton>
            </Dialog.Close>
          </div>
          <Navigation onSelect={() => setOpen(false)} />
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  )
}

// Mounted when the menu opens, so it shows a choice made in another tab.
function ModeChoices() {
  const [mode, choose] = useState(getMode)
  return (
    <DropdownMenu.RadioGroup
      value={mode}
      onValueChange={(value) => {
        setMode(value as Mode)
        choose(value as Mode)
      }}
    >
      {modes.map(({ value, label, icon: Icon }) => (
        <DropdownMenu.RadioItem
          key={value}
          value={value}
          className={`${menuItem} data-[state=checked]:font-semibold`}
        >
          <Icon aria-hidden className="size-4" />
          {label}
          <DropdownMenu.ItemIndicator className="ml-auto">
            <span aria-hidden>✓</span>
          </DropdownMenu.ItemIndicator>
        </DropdownMenu.RadioItem>
      ))}
    </DropdownMenu.RadioGroup>
  )
}

function ModeMenu() {
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger asChild>
        <IconButton label="Colour mode">
          <Sun aria-hidden className="dark:hidden" />
          <Moon aria-hidden className="hidden dark:block" />
        </IconButton>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className={menu}>
          <ModeChoices />
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  )
}

function AccountMenu({ onSignOutFailed }: { onSignOutFailed: (failed: boolean) => void }) {
  const navigate = useNavigate()
  // Unknown after a reload: the access token carries no email.
  const email = session.current()?.email

  const signOut = async () => {
    onSignOutFailed(false)
    try {
      await session.logout()
    } catch {
      onSignOutFailed(true)
      return
    }
    await navigate('/sign-in', { replace: true })
  }

  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger asChild>
        <IconButton label="Account">
          <CircleUser aria-hidden />
        </IconButton>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className={menu}>
          {email && (
            <DropdownMenu.Label className="max-w-64 truncate px-2 py-1 text-text-muted">
              {email}
            </DropdownMenu.Label>
          )}
          <DropdownMenu.Item className={menuItem} onSelect={signOut}>
            Sign out
          </DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  )
}

export function Shell() {
  const [signOutFailed, setSignOutFailed] = useState(false)
  const title = useMatches()
    .map((match) => (match.handle as { title?: string } | undefined)?.title)
    .findLast(Boolean)

  return (
    <Tooltip.Provider>
      <div className="flex min-h-dvh">
        <aside className="hidden w-14 shrink-0 border-r bg-sidebar min-[1200px]:w-60 md:block">
          <p className="flex h-14 items-center justify-center border-b font-semibold min-[1200px]:justify-start min-[1200px]:px-5">
            <span className="min-[1200px]:hidden" aria-hidden>
              D+
            </span>
            <span className="max-[1200px]:sr-only" translate="no">
              Drive Plus Plus
            </span>
          </p>
          <Navigation rail />
        </aside>
        <div className="min-w-0 flex-1">
          <header className="flex h-14 items-center gap-2 border-b bg-surface px-4 md:px-6">
            <Drawer />
            <p className="mr-auto font-semibold">{title}</p>
            <ModeMenu />
            <AccountMenu onSignOutFailed={setSignOutFailed} />
          </header>
          {/* A banner, not a toast: the session is still open until this is fixed. */}
          {signOutFailed && (
            <p
              role="alert"
              className="flex items-center gap-2 bg-error-bg px-4 py-2 text-error-text md:px-6"
            >
              <CircleAlert aria-hidden className="size-4 shrink-0" />
              You are still signed in; check your connection and sign out again.
            </p>
          )}
          <Outlet />
        </div>
      </div>
    </Tooltip.Provider>
  )
}
