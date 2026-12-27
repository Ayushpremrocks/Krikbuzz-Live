import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AskPanel } from './AskPanel'

/** A scriptable stand-in for the browser's SpeechRecognition. */
class FakeRecognition {
  static last: FakeRecognition | null = null
  lang = ''
  interimResults = false
  continuous = true
  maxAlternatives = 0
  onresult: ((e: unknown) => void) | null = null
  onerror: ((e: { error: string }) => void) | null = null
  onend: (() => void) | null = null
  started = false
  constructor() {
    FakeRecognition.last = this
  }
  start() {
    this.started = true
  }
  stop() {
    this.onend?.()
  }
  abort() {}
  hear(transcript: string, isFinal: boolean) {
    act(() => this.onresult?.({ resultIndex: 0, results: [{ isFinal, 0: { transcript } }] }))
  }
  fail(error: string) {
    act(() => {
      this.onerror?.({ error })
      this.onend?.()
    })
  }
}

function renderAsk() {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <AskPanel matchId="demo" offline={false} />
    </QueryClientProvider>,
  )
}

describe('Ask by voice', () => {
  beforeEach(() => {
    FakeRecognition.last = null
    vi.stubGlobal('webkitSpeechRecognition', FakeRecognition)
  })
  afterEach(() => vi.unstubAllGlobals())

  it('listens in Indian English, shows the words as they come, then asks the final transcript', async () => {
    const fetchMock = vi.fn((_url: string, init?: RequestInit) =>
      Promise.resolve(
        new Response(
          JSON.stringify({ answer: `Answer to: ${JSON.parse(String(init?.body)).question}`, tool: 'score', source: 'keywords' }),
          { status: 200 },
        ),
      ),
    )
    vi.stubGlobal('fetch', fetchMock)
    renderAsk()

    const mic = screen.getByRole('button', { name: 'Ask by voice' })
    await userEvent.click(mic)
    const rec = FakeRecognition.last!
    expect(rec.started).toBe(true)
    expect(rec.lang).toBe('en-IN')
    expect(mic).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('status')).toHaveTextContent('Listening')

    rec.hear('kitne run', false)
    expect(screen.getByRole('textbox', { name: 'Question' })).toHaveValue('kitne run')
    rec.hear('kitne run chahiye', true)
    act(() => rec.onend?.())

    const list = await screen.findByRole('list', { name: 'Questions and answers' })
    expect(within(list).getByRole('listitem')).toHaveTextContent('Answer to: kitne run chahiye')
    expect(JSON.parse(String(fetchMock.mock.calls[0]![1]?.body))).toEqual({ question: 'kitne run chahiye' })
    expect(mic).toHaveAttribute('aria-pressed', 'false')
  })

  it('explains a blocked microphone and keeps typing available', async () => {
    renderAsk()
    await userEvent.click(screen.getByRole('button', { name: 'Ask by voice' }))

    FakeRecognition.last!.fail('not-allowed')

    expect(screen.getByRole('alert')).toHaveTextContent('Microphone access is blocked')
    expect(screen.getByRole('textbox', { name: 'Question' })).not.toHaveAttribute('readonly')
  })

  it('tapping again stops listening without asking', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)
    renderAsk()
    const mic = screen.getByRole('button', { name: 'Ask by voice' })

    await userEvent.click(mic)
    await userEvent.click(mic)

    expect(mic).toHaveAttribute('aria-pressed', 'false')
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('has no voice button where the browser has no speech recognition', () => {
    vi.unstubAllGlobals()
    renderAsk()

    expect(screen.queryByRole('button', { name: 'Ask by voice' })).not.toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: 'Question' })).toBeInTheDocument()
  })
})
