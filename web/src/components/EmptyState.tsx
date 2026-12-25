import type { ReactNode } from 'react'

export function EmptyState({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="rounded-2xl border border-dashed border-night-700 px-5 py-10 text-center">
      <h2 className="font-display text-xl font-semibold uppercase tracking-wide text-chalk">{title}</h2>
      {children ? <p className="mx-auto mt-2 max-w-xs text-sm text-mist">{children}</p> : null}
    </div>
  )
}
