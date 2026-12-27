import { useId, useState } from 'react'
import { EmptyState } from '../../components/EmptyState'
import { ApiError } from '../../lib/api'
import { requestSignIn } from '../auth/signInRequest'
import { useSession } from '../auth/session'
import { BUCKETS, type BucketId, type Prediction, useLeaderboard, useMyPredictions, useOpenWindow, usePredict } from './api'

function lockText(balls: number): string {
  if (balls <= 0) return 'Locks with the next ball'
  return `Locks in ${balls} ${balls === 1 ? 'ball' : 'balls'}`
}

function outcome(p: Prediction): string {
  if (p.status === 'pending') return 'Waiting for the over'
  if (p.status === 'void') return 'Void: the over was not bowled'
  return `${p.actualRuns} runs · ${p.points} ${p.points === 1 ? 'point' : 'points'}`
}

function PredictForm({ matchId }: { matchId: string }) {
  const session = useSession()
  const open = useOpenWindow(matchId)
  const predict = usePredict(matchId)
  const [choice, setChoice] = useState<BucketId | null>(null)
  const ids = useId()

  if (open.isPending) {
    return <div aria-busy="true" className="h-40 animate-pulse rounded-2xl bg-night-800" />
  }
  if (open.isError || !open.data) {
    return (
      <p role="alert" className="rounded-xl bg-wicket-500/15 p-3 text-sm">
        Could not load the next over. {open.error instanceof ApiError && open.error.status === 0 ? 'You look offline.' : 'Retrying…'}
      </p>
    )
  }

  const w = open.data
  const mine = w.myPrediction
  const heading = `Innings ${w.innings} · Over ${w.over}`

  return (
    <section aria-labelledby={`${ids}-h`} className="rounded-2xl bg-night-800/70 p-4 ring-1 ring-night-700">
      <div className="flex items-baseline justify-between gap-3">
        <h2 id={`${ids}-h`} className="font-display text-xl font-semibold uppercase tracking-wide">
          {heading}
        </h2>
        <span className="text-xs text-saffron-300">{w.available ? lockText(w.ballsUntilLock) : 'Next match'}</span>
      </div>
      <p className="mt-1 text-sm text-mist">How many runs will this over bring? Extras count.</p>

      {!w.available && !mine ? (
        <p className="mt-4 rounded-xl bg-night-950/60 p-3 text-sm text-mist">
          This is the last over of the match. Calls for the next match open the moment it ends.
        </p>
      ) : mine ? (
        <p className="mt-4 rounded-xl bg-pitch-500/15 p-3 text-sm">
          Your call: <strong className="font-display text-lg">{mine.bucket}</strong> runs. Scored when the over ends.
        </p>
      ) : !session ? (
        <div className="mt-4 flex items-center justify-between gap-3 rounded-xl bg-night-950/60 p-3 text-sm">
          <span className="text-mist">Sign in to predict and climb the leaderboard.</span>
          <button
            type="button"
            onClick={requestSignIn}
            className="rounded-lg bg-saffron-400 px-3 py-2 font-semibold text-night-950 hover:bg-saffron-300"
          >
            Sign in
          </button>
        </div>
      ) : (
        <form
          className="mt-4"
          onSubmit={(e) => {
            e.preventDefault()
            if (choice) predict.mutate({ innings: w.innings, over: w.over, bucket: choice })
          }}
        >
          <fieldset>
            <legend className="sr-only">Runs in over {w.over}</legend>
            <div className="grid grid-cols-3 gap-2">
              {BUCKETS.map((b) => (
                <label
                  key={b}
                  className={`flex cursor-pointer flex-col items-center rounded-xl px-2 py-3 ring-2 transition-colors has-[:focus-visible]:outline has-[:focus-visible]:outline-3 has-[:focus-visible]:outline-saffron-400 ${
                    choice === b ? 'bg-saffron-400 text-night-950 ring-saffron-400' : 'bg-night-950/60 ring-night-700 hover:ring-saffron-400/60'
                  }`}
                >
                  <input
                    type="radio"
                    name={`${ids}-bucket`}
                    value={b}
                    checked={choice === b}
                    onChange={() => setChoice(b)}
                    className="sr-only"
                  />
                  <span className="font-display text-2xl font-bold">{b}</span>
                  <span className="text-xs opacity-80">runs</span>
                </label>
              ))}
            </div>
          </fieldset>
          {predict.isError ? (
            <p role="alert" className="mt-3 text-sm text-red-300">
              {predict.error.message}
            </p>
          ) : null}
          <button
            type="submit"
            disabled={!choice || predict.isPending}
            className="mt-3 w-full rounded-xl bg-pitch-500 py-3 font-display text-lg font-semibold uppercase tracking-wide disabled:opacity-50"
          >
            {predict.isPending ? 'Locking in…' : 'Lock it in'}
          </button>
        </form>
      )}
    </section>
  )
}

function MyPredictions({ matchId }: { matchId: string }) {
  const session = useSession()
  const mine = useMyPredictions(matchId)
  if (!session || !mine.data || mine.data.predictions.length === 0) return null
  return (
    <section aria-label="Your predictions">
      <h2 className="font-display text-sm font-semibold uppercase tracking-widest text-mist">Your calls</h2>
      <ul className="mt-2 space-y-1.5">
        {mine.data.predictions.slice(0, 8).map((p) => (
          <li key={p.id} className="flex items-center justify-between rounded-lg bg-night-800/60 px-3 py-2 text-sm">
            <span>
              Over {p.over}
              {p.innings === 2 ? ' (chase)' : ''} · <strong>{p.bucket}</strong>
            </span>
            <span className={p.status === 'scored' && p.points > 0 ? 'text-pitch-400' : 'text-mist'}>{outcome(p)}</span>
          </li>
        ))}
      </ul>
    </section>
  )
}

export function Leaderboard({ matchId }: { matchId: string }) {
  const session = useSession()
  const board = useLeaderboard(matchId)
  return (
    <section aria-labelledby="leaderboard-h">
      <h2 id="leaderboard-h" className="font-display text-sm font-semibold uppercase tracking-widest text-mist">
        Leaderboard
      </h2>
      {board.isPending ? (
        <div aria-busy="true" className="mt-2 h-24 animate-pulse rounded-xl bg-night-800" />
      ) : board.isError ? (
        <p role="alert" className="mt-2 text-sm text-mist">
          Leaderboard unavailable right now.
        </p>
      ) : board.data.leaderboard.length === 0 ? (
        <div className="mt-2">
          <EmptyState title="No scores yet">Be the first: call the next over.</EmptyState>
        </div>
      ) : (
        <ol className="mt-2 divide-y divide-night-700 overflow-hidden rounded-xl bg-night-800/60 ring-1 ring-night-700">
          {board.data.leaderboard.map((r) => {
            const me = session?.user.id === r.userId
            return (
              <li key={r.userId} className={`flex items-center gap-3 px-3 py-2 text-sm ${me ? 'bg-saffron-400/10' : ''}`} aria-current={me ? 'true' : undefined}>
                <span className="w-6 text-right font-display text-lg font-bold tabular-nums text-mist">{r.rank}</span>
                <span className="flex-1 truncate">
                  {r.name}
                  {me ? <span className="ml-1 text-xs text-saffron-300">(you)</span> : null}
                </span>
                <span className="text-xs text-mist">{r.predictions} {r.predictions === 1 ? 'call' : 'calls'}</span>
                <span className="w-12 text-right font-display text-lg font-bold tabular-nums">{r.points}</span>
              </li>
            )
          })}
        </ol>
      )}
    </section>
  )
}

export function PredictPanel({ matchId }: { matchId: string }) {
  return (
    <div className="space-y-5">
      <PredictForm matchId={matchId} />
      <MyPredictions matchId={matchId} />
      <Leaderboard matchId={matchId} />
    </div>
  )
}
