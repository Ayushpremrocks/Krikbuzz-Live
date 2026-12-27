import { useState } from 'react'
import { EmptyState } from './components/EmptyState'
import { StatusPill } from './components/StatusPill'
import { Tabs, type TabDef } from './components/Tabs'
import { AccountPanel } from './features/auth/AccountPanel'
import { useHealth } from './features/system/useHealth'
import { useRealtimeProbe } from './features/system/useRealtimeProbe'

type TabId = 'live' | 'predict' | 'chat' | 'ask'

function SystemStatus() {
  const health = useHealth()
  const probe = useRealtimeProbe()

  const api = health.isPending ? (
    <StatusPill tone="warn">API checking</StatusPill>
  ) : health.isError ? (
    <StatusPill tone="bad">API offline</StatusPill>
  ) : (
    <StatusPill tone="ok">API online</StatusPill>
  )

  const realtime =
    probe.status === 'open' ? (
      <StatusPill tone="ok">
        Live link{probe.rttMs !== null ? ` · ${probe.rttMs} ms` : ''}
        {probe.instance ? ` · ${probe.instance}` : ''}
      </StatusPill>
    ) : probe.status === 'reconnecting' ? (
      <StatusPill tone="warn">Reconnecting</StatusPill>
    ) : (
      <StatusPill tone="warn">Connecting</StatusPill>
    )

  return (
    <div className="flex flex-wrap items-center gap-2" aria-label="System status">
      {api}
      {realtime}
    </div>
  )
}

export default function App() {
  const [tab, setTab] = useState<TabId>('live')

  const tabs: TabDef<TabId>[] = [
    {
      id: 'live',
      label: 'Live',
      panel: <EmptyState title="Ball by ball">Every delivery, commentary and over summary lands here the moment it is bowled.</EmptyState>,
    },
    {
      id: 'predict',
      label: 'Predict',
      panel: <EmptyState title="Call the next over">Pick how many runs the next over brings before the first ball and climb the leaderboard.</EmptyState>,
    },
    {
      id: 'chat',
      label: 'Chat',
      panel: <EmptyState title="Fan chat">Talk the match with every fan watching. Sign in to join the conversation.</EmptyState>,
    },
    {
      id: 'ask',
      label: 'Ask',
      panel: <EmptyState title="Ask the match">Questions like "who is the top scorer?" answered straight from the ball data.</EmptyState>,
    },
  ]

  return (
    <div className="mx-auto flex min-h-dvh w-full max-w-xl flex-col bg-night-900 shadow-2xl shadow-black/40">
      <header className="sticky top-0 z-20 border-b border-night-700 bg-gradient-to-b from-night-800 to-night-900 px-4 pb-3 pt-[max(0.75rem,env(safe-area-inset-top))]">
        <div className="flex items-center justify-between gap-3">
          <h1 className="font-display text-2xl font-bold uppercase italic leading-none tracking-wide">
            Krik<span className="text-saffron-400">buzz</span> <span className="sr-only">Live</span>
          </h1>
          <span className="rounded bg-wicket-500 px-2 py-0.5 font-display text-sm font-bold uppercase tracking-widest" aria-hidden="true">
            Live
          </span>
        </div>
        <div className="mt-3">
          <AccountPanel />
        </div>
        <div className="mt-3 rounded-xl bg-night-950/60 p-3 ring-1 ring-night-700">
          <p className="font-display text-lg uppercase tracking-wide text-mist">Match centre warming up</p>
          <div className="mt-2">
            <SystemStatus />
          </div>
        </div>
      </header>
      <main className="flex-1">
        <Tabs label="Match centre" tabs={tabs} selected={tab} onSelect={setTab} />
      </main>
    </div>
  )
}
