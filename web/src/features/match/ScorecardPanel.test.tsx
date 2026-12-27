import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ScorecardPanel } from './ScorecardPanel'
import type { InningsCard, MatchSummary } from './types'

const innings = (n: number, team: string, other: string, complete: boolean): InningsCard => ({
  number: n,
  battingTeam: team,
  bowlingTeam: other,
  runs: n === 1 ? 160 : 98,
  wickets: n === 1 ? 7 : 3,
  overs: n === 1 ? '20.0' : '12.4',
  runRate: n === 1 ? 8 : 7.74,
  extras: { wides: 4, noballs: 1, byes: 0, legbyes: 2, total: 7 },
  batting: [
    { name: `${team} Opener`, runs: 54, balls: 38, fours: 6, sixes: 2, strikeRate: 142.11, dismissal: 'c X b Y' },
    { name: `${team} Anchor`, runs: 31, balls: 22, fours: 3, sixes: 0, strikeRate: 140.91, dismissal: 'not out' },
  ],
  didNotBat: ['Tail One', 'Tail Two'],
  bowling: [{ name: `${other} Quick`, overs: '4.0', maidens: 1, runs: 22, wickets: 3, economy: 5.5, wides: 1, noballs: 0 }],
  fallOfWickets: [{ wicket: 1, runs: 41, overs: '5.2', player: `${team} Opener` }],
  partnershipRuns: 18,
  partnershipBalls: 11,
  complete,
})

function detail(cards: InningsCard[] | null): MatchSummary {
  return {
    id: 'demo',
    title: 'Demo',
    status: 'live',
    edition: 3,
    lastSeq: 200,
    teams: { home: 'Comets', away: 'Hawks' },
    score: null,
    result: null,
    scorecard: cards ? { innings: cards, target: cards.length > 1 ? 161 : null, result: null, complete: false } : null,
  }
}

function renderCard(body: MatchSummary | null, offline = false) {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(body ? new Response(JSON.stringify(body)) : new Response('{}', { status: 500 }))),
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <ScorecardPanel matchId="demo" offline={offline} />
    </QueryClientProvider>,
  )
}

describe('ScorecardPanel', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows the current innings by default with batting and bowling tables', async () => {
    renderCard(detail([innings(1, 'Comets', 'Hawks', true), innings(2, 'Hawks', 'Comets', false)]))
    const batting = await screen.findByRole('table', { name: 'Batting, Hawks' })
    const rows = within(batting).getAllByRole('row')
    expect(rows[1]).toHaveTextContent('Hawks Opener')
    expect(rows[1]).toHaveTextContent('c X b Y')
    expect(within(rows[2]!).getByRole('rowheader')).toHaveTextContent('Hawks Anchor*not out')
    expect(screen.getByRole('table', { name: 'Bowling, Comets' })).toHaveTextContent('Comets Quick')
    expect(screen.getByText('Yet to bat: Tail One, Tail Two')).toBeInTheDocument()
    expect(screen.getByText('Target 161')).toBeInTheDocument()
    expect(screen.getByText(/Partnership:/)).toHaveTextContent('Partnership: 18 off 11 balls')
  })

  it('switches innings with a pressed-state toggle', async () => {
    const user = userEvent.setup()
    renderCard(detail([innings(1, 'Comets', 'Hawks', true), innings(2, 'Hawks', 'Comets', false)]))
    const first = await screen.findByRole('button', { name: 'Comets 160/7' })
    expect(first).toHaveAttribute('aria-pressed', 'false')
    await user.click(first)
    expect(first).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('table', { name: 'Batting, Comets' })).toBeInTheDocument()
    expect(screen.getByText('Did not bat: Tail One, Tail Two')).toBeInTheDocument()
    expect(screen.getByText(/1-41 \(Comets Opener, 5.2\)/)).toBeInTheDocument()
  })

  it('has empty, error and offline states', async () => {
    const { unmount } = renderCard(detail(null))
    expect(await screen.findByText(/once the first ball is bowled/)).toBeInTheDocument()
    unmount()

    const r2 = renderCard(null)
    expect(await screen.findByRole('alert')).toHaveTextContent('scorecard is unavailable')
    r2.unmount()

    renderCard(detail([innings(1, 'Comets', 'Hawks', false)]), true)
    expect(await screen.findByRole('status')).toHaveTextContent('Showing the last scorecard received')
  })
})
