import type { ReactNode } from 'react'

type Tone = 'ok' | 'warn' | 'bad'

const toneClass: Record<Tone, string> = {
  ok: 'bg-pitch-500/15 text-pitch-400 ring-pitch-500/40',
  warn: 'bg-saffron-400/15 text-saffron-300 ring-saffron-400/40',
  bad: 'bg-wicket-500/15 text-red-300 ring-wicket-500/40',
}

const dotClass: Record<Tone, string> = {
  ok: 'bg-pitch-400',
  warn: 'bg-saffron-400 motion-safe:animate-pulse',
  bad: 'bg-wicket-500',
}

export function StatusPill({ tone, children }: { tone: Tone; children: ReactNode }) {
  return (
    <span className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium ring-1 ${toneClass[tone]}`}>
      <span aria-hidden="true" className={`size-1.5 rounded-full ${dotClass[tone]}`} />
      {children}
    </span>
  )
}
