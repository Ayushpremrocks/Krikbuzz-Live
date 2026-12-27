import { useEffect, useState, type RefObject } from 'react'
import type { BallMsg } from './types'

/** True while at least half the element is on screen (true where IntersectionObserver is missing). */
export function useOnScreen(ref: RefObject<HTMLElement | null>): boolean {
  const [on, setOn] = useState(true)
  useEffect(() => {
    const el = ref.current
    if (!el || typeof IntersectionObserver === 'undefined') return
    const io = new IntersectionObserver(([entry]) => setOn((entry?.intersectionRatio ?? 1) >= 0.5), {
      threshold: [0, 0.5, 1],
    })
    io.observe(el)
    return () => io.disconnect()
  }, [ref])
  return on
}

/**
 * A one-line score pinned above the tabs once the big scorebug has scrolled away, so the
 * score stays in view while reading chat or the card. Hidden from assistive tech: the full
 * scorebug is the accessible source and stays in the document.
 */
export function ScoreStrip({ last, visible }: { last?: BallMsg; visible: boolean }) {
  if (!visible || !last) return null
  return (
    <div aria-hidden="true" data-testid="score-strip" className="flex items-baseline justify-between gap-3 px-4 py-1.5 text-sm">
      <span className="font-display font-semibold uppercase tracking-wide text-mist">
        Inn {last.innings} · {last.score.overs} ov
      </span>
      <span className="font-display text-lg font-bold tabular-nums">
        {last.score.runs}/{last.score.wickets}
        {last.target != null ? (
          <span className="ml-2 text-sm font-semibold text-saffron-300">
            need {Math.max(0, last.target - last.score.runs)} off {120 - last.score.legalBalls}
          </span>
        ) : null}
      </span>
    </div>
  )
}
