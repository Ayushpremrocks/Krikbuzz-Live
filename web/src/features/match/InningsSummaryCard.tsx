import { useState } from 'react'
import { useSummaries } from './summaries'

/**
 * G2 on the Live tab: the latest innings summary with its three highlights. Highlights are
 * computed from the balls; the summary line may be model-written (then it carries the AI badge,
 * and it passed the server's grounding check). Not a live region: wickets and overs only.
 */
export function InningsSummaryCard({ matchId, edition }: { matchId: string; edition: number | null }) {
  const summaries = useSummaries(matchId)
  const [hidden, setHidden] = useState<string | null>(null)
  const latest = summaries.data?.summaries[0]
  if (!latest) return null
  const id = `${latest.edition}-${latest.innings}`
  if (hidden === id) return null
  const earlier = edition !== null && latest.edition < edition

  return (
    <article aria-labelledby={`summary-${id}`} className="rounded-xl bg-gradient-to-br from-night-800 to-night-900 p-4 ring-1 ring-saffron-400/40">
      <div className="flex items-start justify-between gap-3">
        <h2 id={`summary-${id}`} className="font-display text-base font-semibold uppercase tracking-widest text-saffron-300">
          {earlier ? `Last edition · innings ${latest.innings}` : `Innings ${latest.innings} summary`}
        </h2>
        <button
          type="button"
          onClick={() => setHidden(id)}
          className="-m-1 rounded p-1 text-xs text-mist hover:text-chalk"
          aria-label="Hide summary"
        >
          Hide
        </button>
      </div>
      <p className="mt-2 text-sm">
        {latest.summary}
        {latest.source !== 'template' ? (
          <span className="ml-1.5 rounded bg-six-400/25 px-1 align-middle text-[10px] font-bold uppercase tracking-wider text-six-400">
            AI<span className="sr-only"> summary, checked against the match data</span>
          </span>
        ) : null}
      </p>
      <ol className="mt-3 space-y-1.5 text-sm" aria-label="Highlights">
        {latest.highlights.map((h, i) => (
          <li key={i} className="flex gap-2">
            <span className="font-display font-bold text-saffron-400" aria-hidden="true">
              {i + 1}
            </span>
            <span>{h}</span>
          </li>
        ))}
      </ol>
    </article>
  )
}
