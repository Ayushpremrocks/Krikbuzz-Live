import { useEffect, useRef, useState } from 'react'
import { apiFetch, wsUrl } from '../../lib/api'
import { addBall, addCommentary, emptyFeed, isGap, overSummary, wicketAnnouncement, type FeedState } from './feed'
import type { BallMsg, MatchEventMsg } from './types'

/**
 * The match socket. On the first connect it goes live and back-fills recent balls over REST.
 * Every reconnect passes `since` = the last seq seen, so the server replays exactly what was
 * missed before `caught_up`. Balls are deduped by seq, and a live jump in seq triggers a REST
 * resync. A server `error` message is authoritative (proxies may rewrite close codes), so the
 * client closes on it, and only 4404/4400 stop it from reconnecting.
 */
export type FeedStatus = 'connecting' | 'replaying' | 'live' | 'reconnecting' | 'offline' | 'failed'

export interface MatchFeed {
  status: FeedStatus
  feed: FeedState
  instance: string | null
  rttMs: number | null
  /** Latest wicket or over summary, for the polite live region. */
  announcement: string
  /** Set once the server rejected the match itself. */
  failure: string | null
  /** The latest live wicket, six or four (never a replayed one), for the on-screen moment. */
  moment: Moment | null
}

export interface Moment {
  kind: 'wicket' | 'six' | 'four'
  seq: number
}

export function momentOf(ball: BallMsg): Moment | null {
  if (ball.wicket) return { kind: 'wicket', seq: ball.seq }
  const offBat = !ball.extras || ball.extras.type === 'noball'
  if (offBat && ball.runsBat === 6) return { kind: 'six', seq: ball.seq }
  if (offBat && ball.runsBat === 4) return { kind: 'four', seq: ball.seq }
  return null
}

export const BACKFILL_BALLS = 36
const PING_EVERY_MS = 10_000
const BASE_BACKOFF_MS = 500
const MAX_BACKOFF_MS = 15_000
const PERMANENT = new Set([4400, 4404])

export type PredictionMsg =
  | { type: 'prediction_window'; edition: number; innings: number; over: number; status: 'open' | 'locked'; ballSeq: number }
  | { type: 'prediction_scored'; edition: number; innings: number; over: number; runs: number; bucket: string; ballSeq: number }
  | { type: 'leaderboard'; top: { rank: number; userId: number; name: string; points: number; predictions: number }[] }

type Handlers = {
  onEvent?: (e: MatchEventMsg) => void
  onCaughtUp?: () => void
  /** prediction_window, prediction_scored and leaderboard messages. */
  onPrediction?: (m: PredictionMsg) => void
  onChat?: (m: ChatMsg) => void
  /** G2: an innings ended and its summary was written. */
  onSummary?: (m: InningsSummary) => void
}

export interface InningsSummary {
  edition: number
  innings: number
  ballSeq: number
  summary: string
  highlights: string[]
  source: string
}

export interface ChatMsg {
  type: 'chat'
  id: number
  user: { id: number; name: string }
  text: string
  createdAt: string
}

export function useMatchFeed(matchId = 'demo', handlers: Handlers = {}, Socket: typeof WebSocket = WebSocket): MatchFeed {
  const [state, setState] = useState<MatchFeed>({
    status: 'connecting',
    feed: emptyFeed,
    instance: null,
    rttMs: null,
    announcement: '',
    failure: null,
    moment: null,
  })
  const handlersRef = useRef(handlers)
  handlersRef.current = handlers

  useEffect(() => {
    let feed: FeedState = emptyFeed
    let socket: WebSocket | null = null
    let attempt = 0
    let live = false
    let rejected: { code: number; message: string } | null = null
    let pingTimer: ReturnType<typeof setInterval> | undefined
    let retryTimer: ReturnType<typeof setTimeout> | undefined
    let pingSentAt: number | null = null
    let disposed = false

    const commit = (patch: Partial<MatchFeed> = {}) => {
      if (!disposed) setState((s) => ({ ...s, ...patch, feed }))
    }

    const merge = (balls: BallMsg[]) => {
      for (const b of balls) feed = addBall(feed, b)
      commit()
    }

    const fetchSince = (since: number) => {
      apiFetch<{ balls: BallMsg[] }>(`/api/matches/${encodeURIComponent(matchId)}/balls?since=${since}`)
        .then((r) => merge(r.balls))
        .catch(() => {
          /* The next reconnect's replay covers anything still missing. */
        })
    }

    const onBall = (ball: BallMsg) => {
      if (live && isGap(feed, ball)) fetchSince(feed.lastSeq)
      feed = addBall(feed, ball)
      const said = live ? (wicketAnnouncement(ball) ?? overSummary(feed, ball)) : null
      const moment = live ? momentOf(ball) : null
      commit({ ...(said ? { announcement: said } : {}), ...(moment ? { moment } : {}) })
    }

    const connect = () => {
      if (disposed) return
      if (typeof navigator !== 'undefined' && navigator.onLine === false) {
        commit({ status: 'offline' })
        return
      }
      const since = feed.lastSeq > 0 ? feed.lastSeq : undefined
      live = false
      rejected = null
      const ws = new Socket(wsUrl({ matchId, since }))
      socket = ws
      ws.onmessage = (event: MessageEvent<string>) => {
        let msg: { type?: string } & Record<string, unknown>
        try {
          msg = JSON.parse(event.data)
        } catch {
          return
        }
        switch (msg.type) {
          case 'hello': {
            attempt = 0
            commit({ status: 'replaying', instance: (msg.instance as string) ?? null, failure: null })
            if (since === undefined) {
              const latest = Number(msg.latestSeq ?? 0)
              if (latest > 0) fetchSince(Math.max(0, latest - BACKFILL_BALLS))
            }
            const ping = () => {
              pingSentAt = performance.now()
              ws.send(JSON.stringify({ type: 'ping' }))
            }
            clearInterval(pingTimer)
            pingTimer = setInterval(ping, PING_EVERY_MS)
            break
          }
          case 'caught_up':
            live = true
            commit({ status: 'live' })
            handlersRef.current.onCaughtUp?.()
            break
          case 'ball':
            onBall(msg as unknown as BallMsg)
            break
          case 'commentary':
            feed = addCommentary(feed, Number(msg.ballSeq), String(msg.text ?? ''), typeof msg.source === 'string' ? msg.source : undefined)
            commit()
            break
          case 'match_event':
            handlersRef.current.onEvent?.(msg as unknown as MatchEventMsg)
            break
          case 'chat':
            handlersRef.current.onChat?.(msg as unknown as ChatMsg)
            break
          case 'innings_summary':
            handlersRef.current.onSummary?.(msg as unknown as InningsSummary)
            break
          case 'prediction_window':
          case 'prediction_scored':
          case 'leaderboard':
            handlersRef.current.onPrediction?.(msg as unknown as PredictionMsg)
            break
          case 'pong':
            if (pingSentAt !== null) commit({ rttMs: Math.round(performance.now() - pingSentAt) })
            break
          case 'error':
            rejected = { code: Number(msg.code), message: String(msg.message ?? 'The server closed the connection.') }
            ws.close()
            break
        }
      }
      ws.onclose = () => {
        if (socket !== ws) return
        socket = null
        clearInterval(pingTimer)
        if (disposed) return
        if (rejected && PERMANENT.has(rejected.code)) {
          commit({ status: 'failed', failure: rejected.message, rttMs: null })
          return
        }
        commit({ status: 'reconnecting', rttMs: null })
        // Exponential backoff with full jitter so a fleet of clients doesn't reconnect in lockstep.
        const cap = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS * 2 ** attempt++)
        retryTimer = setTimeout(connect, Math.random() * cap)
      }
    }

    const goOffline = () => commit({ status: 'offline' })
    const goOnline = () => {
      if (socket) {
        commit({ status: live ? 'live' : 'replaying' })
        return
      }
      clearTimeout(retryTimer)
      attempt = 0
      connect()
    }
    window.addEventListener('offline', goOffline)
    window.addEventListener('online', goOnline)

    connect()
    return () => {
      disposed = true
      window.removeEventListener('offline', goOffline)
      window.removeEventListener('online', goOnline)
      clearInterval(pingTimer)
      clearTimeout(retryTimer)
      socket?.close()
    }
  }, [matchId, Socket])

  return state
}
