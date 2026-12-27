import { useEffect, useState } from 'react'
import type { Moment } from './useMatchFeed'

const STYLE: Record<Moment['kind'], { text: string; className: string }> = {
  wicket: { text: 'Wicket!', className: 'bg-wicket-500 text-chalk' },
  six: { text: 'Six!', className: 'bg-six-400 text-chalk' },
  four: { text: 'Four!', className: 'bg-pitch-500 text-chalk' },
}

export const MOMENT_MS = 2_400

/**
 * A broadcast-style flash for live wickets and boundaries, shown for one ball's length. It is
 * decorative (aria-hidden): the live region already announces wickets, and boundaries are not
 * announced by design. With reduced motion it appears without the slide.
 */
export function MomentBanner({ moment }: { moment: Moment | null }) {
  const [shown, setShown] = useState<Moment | null>(null)

  useEffect(() => {
    if (!moment) return
    setShown(moment)
    const t = setTimeout(() => setShown((m) => (m?.seq === moment.seq ? null : m)), MOMENT_MS)
    return () => clearTimeout(t)
  }, [moment])

  if (!shown) return null
  const s = STYLE[shown.kind]
  return (
    <div
      aria-hidden="true"
      data-moment={shown.kind}
      key={shown.seq}
      className={`moment-in pointer-events-none absolute inset-x-3 -bottom-4 z-30 rounded-lg py-1.5 text-center font-display text-2xl font-bold uppercase italic tracking-[0.2em] shadow-lg shadow-black/40 ${s.className}`}
    >
      {s.text}
    </div>
  )
}
