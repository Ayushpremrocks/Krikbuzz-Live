import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeToken } from '../../test/tokens'
import { setSession } from '../auth/session'
import { addChatMessage, chatKey, chatLength, type ChatMessage } from './api'
import { ChatPanel } from './ChatPanel'

const me = { id: 7, email: 'asha@example.com', name: 'Asha', role: 'fan' as const }
const msg = (id: number, name = 'Ravi', userId = 3, text = `message ${id}`): ChatMessage => ({
  id,
  user: { id: userId, name },
  text,
  createdAt: '2026-12-27T10:00:00Z',
})

function serve(history: ChatMessage[], post?: (text: string) => Response) {
  const fetchMock = vi.fn((_url: string, init?: RequestInit) => {
    if (init?.method === 'POST') return Promise.resolve(post!(JSON.parse(String(init.body)).text))
    return Promise.resolve(new Response(JSON.stringify({ messages: history })))
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function renderChat(offline = false) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(
    <QueryClientProvider client={client}>
      <ChatPanel matchId="demo" offline={offline} />
    </QueryClientProvider>,
  )
  return { client, ...view }
}

const signIn = () => setSession({ token: fakeToken(Math.floor(Date.now() / 1000) + 3600, '7'), user: me })

describe('ChatPanel', () => {
  beforeEach(() => setSession(null))
  afterEach(() => {
    setSession(null)
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('shows history oldest first and asks a signed-out fan to sign in', async () => {
    serve([msg(1), msg(2, 'Zara', 4)])
    renderChat()
    const list = await screen.findByRole('list', { name: 'Chat messages, newest last' })
    expect(within(list).getAllByRole('listitem').map((li) => li.textContent)).toEqual([
      expect.stringContaining('message 1'),
      expect.stringContaining('message 2'),
    ])
    expect(screen.getByText('Sign in to join the chat.')).toBeInTheDocument()
    expect(screen.queryByRole('textbox', { name: 'Message' })).not.toBeInTheDocument()
  })

  it('has an empty state', async () => {
    serve([])
    renderChat()
    expect(await screen.findByText(/No messages yet/)).toBeInTheDocument()
  })

  it('sends a message, shows it as yours and clears the box', async () => {
    signIn()
    serve([], (text) => new Response(JSON.stringify(msg(10, 'Asha', 7, text)), { status: 201 }))
    const user = userEvent.setup()
    renderChat()
    const box = await screen.findByRole('textbox', { name: 'Message' })
    await user.type(box, 'What a catch!{Enter}')
    expect(await screen.findByText('What a catch!')).toBeInTheDocument()
    expect(screen.getByText('You')).toBeInTheDocument()
    expect(box).toHaveValue('')
  })

  it('counts characters like the server and blocks more than 280', async () => {
    signIn()
    serve([])
    const user = userEvent.setup()
    renderChat()
    const box = await screen.findByRole('textbox', { name: 'Message' })
    expect(chatLength('  🏏🏏 ')).toBe(2)
    await user.click(box)
    await user.paste('x'.repeat(281))
    expect(screen.getByText('281/280')).toBeInTheDocument()
    expect(box).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled()
  })

  it('shows a countdown after a 429 and keeps Send disabled until it ends', async () => {
    signIn()
    serve([], () => new Response(JSON.stringify({ error: 'rate_limited', message: 'Slow down' }), { status: 429, headers: { 'Retry-After': '3' } }))
    const user = userEvent.setup()
    renderChat()
    await user.type(await screen.findByRole('textbox', { name: 'Message' }), 'again{Enter}')
    expect(await screen.findByRole('alert')).toHaveTextContent('Slow down: you can send again in 3s.')
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled()
  })

  it('explains a moderation block with the server message', async () => {
    signIn()
    serve([], () => new Response(JSON.stringify({ error: 'moderation_blocked', message: 'This message breaks the chat rules.' }), { status: 422 }))
    const user = userEvent.setup()
    renderChat()
    await user.type(await screen.findByRole('textbox', { name: 'Message' }), 'rude{Enter}')
    expect(await screen.findByRole('alert')).toHaveTextContent('This message breaks the chat rules.')
  })

  it('disables the box while offline', async () => {
    signIn()
    serve([])
    renderChat(true)
    expect(await screen.findByRole('textbox', { name: 'Message' })).toBeDisabled()
  })

  it('adds socket messages once, in order, even if our own POST already added it', async () => {
    serve([msg(1)])
    const { client } = renderChat()
    await screen.findByText('message 1')
    act(() => {
      addChatMessage(client, 'demo', msg(3))
      addChatMessage(client, 'demo', msg(2))
      addChatMessage(client, 'demo', msg(3))
    })
    const data = client.getQueryData<{ messages: ChatMessage[] }>(chatKey('demo'))!
    expect(data.messages.map((m) => m.id)).toEqual([1, 2, 3])
  })
})
