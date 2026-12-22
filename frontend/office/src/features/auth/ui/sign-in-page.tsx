import { zodResolver } from '@hookform/resolvers/zod'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { useNavigate, useSearchParams } from 'react-router'
import { ApiError } from '@/shared/api/errors'
import { session, WrongRoleError } from '@/shared/api/session'
import { Button } from '@/shared/ui/button'
import { Card } from '@/shared/ui/card'
import { Input } from '@/shared/ui/input'
import { Label } from '@/shared/ui/label'
import { safeNextUrl, signInSchema, type SignInValues } from '../model/sign-in'

function failureMessage(error: unknown) {
  if (error instanceof WrongRoleError) return 'This account cannot use this app.'
  if (error instanceof ApiError && error.status === 422) return 'Invalid email or password.'
  return 'Could not sign in. Check your connection and try again.'
}

function FieldError({ id, message }: { id: string; message?: string }) {
  if (!message) return null
  return (
    <p id={id} className="flex items-center gap-1.5 text-xs text-error-text">
      <CircleAlert aria-hidden className="size-4 shrink-0" />
      {message}
    </p>
  )
}

export function Component() {
  const navigate = useNavigate()
  const [search] = useSearchParams()
  const [failure, setFailure] = useState<string>()
  const { register, handleSubmit, formState } = useForm<SignInValues>({
    resolver: zodResolver(signInSchema),
    mode: 'onTouched',
    defaultValues: { email: '', password: '' },
  })
  const { errors, isSubmitting } = formState

  const field = (name: keyof SignInValues) => ({
    id: name,
    'aria-invalid': !!errors[name],
    'aria-describedby': errors[name] ? `${name}-error` : undefined,
    ...register(name),
  })

  const submit = handleSubmit(async ({ email, password }) => {
    setFailure(undefined)
    try {
      await session.login(email, password)
    } catch (error) {
      setFailure(failureMessage(error))
      return
    }
    await navigate(safeNextUrl(search.get('next')), { replace: true })
  })

  return (
    <main className="flex min-h-dvh items-center justify-center p-4 md:p-6">
      <Card className="w-full max-w-[400px] gap-5 p-6">
        <header className="flex flex-col gap-3">
          <p className="text-base font-semibold" translate="no">
            Drive Plus Plus <span className="font-normal text-text-muted">· Office</span>
          </p>
          <h1 className="text-2xl font-semibold">Sign in</h1>
        </header>
        <form noValidate onSubmit={submit} className="flex flex-col gap-3">
          <div className="flex flex-col gap-1">
            <Label htmlFor="email">Email</Label>
            <Input
              type="email"
              autoComplete="username"
              spellCheck={false}
              required
              {...field('email')}
            />
            <FieldError id="email-error" message={errors.email?.message} />
          </div>
          <div className="flex flex-col gap-1">
            <Label htmlFor="password">Password</Label>
            <Input
              type="password"
              autoComplete="current-password"
              required
              {...field('password')}
            />
            <FieldError id="password-error" message={errors.password?.message} />
          </div>
          {failure && (
            <p
              role="alert"
              className="flex items-center gap-2 rounded-md bg-error-bg px-3 py-2 text-error-text"
            >
              <CircleAlert aria-hidden className="size-4 shrink-0" />
              {failure}
            </p>
          )}
          <Button type="submit" className="mt-1 w-full" disabled={isSubmitting}>
            {isSubmitting && <LoaderCircle aria-hidden className="motion-safe:animate-spin" />}
            Sign in
          </Button>
        </form>
      </Card>
    </main>
  )
}
