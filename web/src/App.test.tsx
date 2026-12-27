import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { ball } from './test/balls'
import { FakeWebSocket } from './test/FakeWebSocket'

/** A fresh, realistic response per URL (a Response body can only be read once). */
function okFetch() {
  return vi.fn((url: string) => {
    const body = url.endsWith('/predictions/open')
      ? { edition: 1, innings: 1, over: 1, ballsUntilLock: 0, available: true, myPrediction: null }
      : url.endsWith('/leaderboard')
        ? { leaderboard: [] }
        : url.endsWith('/balls') || url.includes('/balls?')
          ? { balls: [] }
          : { status: 'ok' }
    return Promise.resolve(new Response(JSON.stringify(body)))
  })
}

function renderApp() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <App />
    </QueryClientProvider>,
  )
}

describe('App shell', () => {
  beforeEach(() => {
    FakeWebSocket.reset()
    vi.stubGlobal('WebSocket', FakeWebSocket)
  })
  afterEach(() => vi.unstubAllGlobals())

  it('shows API online when /api/health answers ok', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"status":"ok"}', { status: 200 })))
    renderApp()
    expect(await screen.findByText('API online')).toBeInTheDocument()
  })

  it('shows API offline when the server cannot be reached', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    renderApp()
    expect(await screen.findByText('API offline', {}, { timeout: 3000 })).toBeInTheDocument()
  })

  it('renders the five match tabs with Live selected', () => {
    vi.stubGlobal('fetch', okFetch())
    renderApp()
    const tabs = screen.getAllByRole('tab')
    expect(tabs.map((t) => t.textContent)).toEqual(['Live', 'Scorecard', 'Predict', 'Chat', 'Ask'])
    expect(screen.getByRole('tab', { name: 'Live' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByRole('tabpanel')).toHaveAccessibleName('Live')
  })

  it('moves between tabs with arrow keys, Home and End', async () => {
    vi.stubGlobal('fetch', okFetch())
    const user = userEvent.setup()
    renderApp()

    // The header's Sign in button comes first in tab order, then the selected tab.
    await user.tab()
    expect(screen.getByRole('button', { name: 'Sign in' })).toHaveFocus()
    await user.tab()
    expect(screen.getByRole('tab', { name: 'Live' })).toHaveFocus()

    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('tab', { name: 'Scorecard' })).toHaveFocus()
    expect(screen.getByRole('tab', { name: 'Scorecard' })).toHaveAttribute('aria-selected', 'true')

    await user.keyboard('{End}')
    expect(screen.getByRole('tab', { name: 'Ask' })).toHaveFocus()

    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('tab', { name: 'Live' })).toHaveFocus()

    await user.keyboard('{ArrowLeft}{Home}')
    expect(screen.getByRole('tab', { name: 'Live' })).toHaveAttribute('aria-selected', 'true')
  })

  it('shows live balls in the Live tab and announces a wicket', async () => {
    vi.stubGlobal('fetch', okFetch())
    renderApp()
    const ws = FakeWebSocket.instances[0]!
    act(() => {
      ws.serverSends({ type: 'hello', latestSeq: 0, instance: 'app1', ts: 1 })
      ws.serverSends({ type: 'caught_up', lastSeq: 0, ts: 1 })
      ws.serverSends(ball(1, 1, 1, { wicket: { kind: 'caught', playerOut: 'Arjun Mehra', fielder: 'Dev Rawal' } }))
    })
    expect(await screen.findByText('OUT! Arjun Mehra caught (Dev Rawal)')).toBeInTheDocument()
    expect(screen.getByText('Wicket! Arjun Mehra caught by Dev Rawal. Score 10 for 1.')).toBeInTheDocument()
    expect(screen.getByText(/^Live · app1$/)).toBeInTheDocument()
  })
})
