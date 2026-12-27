import { EmptyState } from '../../components/EmptyState'
import { InningsSummaryCard } from './InningsSummaryCard'
import { chipText, currentOver, deliveryLabel, isModelLine, WICKET_WORDS, type FeedState } from './feed'
import type { BallMsg } from './types'
import type { FeedStatus } from './useMatchFeed'

function chipTone(b: BallMsg): string {
  const offBat = !b.extras || b.extras.type === 'noball'
  if (b.wicket) return 'bg-wicket-500 text-chalk'
  if (offBat && b.runsBat === 6) return 'bg-six-400 text-chalk'
  if (offBat && b.runsBat === 4) return 'bg-pitch-500 text-chalk'
  if (b.extras?.type === 'wide' || b.extras?.type === 'noball') return 'bg-night-700 text-saffron-300'
  return 'bg-night-800 text-chalk ring-1 ring-night-700'
}

function describe(b: BallMsg): string {
  if (b.wicket) {
    const by = b.wicket.fielder ? ` (${b.wicket.fielder})` : ''
    return `OUT! ${b.wicket.playerOut} ${WICKET_WORDS[b.wicket.kind] ?? b.wicket.kind}${by}`
  }
  const x = b.extras
  if (x?.type === 'wide') return x.runs > 1 ? `${x.runs} wides` : 'Wide'
  if (x?.type === 'noball') return `No ball${b.runsBat ? `, ${b.runsBat} off the bat` : ''}`
  if (x?.type === 'bye') return `${x.runs} ${x.runs === 1 ? 'bye' : 'byes'}`
  if (x?.type === 'legbye') return `${x.runs} leg ${x.runs === 1 ? 'bye' : 'byes'}`
  if (b.runsBat === 6) return 'SIX'
  if (b.runsBat === 4) return 'FOUR'
  if (b.runsBat === 0) return 'No run'
  return `${b.runsBat} ${b.runsBat === 1 ? 'run' : 'runs'}`
}

export function FeedBanner({ status, failure }: { status: FeedStatus; failure: string | null }) {
  const text =
    status === 'offline'
      ? 'You are offline. The feed resumes from the last ball when you reconnect.'
      : status === 'reconnecting'
        ? 'Reconnecting… missed balls will be replayed.'
        : status === 'replaying'
          ? 'Catching up…'
          : status === 'failed'
            ? (failure ?? 'This match is not available.')
            : null
  if (!text) return null
  const bad = status === 'failed' || status === 'offline'
  return (
    <p role="status" className={`rounded-lg px-3 py-2 text-sm ${bad ? 'bg-wicket-500/15 text-chalk' : 'bg-saffron-400/10 text-saffron-300'}`}>
      {text}
    </p>
  )
}

export function LiveFeed({
  feed,
  status,
  failure,
  matchId,
}: {
  feed: FeedState
  status: FeedStatus
  failure: string | null
  /** Shows the latest innings summary when given. */
  matchId?: string
}) {
  const over = currentOver(feed)
  const recent = feed.balls.slice(-60).reverse()

  return (
    <section className="space-y-4" aria-label="Ball by ball">
      <FeedBanner status={status} failure={failure} />
      {matchId ? <InningsSummaryCard matchId={matchId} edition={feed.edition} /> : null}
      {recent.length === 0 ? (
        status === 'connecting' || status === 'replaying' ? (
          <div className="space-y-2" aria-busy="true">
            {[0, 1, 2].map((i) => (
              <div key={i} className="h-16 animate-pulse rounded-xl bg-night-800" />
            ))}
            <span className="sr-only">Loading deliveries</span>
          </div>
        ) : (
          <EmptyState title="Ball by ball">Every delivery and its commentary lands here the moment it is bowled.</EmptyState>
        )
      ) : (
        <>
          <div>
            <h2 className="font-display text-sm font-semibold uppercase tracking-widest text-mist">
              This over · {over[0] ? `Over ${over[0].over}, ${over[0].bowler}` : ''}
            </h2>
            <ol className="mt-2 flex flex-wrap gap-1.5" aria-label="Deliveries this over">
              {over.map((b) => (
                <li
                  key={b.seq}
                  className={`flex h-9 min-w-9 items-center justify-center rounded-full px-2 font-display text-base font-bold ${chipTone(b)}`}
                  aria-label={`${deliveryLabel(b)} ${describe(b)}`}
                >
                  {chipText(b)}
                </li>
              ))}
            </ol>
          </div>
          <ol className="space-y-2" aria-label="Recent deliveries, newest first">
            {recent.map((b) => (
              <li key={b.seq} className={`rounded-xl bg-night-800/70 p-3 ring-1 ${b.wicket ? 'ring-wicket-500/70' : 'ring-night-700'}`}>
                <div className="flex items-start gap-3">
                  <span className="w-10 shrink-0 font-display text-lg font-bold tabular-nums text-mist">{deliveryLabel(b)}</span>
                  <div className="min-w-0 flex-1">
                    <p className="text-sm">
                      <span className="text-mist">
                        {b.bowler} to {b.batter},
                      </span>{' '}
                      <strong className="font-semibold">{describe(b)}</strong>
                      {b.freeHit ? <span className="ml-2 rounded bg-saffron-400 px-1.5 text-xs font-bold text-night-950">FREE HIT</span> : null}
                    </p>
                    {feed.commentary[b.seq] ? (
                      <p className="mt-1 text-sm text-chalk/90">
                        {feed.commentary[b.seq]}
                        {isModelLine(feed, b.seq) ? (
                          <span className="ml-1.5 rounded bg-six-400/25 px-1 align-middle text-[10px] font-bold uppercase tracking-wider text-six-400">
                            AI<span className="sr-only"> commentary, checked against the ball data</span>
                          </span>
                        ) : null}
                      </p>
                    ) : null}
                  </div>
                  <span className="shrink-0 text-xs tabular-nums text-mist">
                    {b.score.runs}/{b.score.wickets}
                  </span>
                </div>
              </li>
            ))}
          </ol>
        </>
      )}
    </section>
  )
}
