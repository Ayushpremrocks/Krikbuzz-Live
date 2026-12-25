import { useEffect, useRef, useState } from 'react'
import { wsUrl } from '../../lib/api'

/**
 * Phase 1 connectivity probe for /ws: waits for the server's `hello`, then measures
 * round-trip time with `ping` -> `pong` every few seconds. The full match socket
 * (replay, dedupe by seq, gap detection, jittered backoff) replaces this in Phase 3.
 */
export type ProbeStatus = 'connecting' | 'open' | 'reconnecting'

export interface ProbeState {
  status: ProbeStatus
  instance: string | null
  rttMs: number | null
}

const PING_EVERY_MS = 5_000
const MAX_BACKOFF_MS = 15_000

export function useRealtimeProbe(matchId = 'demo', Socket: typeof WebSocket = WebSocket): ProbeState {
  const [state, setState] = useState<ProbeState>({ status: 'connecting', instance: null, rttMs: null })
  const attempt = useRef(0)

  useEffect(() => {
    let socket: WebSocket | null = null
    let pingTimer: ReturnType<typeof setInterval> | undefined
    let retryTimer: ReturnType<typeof setTimeout> | undefined
    let pingSentAt: number | null = null
    let disposed = false

    const connect = () => {
      socket = new Socket(wsUrl({ matchId }))
      socket.onmessage = (event: MessageEvent<string>) => {
        let msg: { type?: string; instance?: string }
        try {
          msg = JSON.parse(event.data)
        } catch {
          return
        }
        if (msg.type === 'hello') {
          attempt.current = 0
          setState((s) => ({ ...s, status: 'open', instance: msg.instance ?? null }))
          const ping = () => {
            pingSentAt = performance.now()
            socket?.send(JSON.stringify({ type: 'ping' }))
          }
          ping()
          pingTimer = setInterval(ping, PING_EVERY_MS)
        } else if (msg.type === 'pong' && pingSentAt !== null) {
          const rttMs = Math.round(performance.now() - pingSentAt)
          setState((s) => ({ ...s, rttMs }))
        }
      }
      socket.onclose = () => {
        clearInterval(pingTimer)
        if (disposed) return
        setState((s) => ({ ...s, status: 'reconnecting', rttMs: null }))
        // Exponential backoff with full jitter so many clients don't reconnect in lockstep.
        const cap = Math.min(MAX_BACKOFF_MS, 500 * 2 ** attempt.current++)
        retryTimer = setTimeout(connect, Math.random() * cap)
      }
    }

    connect()
    return () => {
      disposed = true
      clearInterval(pingTimer)
      clearTimeout(retryTimer)
      socket?.close()
    }
  }, [matchId, Socket])

  return state
}
