import { Search } from 'lucide-react'
import { useEffect, type RefObject } from 'react'
import { useLocation, useNavigationType, useSearchParams } from 'react-router'
import { Input } from '@/shared/ui/input'

type Props = {
  q: string
  input: RefObject<HTMLInputElement | null>
  label: string
  href: (q: string) => string
}

// Uncontrolled: the address updates a moment after typing and would undo keystrokes.
// Typing replaces the history entry, so any other navigation sets the box from the address.
export function SearchBox({ q, input, label, href }: Props) {
  const [, setParams] = useSearchParams()
  const { key } = useLocation()
  const navigation = useNavigationType()

  useEffect(() => {
    if (navigation !== 'REPLACE' && input.current) input.current.value = q
  }, [input, key, navigation, q])

  return (
    <div className="relative w-full max-w-80">
      <Search
        aria-hidden
        className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-text-muted"
      />
      <Input
        ref={input}
        type="search"
        name="q"
        aria-label={label}
        placeholder={label}
        autoComplete="off"
        spellCheck={false}
        className="pl-9"
        defaultValue={q}
        onChange={(event) => setParams(href(event.target.value), { replace: true })}
      />
    </div>
  )
}
