import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeToken } from '../../test/tokens'
import { setSession } from '../auth/session'
import { WicketAlerts } from './WicketAlerts'

const fan = { id: 7, email: 'asha@example.com', name: 'Asha', role: 'fan' as const }
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })
const KEY = 'BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8'

interface Fake {
  sub: { endpoint: string; toJSON: () => object; unsubscribe: () => Promise<boolean> } | null
  permission: NotificationPermission
  grant: NotificationPermission
  subscribedOnServer: boolean
  enabled: boolean
}

function install(fake: Fake) {
  const calls: { url: string; init?: RequestInit }[] = []
  const makeSub = () => ({
    endpoint: 'https://fcm.googleapis.com/fcm/send/abc',
    toJSON: () => ({ endpoint: 'https://fcm.googleapis.com/fcm/send/abc', keys: { p256dh: 'p', auth: 'a' } }),
    unsubscribe: vi.fn(() => Promise.resolve(true)),
  })
  const pushManager = {
    getSubscription: vi.fn(() => Promise.resolve(fake.sub)),
    subscribe: vi.fn(() => {
      fake.sub = makeSub()
      return Promise.resolve(fake.sub)
    }),
  }
  vi.stubGlobal('PushManager', function PushManager() {})
  const notification = Object.assign(function Notification() {}, {
    get permission() {
      return fake.permission
    },
    requestPermission: vi.fn(() => {
      fake.permission = fake.grant
      return Promise.resolve(fake.grant)
    }),
  })
  vi.stubGlobal('Notification', notification)
  Object.defineProperty(navigator, 'serviceWorker', {
    configurable: true,
    value: { ready: Promise.resolve({ pushManager }) },
  })
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      calls.push({ url, init })
      if (url === '/api/push/key') return Promise.resolve(json(fake.enabled ? { enabled: true, publicKey: KEY } : { enabled: false }))
      if (url.startsWith('/api/push/subscriptions?')) return Promise.resolve(json({ subscribed: fake.subscribedOnServer }))
      if (url === '/api/push/subscriptions' && init?.method === 'POST') return Promise.resolve(json({ subscribed: true }, 201))
      if (url === '/api/push/subscriptions' && init?.method === 'DELETE') return Promise.resolve(new Response(null, { status: 204 }))
      return Promise.resolve(json({ error: 'not_found', message: 'nope' }, 404))
    }),
  )
  return { calls, pushManager, notification, makeSub }
}

function renderIt(offline = false) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <WicketAlerts offline={offline} />
    </QueryClientProvider>,
  )
}

const base = (): Fake => ({ sub: null, permission: 'default', grant: 'granted', subscribedOnServer: false, enabled: true })

describe('WicketAlerts', () => {
  beforeEach(() => setSession({ token: fakeToken(Math.floor(Date.now() / 1000) + 3600, '7'), user: fan }))
  afterEach(() => {
    setSession(null)
    vi.unstubAllGlobals()
    Reflect.deleteProperty(navigator, 'serviceWorker')
  })

  it('turns alerts on: asks permission, subscribes with the server key and saves the subscription', async () => {
    const { calls, pushManager } = install(base())
    renderIt()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn on' }))

    expect(await screen.findByRole('button', { name: 'Turn off' })).toBeInTheDocument()
    expect(pushManager.subscribe).toHaveBeenCalledWith(expect.objectContaining({ userVisibleOnly: true }))
    const post = calls.find((c) => c.init?.method === 'POST')!
    expect(JSON.parse(String(post.init!.body))).toEqual({
      endpoint: 'https://fcm.googleapis.com/fcm/send/abc',
      keys: { p256dh: 'p', auth: 'a' },
    })
    expect(new Headers(post.init!.headers).get('Authorization')).toMatch(/^Bearer /)
    expect(screen.getByText('You get a notification for every wicket on this device.')).toBeInTheDocument()
  })

  it('turns alerts off: removes the subscription on the server, then in the browser', async () => {
    const fake = base()
    const { calls, makeSub } = install(fake)
    fake.sub = makeSub()
    fake.subscribedOnServer = true
    fake.permission = 'granted'
    renderIt()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn off' }))

    expect(await screen.findByRole('button', { name: 'Turn on' })).toBeInTheDocument()
    const del = calls.find((c) => c.init?.method === 'DELETE')!
    expect(JSON.parse(String(del.init!.body))).toEqual({ endpoint: 'https://fcm.googleapis.com/fcm/send/abc' })
  })

  it('explains a refused permission and saves nothing', async () => {
    const { calls } = install({ ...base(), grant: 'denied' })
    renderIt()

    await userEvent.click(await screen.findByRole('button', { name: 'Turn on' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Notifications are blocked')
    expect(calls.some((c) => c.init?.method === 'POST')).toBe(false)
  })

  it('offers no button when notifications are already blocked for the site', async () => {
    install({ ...base(), permission: 'denied' })
    renderIt()

    expect(await screen.findByText(/Allow them in your browser settings/)).toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('asks a signed-out fan to sign in first', async () => {
    setSession(null)
    install(base())
    renderIt()

    expect(await screen.findByRole('button', { name: 'Sign in to turn on' })).toBeInTheDocument()
  })

  it('is disabled offline', async () => {
    install(base())
    renderIt(true)

    expect(await screen.findByRole('button', { name: 'Turn on' })).toBeDisabled()
  })

  it('is hidden when the server has alerts turned off or the browser has no Push API', async () => {
    install({ ...base(), enabled: false })
    const { container, unmount } = renderIt()
    await new Promise((r) => setTimeout(r, 20))
    expect(container).toBeEmptyDOMElement()
    unmount()

    vi.unstubAllGlobals()
    Reflect.deleteProperty(navigator, 'serviceWorker')
    expect(renderIt().container).toBeEmptyDOMElement()
  })
})
