import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AccountPanel } from './AccountPanel'
import { getSession, setSession } from './session'
import { fakeToken } from '../../test/tokens'

function renderPanel() {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <AccountPanel />
    </QueryClientProvider>,
  )
}

const session = {
  token: fakeToken(Date.now() / 1000 + 3600),
  user: { id: 7, email: 'fan@example.com', name: 'Rohit Fan', role: 'fan' as const },
}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

describe('AccountPanel', () => {
  afterEach(() => {
    setSession(null)
    vi.unstubAllGlobals()
  })

  it('creates an account, stores the session and shows who is signed in', async () => {
    const fetchMock = vi.fn().mockResolvedValue(json(session, 201))
    vi.stubGlobal('fetch', fetchMock)
    const user = userEvent.setup()
    renderPanel()

    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    await user.click(screen.getByRole('button', { name: 'New here? Create an account' }))
    expect(screen.getByLabelText('Name')).toHaveFocus()
    await user.type(screen.getByLabelText('Name'), 'Rohit Fan')
    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.type(screen.getByLabelText('Password'), 'password123')
    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription('At least 8 characters.')
    await user.click(screen.getByRole('button', { name: 'Create account' }))

    expect(await screen.findByText('Rohit Fan')).toBeInTheDocument()
    expect(getSession()).toEqual(session)
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/auth/signup')
    expect(JSON.parse(String(init.body))).toEqual({ email: 'fan@example.com', password: 'password123', name: 'Rohit Fan' })
  })

  it('signs in with email and password only', async () => {
    const fetchMock = vi.fn().mockResolvedValue(json(session))
    vi.stubGlobal('fetch', fetchMock)
    const user = userEvent.setup()
    renderPanel()

    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(screen.getByLabelText('Email')).toHaveFocus()
    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.type(screen.getByLabelText('Password'), 'password123{Enter}')

    expect(await screen.findByRole('button', { name: 'Sign out' })).toBeInTheDocument()
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/auth/login')
    expect(JSON.parse(String(init.body))).toEqual({ email: 'fan@example.com', password: 'password123' })
  })

  it('shows the server message when sign in fails and stays signed out', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ error: 'unauthorized', message: 'Email or password is incorrect.' }, 401)))
    const user = userEvent.setup()
    renderPanel()

    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.type(screen.getByLabelText('Password'), 'wrong-password{Enter}')

    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect.')
    expect(getSession()).toBeNull()
  })

  it('explains when the device is offline', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    const user = userEvent.setup()
    renderPanel()

    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    await user.type(screen.getByLabelText('Email'), 'fan@example.com')
    await user.type(screen.getByLabelText('Password'), 'password123{Enter}')

    expect(await screen.findByRole('alert')).toHaveTextContent(/offline/i)
  })

  it('closes with Escape and returns focus to the Sign in button', async () => {
    const user = userEvent.setup()
    renderPanel()

    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    await user.keyboard('{Escape}')

    expect(screen.queryByLabelText('Email')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Sign in' })).toHaveFocus()
  })

  it('signs out and forgets the session', async () => {
    setSession(session)
    const user = userEvent.setup()
    renderPanel()

    await user.click(screen.getByRole('button', { name: 'Sign out' }))

    expect(getSession()).toBeNull()
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeInTheDocument()
  })
})
