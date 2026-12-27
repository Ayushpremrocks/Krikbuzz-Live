import { useEffect, useRef, useState } from 'react'
import { EmptyState } from '../../components/EmptyState'
import type { InningsCard } from './types'
import { useMatch } from './useMatch'

const num = (n: number) => n.toFixed(2)

function BattingTable({ card }: { card: InningsCard }) {
  return (
    <table className="w-full text-sm tabular-nums">
      <caption className="sr-only">
        Batting, {card.battingTeam}
      </caption>
      <thead className="text-xs uppercase tracking-wider text-mist [&_abbr]:no-underline">
        <tr>
          <th scope="col" className="py-1.5 text-left font-semibold">Batter</th>
          <th scope="col" className="w-9 text-right font-semibold"><abbr title="Runs">R</abbr></th>
          <th scope="col" className="w-9 text-right font-semibold"><abbr title="Balls">B</abbr></th>
          <th scope="col" className="w-8 text-right font-semibold"><abbr title="Fours">4s</abbr></th>
          <th scope="col" className="w-8 text-right font-semibold"><abbr title="Sixes">6s</abbr></th>
          <th scope="col" className="w-14 text-right font-semibold"><abbr title="Strike rate">SR</abbr></th>
        </tr>
      </thead>
      <tbody className="divide-y divide-night-700/70">
        {card.batting.map((b) => {
          const notOut = b.dismissal === 'not out'
          return (
            <tr key={b.name}>
              <th scope="row" className="py-1.5 pr-2 text-left font-normal">
                <span className={notOut ? 'font-semibold text-saffron-300' : ''}>
                  {b.name}
                  {notOut ? <span aria-hidden="true">*</span> : null}
                </span>
                <span className="block text-xs text-mist">{b.dismissal}</span>
              </th>
              <td className="text-right font-semibold">{b.runs}</td>
              <td className="text-right text-mist">{b.balls}</td>
              <td className="text-right text-mist">{b.fours}</td>
              <td className="text-right text-mist">{b.sixes}</td>
              <td className="text-right text-mist">{num(b.strikeRate)}</td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}

function BowlingTable({ card }: { card: InningsCard }) {
  return (
    <table className="w-full text-sm tabular-nums">
      <caption className="sr-only">
        Bowling, {card.bowlingTeam}
      </caption>
      <thead className="text-xs uppercase tracking-wider text-mist [&_abbr]:no-underline">
        <tr>
          <th scope="col" className="py-1.5 text-left font-semibold">Bowler</th>
          <th scope="col" className="w-10 text-right font-semibold"><abbr title="Overs">O</abbr></th>
          <th scope="col" className="w-8 text-right font-semibold"><abbr title="Maidens">M</abbr></th>
          <th scope="col" className="w-9 text-right font-semibold"><abbr title="Runs">R</abbr></th>
          <th scope="col" className="w-8 text-right font-semibold"><abbr title="Wickets">W</abbr></th>
          <th scope="col" className="w-14 text-right font-semibold"><abbr title="Economy">Econ</abbr></th>
        </tr>
      </thead>
      <tbody className="divide-y divide-night-700/70">
        {card.bowling.map((b) => (
          <tr key={b.name}>
            <th scope="row" className="py-1.5 pr-2 text-left font-normal">{b.name}</th>
            <td className="text-right">{b.overs}</td>
            <td className="text-right text-mist">{b.maidens}</td>
            <td className="text-right text-mist">{b.runs}</td>
            <td className="text-right font-semibold">{b.wickets}</td>
            <td className="text-right text-mist">{num(b.economy)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function Innings({ card }: { card: InningsCard }) {
  const x = card.extras
  return (
    <div className="space-y-4">
      <div className="flex items-baseline justify-between gap-3">
        <h3 className="font-display text-lg font-semibold uppercase tracking-wide">{card.battingTeam}</h3>
        <p className="font-display text-2xl font-bold tabular-nums">
          {card.runs}/{card.wickets} <span className="text-base text-mist">({card.overs} ov, RR {num(card.runRate)})</span>
        </p>
      </div>
      <div className="rounded-xl bg-night-800/60 p-3 ring-1 ring-night-700">
        <BattingTable card={card} />
        <p className="mt-2 border-t border-night-700 pt-2 text-sm">
          <span className="text-mist">Extras</span> <span className="font-semibold">{x.total}</span>{' '}
          <span className="text-xs text-mist">
            (wd {x.wides}, nb {x.noballs}, b {x.byes}, lb {x.legbyes})
          </span>
        </p>
        {card.didNotBat.length > 0 ? (
          <p className="mt-1 text-xs text-mist">
            {card.complete ? 'Did not bat' : 'Yet to bat'}: {card.didNotBat.join(', ')}
          </p>
        ) : null}
      </div>
      {card.fallOfWickets.length > 0 ? (
        <div>
          <h4 className="font-display text-sm font-semibold uppercase tracking-widest text-mist">Fall of wickets</h4>
          <p className="mt-1 text-sm">
            {card.fallOfWickets.map((f) => `${f.wicket}-${f.runs} (${f.player}, ${f.overs})`).join(' · ')}
          </p>
        </div>
      ) : null}
      {!card.complete && card.partnershipBalls > 0 ? (
        <p className="text-sm text-mist">
          Partnership: <span className="font-semibold text-chalk">{card.partnershipRuns}</span> off {card.partnershipBalls} balls
        </p>
      ) : null}
      <div className="rounded-xl bg-night-800/60 p-3 ring-1 ring-night-700">
        <BowlingTable card={card} />
      </div>
    </div>
  )
}

/**
 * The full card from the detail endpoint. It refetches when a new ball arrives on the socket
 * (at most once per 2 s), with a slow poll as a fallback if the socket is down but the API is up.
 */
export function ScorecardPanel({ matchId, offline, lastSeq = 0 }: { matchId: string; offline: boolean; lastSeq?: number }) {
  const match = useMatch(matchId, offline ? false : 15_000)
  const card = match.data?.scorecard
  const [chosen, setChosen] = useState<number | null>(null)
  const lastFetch = useRef(0)
  const { refetch } = match

  useEffect(() => {
    if (offline || lastSeq === 0) return
    const now = Date.now()
    if (now - lastFetch.current < 2_000) return
    lastFetch.current = now
    void refetch()
  }, [lastSeq, offline, refetch])

  if (match.isPending) {
    return (
      <div aria-busy="true" className="space-y-3">
        <div className="h-8 w-48 animate-pulse rounded bg-night-800" />
        <div className="h-64 animate-pulse rounded-xl bg-night-800" />
        <span className="sr-only">Loading scorecard</span>
      </div>
    )
  }
  if (match.isError && !card) {
    return (
      <p role="alert" className="rounded-xl bg-wicket-500/15 p-3 text-sm">
        The scorecard is unavailable right now. It will reload when the connection is back.
      </p>
    )
  }
  if (!card || card.innings.length === 0) {
    return <EmptyState title="Scorecard">The full card appears here once the first ball is bowled.</EmptyState>
  }

  const current = card.innings.at(-1)!.number
  const shown = card.innings.find((i) => i.number === (chosen ?? current)) ?? card.innings.at(-1)!

  return (
    <section aria-label="Scorecard" className="space-y-4">
      {offline || match.isError ? (
        <p role="status" className="rounded-lg bg-saffron-400/10 px-3 py-2 text-sm text-saffron-300">
          Showing the last scorecard received. It updates when you are back online.
        </p>
      ) : null}
      {card.result ? (
        <p className="font-display text-lg font-semibold uppercase tracking-wide text-saffron-400">{card.result}</p>
      ) : card.target != null ? (
        <p className="text-sm text-mist">Target {card.target}</p>
      ) : null}
      {card.innings.length > 1 ? (
        <div role="group" aria-label="Choose innings" className="grid grid-cols-2 gap-2">
          {card.innings.map((i) => (
            <button
              key={i.number}
              type="button"
              aria-pressed={i.number === shown.number}
              onClick={() => setChosen(i.number)}
              className={`rounded-lg px-3 py-2 text-sm font-semibold ring-1 ${i.number === shown.number ? 'bg-saffron-400 text-night-950 ring-saffron-400' : 'bg-night-950/60 ring-night-700'}`}
            >
              {i.battingTeam} {i.runs}/{i.wickets}
            </button>
          ))}
        </div>
      ) : null}
      <Innings card={shown} />
    </section>
  )
}
