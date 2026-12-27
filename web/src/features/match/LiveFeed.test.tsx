import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { ball } from '../../test/balls'
import { addBall, addCommentary, emptyFeed } from './feed'
import { LiveFeed } from './LiveFeed'
import { Scorebug } from './Scorebug'
import type { MatchSummary } from './types'

const summary: MatchSummary = {
  id: 'demo',
  title: 'Krikbuzz Demo Series',
  status: 'live',
  edition: 1,
  lastSeq: 140,
  teams: { home: 'Coastal Comets', away: 'Highland Hawks' },
  score: { innings: 2, battingTeam: 'Highland Hawks', runs: 120, wickets: 4, overs: '15.0', runRate: 8, target: 161 },
  result: null,
  innings: [
    { innings: 1, team: 'Coastal Comets', runs: 160, wickets: 7, overs: '20.0' },
    { innings: 2, team: 'Highland Hawks', runs: 120, wickets: 4, overs: '15.0' },
  ],
}

describe('LiveFeed', () => {
  it('marks model-written commentary with an AI badge, and template lines without one', () => {
    let feed = addBall(emptyFeed, ball(1, 3, 1, { commentary: 'Tidy over.', commentarySource: 'template' }))
    feed = addBall(feed, ball(2, 3, 2))
    feed = addCommentary(feed, 2, 'Beaten outside off by Dhillon.', 'groq')
    render(<LiveFeed feed={feed} status="live" failure={null} />)
    const items = within(screen.getByRole('list', { name: 'Recent deliveries, newest first' })).getAllByRole('listitem')
    expect(items[0]).toHaveTextContent('AI commentary, checked against the ball data')
    expect(items[1]).not.toHaveTextContent('AI')
  })

  it('shows the newest delivery first with its commentary, and this over as chips', () => {
    let feed = addBall(emptyFeed, ball(1, 3, 1))
    feed = addBall(feed, ball(2, 3, 2, { runsBat: 6, totalRuns: 6 }))
    feed = addCommentary(feed, 2, 'Launched over long-on!')
    render(<LiveFeed feed={feed} status="live" failure={null} />)

    const items = within(screen.getByRole('list', { name: 'Recent deliveries, newest first' })).getAllByRole('listitem')
    expect(items[0]).toHaveTextContent('2.2')
    expect(items[0]).toHaveTextContent('SIX')
    expect(items[0]).toHaveTextContent('Launched over long-on!')
    const chips = within(screen.getByRole('list', { name: 'Deliveries this over' })).getAllByRole('listitem')
    expect(chips.map((c) => c.textContent)).toEqual(['•', '6'])
    expect(chips[1]).toHaveAccessibleName('2.2 SIX')
  })

  it('shows a loading state before the first ball and an empty state once live', () => {
    const { rerender } = render(<LiveFeed feed={emptyFeed} status="connecting" failure={null} />)
    expect(screen.getByText('Loading deliveries')).toBeInTheDocument()
    rerender(<LiveFeed feed={emptyFeed} status="live" failure={null} />)
    expect(screen.getByRole('heading', { name: 'Ball by ball' })).toBeInTheDocument()
  })

  it('explains reconnecting, offline and rejected states', () => {
    const feed = addBall(emptyFeed, ball(1))
    const { rerender } = render(<LiveFeed feed={feed} status="reconnecting" failure={null} />)
    expect(screen.getByRole('status')).toHaveTextContent('Reconnecting… missed balls will be replayed.')
    rerender(<LiveFeed feed={feed} status="offline" failure={null} />)
    expect(screen.getByRole('status')).toHaveTextContent('You are offline')
    rerender(<LiveFeed feed={feed} status="failed" failure="Unknown match." />)
    expect(screen.getByRole('status')).toHaveTextContent('Unknown match.')
  })
})

describe('Scorebug', () => {
  it('prefers the live ball over the summary and shows the chase', () => {
    const last = ball(141, 16, 1, {
      innings: 2,
      runsBat: 4,
      totalRuns: 4,
      score: { runs: 124, wickets: 4, legalBalls: 91, overs: '15.1', runRate: 8.18 },
      target: 161,
    })
    render(<Scorebug match={summary} last={last} pending={false} error={false} />)
    expect(screen.getByText('Highland Hawks')).toBeInTheDocument()
    expect(screen.getByLabelText('124 for 4 in 15.1 overs')).toBeInTheDocument()
    expect(screen.getByText('Need 37 from 29 balls')).toBeInTheDocument()
    expect(screen.getByText(/Coastal Comets 160\/7/)).toBeInTheDocument()
  })

  it('switches to the chasing side when the socket is an innings ahead of the summary', () => {
    const first: MatchSummary = { ...summary, score: { ...summary.score!, innings: 1, battingTeam: 'Coastal Comets', target: null } }
    const last = ball(122, 1, 1, { innings: 2, score: { runs: 0, wickets: 0, legalBalls: 1, overs: '0.1', runRate: 0 }, target: 161 })
    render(<Scorebug match={first} last={last} pending={false} error={false} />)
    expect(screen.getByText('Highland Hawks')).toBeInTheDocument()
  })

  it('shows the result once the edition ends', () => {
    render(<Scorebug match={{ ...summary, result: 'Coastal Comets won by 12 runs' }} pending={false} error={false} />)
    expect(screen.getByText('Coastal Comets won by 12 runs')).toBeInTheDocument()
  })

  it('has loading and error states', () => {
    const { rerender } = render(<Scorebug pending error={false} />)
    expect(screen.getByText('Loading score')).toBeInTheDocument()
    rerender(<Scorebug pending={false} error />)
    expect(screen.getByText('Score unavailable. Retrying…')).toBeInTheDocument()
  })
})
