import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AskPanel } from './AskPanel'

function serve(reply: (question: string) => Response) {
  const fetchMock = vi.fn((_url: string, init?: RequestInit) =>
    Promise.resolve(reply(JSON.parse(String(init?.body)).question)),
  )
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

const ok = (answer: string, tool = 'score', source = 'keywords') =>
  new Response(JSON.stringify({ answer, tool, source }), { status: 200 })

function renderAsk(offline = false) {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <AskPanel matchId="demo" offline={offline} />
    </QueryClientProvider>,
  )
}

describe('AskPanel', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('posts the question publicly and shows the answer with where it came from, focused', async () => {
    const fetchMock = serve(() => ok('Comets are 87/3 after 10.2 overs (run rate 8.42).', 'score', 'gemini'))
    const user = userEvent.setup()
    renderAsk()
    expect(screen.getByText(/never guessed/)).toBeInTheDocument()

    await user.type(screen.getByRole('textbox', { name: 'Question' }), "what's the score{Enter}")
    const list = await screen.findByRole('list', { name: 'Questions and answers' })
    const turn = within(list).getByRole('listitem')
    expect(turn).toHaveTextContent("what's the score")
    expect(turn).toHaveTextContent('Comets are 87/3 after 10.2 overs')
    expect(turn).toHaveTextContent('Stat picked by AI (gemini)')
    expect(turn).toHaveFocus()
    const [url, init] = fetchMock.mock.calls[0]!
    expect(url).toBe('/api/matches/demo/ask')
    expect(init?.method).toBe('POST')
    expect(new Headers(init?.headers).has('Authorization')).toBe(false)
    expect(screen.getByRole('textbox', { name: 'Question' })).toHaveValue('')
  })

  it('asks a suggestion with one tap', async () => {
    const fetchMock = serve((q) => ok(`answer to ${q}`, 'required_rate'))
    const user = userEvent.setup()
    renderAsk()
    await user.click(screen.getByRole('button', { name: 'kitne run chahiye?' }))
    expect(await screen.findByText('answer to kitne run chahiye?')).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('shows a refusal plainly', async () => {
    serve(() => ok("I can't predict what will happen; I only report what has happened in this match.", 'cannot_answer'))
    const user = userEvent.setup()
    renderAsk()
    await user.type(screen.getByRole('textbox', { name: 'Question' }), 'who will win{Enter}')
    expect(await screen.findByText(/I can't predict/)).toBeInTheDocument()
    expect(screen.getByText('Matched by keywords')).toBeInTheDocument()
  })

  it('counts down after a 429', async () => {
    serve(() => new Response(JSON.stringify({ error: 'rate_limited', message: 'Too many' }), { status: 429, headers: { 'Retry-After': '42' } }))
    const user = userEvent.setup()
    renderAsk()
    await user.type(screen.getByRole('textbox', { name: 'Question' }), 'score{Enter}')
    expect(await screen.findByRole('alert')).toHaveTextContent('Too many questions: ask again in 42s.')
    expect(screen.getByRole('button', { name: 'Ask' })).toBeDisabled()
    expect(screen.getByRole('button', { name: "What's the score?" })).toBeDisabled()
  })

  it('blocks questions over 300 characters and everything while offline', async () => {
    serve(() => ok('x'))
    const user = userEvent.setup()
    const { unmount } = renderAsk()
    const box = screen.getByRole('textbox', { name: 'Question' })
    await user.click(box)
    await user.paste('y'.repeat(301))
    expect(screen.getByText('301/300')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Ask' })).toBeDisabled()
    unmount()

    renderAsk(true)
    expect(screen.getByRole('textbox', { name: 'Question' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Who is bowling?' })).toBeDisabled()
  })
})
