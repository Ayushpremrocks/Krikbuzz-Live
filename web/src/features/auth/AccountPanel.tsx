import { useMutation } from '@tanstack/react-query'
import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { apiFetch, ApiError } from '../../lib/api'
import { setSession, useSession, type Session } from './session'
import { onSignInRequest } from './signInRequest'

type Mode = 'signin' | 'signup'

interface Credentials {
  mode: Mode
  email: string
  password: string
  name: string
}

function authenticate({ mode, email, password, name }: Credentials): Promise<Session> {
  const body = mode === 'signup' ? { email, password, name } : { email, password }
  return apiFetch<Session>(mode === 'signup' ? '/api/auth/signup' : '/api/auth/login', {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

function errorText(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 0) return 'You are offline. Check your connection and try again.'
    return error.message
  }
  return 'Something went wrong. Try again.'
}

const inputClass =
  'mt-1 w-full rounded-lg bg-night-950 px-3 py-2 text-chalk ring-1 ring-night-700 placeholder:text-mist/60 focus:ring-saffron-400'

/** Sign in / create account, or who is signed in. Lives in the header on every screen. */
export function AccountPanel() {
  const session = useSession()
  const [open, setOpen] = useState(false)
  const [mode, setMode] = useState<Mode>('signin')
  const firstField = useRef<HTMLInputElement>(null)
  const toggleRef = useRef<HTMLButtonElement>(null)
  const ids = useId()

  const mutation = useMutation({
    mutationFn: authenticate,
    onSuccess: (s) => {
      setSession(s)
      setOpen(false)
    },
  })

  useEffect(() => {
    if (open) firstField.current?.focus()
  }, [open, mode])

  useEffect(
    () =>
      onSignInRequest(() => {
        setMode('signin')
        setOpen(true)
      }),
    [],
  )

  if (session) {
    return (
      <div className="flex items-center gap-2 text-sm">
        <span className="text-mist">
          Signed in as <span className="font-semibold text-chalk">{session.user.name}</span>
          {session.user.role === 'admin' ? <span className="ml-1 rounded bg-saffron-400/20 px-1.5 text-xs text-saffron-300">admin</span> : null}
        </span>
        <button
          type="button"
          className="rounded-lg px-2 py-1 text-mist underline-offset-2 hover:underline"
          onClick={() => {
            setSession(null)
            mutation.reset()
          }}
        >
          Sign out
        </button>
      </div>
    )
  }

  const close = () => {
    setOpen(false)
    mutation.reset()
    toggleRef.current?.focus()
  }

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const data = new FormData(e.currentTarget)
    mutation.mutate({
      mode,
      email: String(data.get('email') ?? ''),
      password: String(data.get('password') ?? ''),
      name: String(data.get('name') ?? ''),
    })
  }

  return (
    <div>
      <button
        ref={toggleRef}
        type="button"
        aria-expanded={open}
        aria-controls={`${ids}-form`}
        className="rounded-lg bg-saffron-400 px-3 py-1.5 text-sm font-semibold text-night-950 hover:bg-saffron-300"
        onClick={() => (open ? close() : setOpen(true))}
      >
        Sign in
      </button>
      {open ? (
        <form
          id={`${ids}-form`}
          aria-label={mode === 'signup' ? 'Create account' : 'Sign in'}
          className="mt-3 space-y-3 rounded-xl bg-night-800 p-4 ring-1 ring-night-700"
          onSubmit={submit}
          onKeyDown={(e) => e.key === 'Escape' && close()}
        >
          {mode === 'signup' ? (
            <label className="block text-sm">
              Name
              <input ref={firstField} name="name" required maxLength={40} autoComplete="nickname" className={inputClass} />
            </label>
          ) : null}
          <label className="block text-sm">
            Email
            <input
              ref={mode === 'signin' ? firstField : undefined}
              name="email"
              type="email"
              required
              autoComplete="email"
              className={inputClass}
            />
          </label>
          <label className="block text-sm">
            Password
            <input
              name="password"
              type="password"
              required
              minLength={mode === 'signup' ? 8 : undefined}
              maxLength={72}
              autoComplete={mode === 'signup' ? 'new-password' : 'current-password'}
              aria-describedby={mode === 'signup' ? `${ids}-pw-hint` : undefined}
              className={inputClass}
            />
          </label>
          {mode === 'signup' ? (
            <p id={`${ids}-pw-hint`} className="-mt-2 text-xs text-mist">
              At least 8 characters.
            </p>
          ) : null}
          {mutation.isError ? (
            <p role="alert" className="rounded-lg bg-wicket-500/15 px-3 py-2 text-sm text-red-200">
              {errorText(mutation.error)}
            </p>
          ) : null}
          <div className="flex items-center justify-between gap-3">
            <button
              type="submit"
              disabled={mutation.isPending}
              className="rounded-lg bg-pitch-500 px-4 py-2 font-semibold text-night-950 hover:bg-pitch-400 disabled:opacity-60"
            >
              {mutation.isPending ? 'Please wait…' : mode === 'signup' ? 'Create account' : 'Sign in'}
            </button>
            <button
              type="button"
              className="text-sm text-mist underline underline-offset-2"
              onClick={() => {
                setMode(mode === 'signup' ? 'signin' : 'signup')
                mutation.reset()
              }}
            >
              {mode === 'signup' ? 'Have an account? Sign in' : 'New here? Create an account'}
            </button>
          </div>
        </form>
      ) : null}
    </div>
  )
}
