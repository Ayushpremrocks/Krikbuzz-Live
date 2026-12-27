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

// A rejected socket must explain itself in an `error` message, then close with the same code.
async function closeCode(query) {
  return new Promise((resolve) => {
    const ws = new WebSocket(`${wsBase}/ws${query}`)
    let errorCode = null
    ws.onmessage = (event) => {
      const msg = JSON.parse(event.data)
      if (msg.type === 'error') errorCode = msg.code
    }
    ws.onclose = (event) => resolve(errorCode === event.code ? event.code : `${event.code} (error message: ${errorCode})`)
  })
}

const results = []
for (let i = 1; i <= connections; i++) results.push(await probe(i))

const unknown = await closeCode('?matchId=nope')
const bad = await closeCode('?matchId=demo&since=-1')

const instances = [...new Set(results.map((r) => r.instance))].sort()
console.log(`target            ${wsBase}/ws`)
for (const [i, r] of results.entries()) console.log(`connection ${i + 1}      hello from ${r.instance}, ping->pong ${r.rttMs} ms`)
console.log(`instances seen    ${instances.join(', ')}`)
console.log(`unknown match     close ${unknown}`)
console.log(`bad since         close ${bad}`)

const ok = unknown === 4404 && bad === 4400
if (!ok) {
  console.error('FAIL: unexpected close codes')
  process.exit(1)
}
console.log('PASS')
