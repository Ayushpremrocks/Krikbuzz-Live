import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { InningsSummaryCard } from './InningsSummaryCard'
import { addSummary } from './summaries'
import type { InningsSummary } from './useMatchFeed'

const summary = (edition: number, innings: number, source = 'template'): InningsSummary => ({
  edition,
  innings,
  ballSeq: 100 * edition + innings,
  summary: `Comets made 160/7 (edition ${edition}, innings ${innings}).`,
  highlights: ['A. Kale top-scored with 64.', 'B. Rao took 3/22 in 4.0 overs.', 'The biggest over was the 17th.'],
  source,
})

function renderCard(list: InningsSummary[], edition: number) {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response(JSON.stringify({ summaries: list })))))
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(
    <QueryClientProvider client={client}>
      <InningsSummaryCard matchId="demo" edition={edition} />
    </QueryClientProvider>,
  )
  return { client, ...view }
}

describe('InningsSummaryCard', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows the latest summary with its three highlights', async () => {
    renderCard([summary(4, 1, 'gemini')], 4)
    const card = await screen.findByRole('article', { name: 'Innings 1 summary' })
    expect(card).toHaveTextContent('Comets made 160/7')
    expect(card).toHaveTextContent('AI summary, checked against the match data')
    expect(within(card).getAllByRole('listitem')).toHaveLength(3)
  })

  it('labels the previous edition and can be hidden', async () => {
    renderCard([summary(3, 2)], 4)
    const card = await screen.findByRole('article', { name: 'Last edition · innings 2' })
    expect(card).not.toHaveTextContent('AI')
    await userEvent.setup().click(screen.getByRole('button', { name: 'Hide summary' }))
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
  })

  it('a new summary from the socket replaces the shown one, once', async () => {
    const { client } = renderCard([summary(4, 1)], 4)
    await screen.findByRole('article', { name: 'Innings 1 summary' })
    act(() => {
      addSummary(client, 'demo', summary(4, 2))
      addSummary(client, 'demo', summary(4, 2))
    })
    expect(await screen.findByRole('article', { name: 'Innings 2 summary' })).toBeInTheDocument()
    expect(client.getQueryData<{ summaries: InningsSummary[] }>(['summaries', 'demo'])!.summaries).toHaveLength(2)
  })

  it('renders nothing before any innings has ended', async () => {
    const { container } = renderCard([], 1)
    await act(async () => {})
    expect(container).toBeEmptyDOMElement()
  })
})
