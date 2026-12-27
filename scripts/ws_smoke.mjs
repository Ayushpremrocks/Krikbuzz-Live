#!/usr/bin/env node
// WebSocket smoke test against any deployment (Node 22+ has a global WebSocket).
//
//   node scripts/ws_smoke.mjs https://<host>      (uses wss://)
//   node scripts/ws_smoke.mjs http://localhost    (uses ws://)
//
// Opens several connections to /ws?matchId=demo, checks each gets a `hello` with `ts`,
// measures ping -> pong round trip, and reports which instances answered, which proves
// the load balancer reaches both app instances. Exits non-zero on any failure.

const base = (process.argv[2] ?? process.env.BASE_URL ?? 'http://localhost').replace(/\/$/, '')
const connections = Number(process.env.CONNECTIONS ?? 6)
const wsBase = base.replace(/^http/, 'ws')
const TIMEOUT_MS = 8000

function probe(i) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`${wsBase}/ws?matchId=demo&since=0`)
    const timer = setTimeout(() => {
      ws.close()
      reject(new Error(`connection ${i}: timed out`))
    }, TIMEOUT_MS)
    let instance
    let sentAt
    ws.onmessage = (event) => {
      const msg = JSON.parse(event.data)
      if (typeof msg.ts !== 'number') {
        clearTimeout(timer)
        ws.close()
        reject(new Error(`connection ${i}: message without ts: ${event.data}`))
        return
      }
      if (msg.type === 'hello') {
        instance = msg.instance
        sentAt = performance.now()
        ws.send(JSON.stringify({ type: 'ping' }))
      } else if (msg.type === 'pong') {
        clearTimeout(timer)
        ws.close()
        resolve({ instance, rttMs: Math.round(performance.now() - sentAt) })
      }
    }
    ws.onerror = () => {
      clearTimeout(timer)
      reject(new Error(`connection ${i}: socket error`))
    }
  })
}

// A rejected socket must explain itself in an `error` message carrying the close code. That
// message is the reliable signal: some proxies (Render's edge) drop server-sent close frames, so
// a client closes the socket itself once it has the error. Also reports the close code seen.
async function rejection(query) {
  return new Promise((resolve) => {
    const ws = new WebSocket(`${wsBase}/ws${query}`)
    let errorCode = null
    ws.onmessage = (event) => {
      const msg = JSON.parse(event.data)
      if (msg.type !== 'error') return
      errorCode = msg.code
      setTimeout(() => ws.readyState === WebSocket.OPEN && ws.close(1000), 1000)
    }
    ws.onclose = (event) => resolve({ errorCode, closeCode: event.code })
  })
}

const results = []
for (let i = 1; i <= connections; i++) results.push(await probe(i))

const unknown = await rejection('?matchId=nope')
const bad = await rejection('?matchId=demo&since=-1')

const instances = [...new Set(results.map((r) => r.instance))].sort()
console.log(`target            ${wsBase}/ws`)
for (const [i, r] of results.entries()) console.log(`connection ${i + 1}      hello from ${r.instance}, ping->pong ${r.rttMs} ms`)
console.log(`instances seen    ${instances.join(', ')}`)
const describe = (r, expected) =>
  `error ${r.errorCode}, close ${r.closeCode}` + (r.closeCode === expected ? '' : ' (close frame changed by a proxy)')
console.log(`unknown match     ${describe(unknown, 4404)}`)
console.log(`bad since         ${describe(bad, 4400)}`)

if (unknown.errorCode !== 4404 || bad.errorCode !== 4400) {
  console.error('FAIL: rejected sockets did not report the expected error code')
  process.exit(1)
}
console.log('PASS')
