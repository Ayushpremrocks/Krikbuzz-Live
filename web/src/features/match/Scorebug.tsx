import type { BallMsg, MatchSummary } from './types'

const MAX_BALLS = 120

/**
 * The broadcast scorebug. The live ball's score wins over the REST summary, because it is
 * newer; the summary supplies team names and the first innings for the chase line.
 */
export function Scorebug({ match, last, pending, error }: { match?: MatchSummary; last?: BallMsg; pending: boolean; error: boolean }) {
  if (pending && !last) {
    return (
      <div aria-busy="true" className="animate-pulse">
        <div className="h-5 w-40 rounded bg-night-700" />
        <div className="mt-2 h-8 w-28 rounded bg-night-700" />
        <span className="sr-only">Loading score</span>
      </div>
    )
  }
  if (error && !last) {
    return <p className="font-display text-lg uppercase tracking-wide text-mist">Score unavailable. Retrying…</p>
  }
  if (!match?.teams || !match.score) {
    return <p className="font-display text-lg uppercase tracking-wide text-mist">First ball coming up</p>
  }

  const sameInnings = last && last.edition === match.edition && last.innings >= match.score.innings
  const innings = sameInnings ? last.innings : match.score.innings
  const runs = sameInnings ? last.score.runs : match.score.runs
  const wickets = sameInnings ? last.score.wickets : match.score.wickets
  const overs = sameInnings ? last.score.overs : match.score.overs
  const runRate = sameInnings ? last.score.runRate : match.score.runRate
  const target = sameInnings ? (last.target ?? match.score.target) : match.score.target
  const legalBalls = sameInnings ? last.score.legalBalls : null

  // The summary can trail the socket by one innings until its refetch lands: then the other side bats.
  const other = (team: string) => (team === match.teams!.home ? match.teams!.away : match.teams!.home)
  const batting = innings === match.score.innings ? match.score.battingTeam : other(match.score.battingTeam)
  const bowling = other(batting)
  const firstInnings = innings === 2 ? match.innings?.find((i) => i.innings === 1) : undefined
  const need = target != null && legalBalls != null ? target - runs : null
  const result = match.result

  return (
    <div>
      <p className="text-xs uppercase tracking-widest text-mist">
        Edition {match.edition} · {match.teams.home} v {match.teams.away}
      </p>
      <div className="mt-1 flex items-baseline justify-between gap-3">
        <p className="font-display text-lg font-semibold uppercase tracking-wide">{batting}</p>
        <p className="font-display text-3xl font-bold tabular-nums leading-none" aria-label={`${runs} for ${wickets} in ${overs} overs`}>
          {runs}/{wickets} <span className="text-lg font-semibold text-mist">({overs})</span>
        </p>
      </div>
      <p className="mt-1 text-sm text-mist">
        <span>RR {runRate.toFixed(2)}</span>
        {firstInnings ? (
          <span>
            {' '}
            · {bowling} {firstInnings.runs}/{firstInnings.wickets}
          </span>
        ) : null}
      </p>
      {result ? (
        <p className="mt-2 font-display text-lg font-semibold uppercase tracking-wide text-saffron-400">{result}</p>
      ) : need != null && legalBalls != null && need > 0 ? (
        <p className="mt-2 text-sm font-semibold text-saffron-300">
          Need {need} from {MAX_BALLS - legalBalls} balls
        </p>
      ) : null}
    </div>
  )
}
