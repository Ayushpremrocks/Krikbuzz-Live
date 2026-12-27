import { useQueryClient } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { StatusPill } from './components/StatusPill'
import { Tabs, type TabDef } from './components/Tabs'
import { AskPanel } from './features/ask/AskPanel'
import { AccountPanel } from './features/auth/AccountPanel'
import { LiveFeed } from './features/match/LiveFeed'
import { MomentBanner } from './features/match/MomentBanner'
import { ScorecardPanel } from './features/match/ScorecardPanel'
import { ScoreStrip, useOnScreen } from './features/match/ScoreStrip'
import { addSummary, summaryKey } from './features/match/summaries'
import { Scorebug } from './features/match/Scorebug'
import { matchKey, useMatch } from './features/match/useMatch'
import { useMatchFeed, type MatchFeed } from './features/match/useMatchFeed'
import { addChatMessage, chatKey } from './features/chat/api'
import { ChatPanel } from './features/chat/ChatPanel'
import { predictKeys } from './features/predict/api'
import { PredictPanel } from './features/predict/PredictPanel'
import { WicketAlerts } from './features/push/WicketAlerts'
import { useHealth } from './features/system/useHealth'

type TabId = 'live' | 'card' | 'predict' | 'chat' | 'ask'

const MATCH_ID = 'demo'

function SystemStatus({ probe }: { probe: MatchFeed }) {
  const health = useHealth()

  const api = health.isPending ? (
    <StatusPill tone="warn">API checking</StatusPill>
  ) : health.isError ? (
    <StatusPill tone="bad">API offline</StatusPill>
  ) : (
    <StatusPill tone="ok">API online</StatusPill>
  )

  const realtime =
    probe.status === 'live' ? (
      <StatusPill tone="ok">
        Live{probe.rttMs !== null ? ` · ${probe.rttMs} ms` : ''}
        {probe.instance ? ` · ${probe.instance}` : ''}
      </StatusPill>
    ) : probe.status === 'replaying' ? (
      <StatusPill tone="warn">Catching up</StatusPill>
    ) : probe.status === 'reconnecting' ? (
      <StatusPill tone="warn">Reconnecting</StatusPill>
    ) : probe.status === 'offline' ? (
      <StatusPill tone="bad">Offline</StatusPill>
    ) : probe.status === 'failed' ? (
      <StatusPill tone="bad">Feed unavailable</StatusPill>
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
  const scorebugRef = useRef<HTMLDivElement>(null)
  const scorebugOnScreen = useOnScreen(scorebugRef)
  const queryClient = useQueryClient()
  const match = useMatch(MATCH_ID)
  const refresh = () => void queryClient.invalidateQueries({ queryKey: matchKey(MATCH_ID) })
  const refreshPredictions = () => void queryClient.invalidateQueries({ queryKey: ['predictions', MATCH_ID] })
  const live = useMatchFeed(MATCH_ID, {
    onEvent: refresh,
    onCaughtUp: () => {
      refresh()
      refreshPredictions()
      void queryClient.invalidateQueries({ queryKey: chatKey(MATCH_ID) })
      void queryClient.invalidateQueries({ queryKey: summaryKey(MATCH_ID) })
      void queryClient.invalidateQueries({ queryKey: predictKeys.leaderboard(MATCH_ID) })
    },
    onChat: (m) => addChatMessage(queryClient, MATCH_ID, m),
    onSummary: (s) => addSummary(queryClient, MATCH_ID, s),
    onPrediction: (m) => {
      if (m.type === 'leaderboard') queryClient.setQueryData(predictKeys.leaderboard(MATCH_ID), { leaderboard: m.top })
      else refreshPredictions()
    },
  })

  const tabs: TabDef<TabId>[] = [
    {
      id: 'live',
      label: 'Live',
      panel: (
        <div className="space-y-4">
          <WicketAlerts offline={live.status === 'offline'} />
          <LiveFeed feed={live.feed} status={live.status} failure={live.failure} matchId={MATCH_ID} />
        </div>
      ),
    },
    {
      id: 'card',
      label: 'Scorecard',
      panel: <ScorecardPanel matchId={MATCH_ID} offline={live.status === 'offline'} lastSeq={live.feed.lastSeq} />,
    },
    {
      id: 'predict',
      label: 'Predict',
      panel: <PredictPanel matchId={MATCH_ID} />,
    },
    {
      id: 'chat',
      label: 'Chat',
      panel: <ChatPanel matchId={MATCH_ID} offline={live.status === 'offline'} />,
    },
    {
      id: 'ask',
      label: 'Ask',
      panel: <AskPanel matchId={MATCH_ID} offline={live.status === 'offline'} />,
    },
  ]

  return (
    <div className="mx-auto flex min-h-dvh w-full max-w-xl flex-col bg-night-900 shadow-2xl shadow-black/40">
      <header className="border-b border-night-700 bg-gradient-to-b from-night-800 to-night-900 px-4 pb-3 pt-[max(0.75rem,env(safe-area-inset-top))]">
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
        <div ref={scorebugRef} className="relative mt-3 rounded-xl bg-night-950/60 p-3 ring-1 ring-night-700">
          <Scorebug match={match.data} last={live.feed.balls.at(-1)} pending={match.isPending} error={match.isError} />
          <div className="mt-2">
            <SystemStatus probe={live} />
          </div>
          <MomentBanner moment={live.moment} />
        </div>
      </header>
      {/* Wickets and over summaries only, announced politely. */}
      <div className="sr-only" aria-live="polite" aria-atomic="true">
        {live.announcement}
      </div>
      <main className="flex-1">
        <Tabs
          label="Match centre"
          tabs={tabs}
          selected={tab}
          onSelect={setTab}
          above={<ScoreStrip last={live.feed.balls.at(-1)} visible={!scorebugOnScreen} />}
        />
      </main>
    </div>
  )
}
