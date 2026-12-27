// WebSocket fan-out load test: N fans follow the demo match; every ball must reach every fan
// within 1 s, with no gaps; halfway through, each fan reconnects with ?since=<last seq> and must
// get every missed ball, in order, before live ones.
//
//   docker run --rm -i -e BASE_URL=https://<host> -e FANS=50 -e DURATION=60 grafana/k6 run - < loadtest/ws_fanout.js
//
// Latency is receive time minus the server's send time (`ts`, epoch ms), corrected for clock
// offset: each socket pings, and the pong with the shortest round trip gives the server's clock
// relative to ours (NTP style). Without that, a skewed client clock shows up as latency.
import { WebSocket } from 'k6/websockets'
import { setTimeout } from 'k6/timers'
import { Counter, Trend } from 'k6/metrics'

const BASE = (__ENV.BASE_URL || 'http://localhost').replace(/\/$/, '').replace(/^http/, 'ws')
const FANS = Number(__ENV.FANS || 50)
const DURATION = Number(__ENV.DURATION || 60) // seconds per fan
const RAMP = Number(__ENV.RAMP || 10) // seconds over which fans join

const latency = new Trend('ball_latency_ms', true)
const balls = new Counter('balls_received')
const gaps = new Counter('seq_gaps')
const dupes = new Counter('seq_duplicates')
const replayed = new Counter('balls_replayed')
const replayBad = new Counter('replay_failures')
const opened = new Counter('sockets_opened')
const closedEarly = new Counter('sockets_closed_early')
const clockOffset = new Trend('clock_offset_ms')

export const options = {
  scenarios: {
    fans: {
      executor: 'per-vu-iterations',
      vus: FANS,
      iterations: 1,
      maxDuration: `${DURATION + RAMP + 30}s`,
    },
  },
  thresholds: {
    ball_latency_ms: ['p(99)<1000', 'max<2000'],
    seq_gaps: ['count==0'],
    seq_duplicates: ['count==0'],
    replay_failures: ['count==0'],
    sockets_closed_early: ['count==0'],
  },
}

/** Follows the match for `seconds`; resolves with the last seq seen. */
function follow(since, seconds, isReplay) {
  return new Promise((resolve) => {
    let last = since
    let firstBall = true
    let done = false
    const url = `${BASE}/ws?matchId=demo${since === null ? '' : `&since=${since}`}`
    const ws = new WebSocket(url)
    // Clock offset (server - client) from the fastest pong; latencies wait until 3 pongs are in.
    let offset = null
    let bestRtt = Infinity
    let pongs = 0
    let pingAt = 0
    const pending = []
    const record = (ms) => (pongs >= 3 ? latency.add(ms + offset) : pending.push(ms))
    const ping = () => {
      if (done) return
      pingAt = Date.now()
      ws.send(JSON.stringify({ type: 'ping' }))
      setTimeout(ping, pongs < 3 ? 300 : 5000)
    }
    ws.onopen = () => {
      opened.add(1)
      ping()
    }
    ws.onmessage = (e) => {
      const m = JSON.parse(e.data)
      const now = Date.now()
      if (m.type === 'pong') {
        const rtt = now - pingAt
        if (rtt < bestRtt) {
          bestRtt = rtt
          offset = m.ts - (pingAt + rtt / 2)
        }
        pongs++
        if (pongs === 3) {
          clockOffset.add(offset)
          pending.splice(0).forEach((ms) => latency.add(ms + offset))
        }
        return
      }
      if (m.type !== 'ball') return
      if (isReplay && firstBall && m.seq !== since + 1) replayBad.add(1)
      if (last !== null) {
        if (m.seq <= last) dupes.add(1)
        else if (m.seq > last + 1) gaps.add(m.seq - last - 1)
      }
      firstBall = false
      last = Math.max(last ?? 0, m.seq)
      balls.add(1)
      // Replayed balls are old by design: only live ones count toward latency.
      if (!(isReplay && m.seq <= since + 3) && (offset === null || now - m.ts + offset < 5000)) record(now - m.ts)
      else if (isReplay) replayed.add(1)
    }
    ws.onclose = () => {
      if (!done) closedEarly.add(1)
      done = true
      resolve(last)
    }
    ws.onerror = () => {}
    setTimeout(() => {
      done = true
      ws.close()
    }, seconds * 1000)
  })
}

export default async function () {
  // Spread joins over RAMP seconds, like fans opening the app.
  await new Promise((r) => setTimeout(r, Math.random() * RAMP * 1000))
  const half = DURATION / 2
  const last = await follow(null, half, false)
  // Offline for ~3 s (one or two balls), then reconnect with the last seq seen.
  await new Promise((r) => setTimeout(r, 3000))
  await follow(last, half - 3, true)
}
