#!/usr/bin/env node
// Follows the live feed like the web client does, through any number of instance deaths,
// and proves the stream stayed whole:
//   - every seq from the first to the last arrived exactly once, in order;
//   - consecutive balls were bowled at most MAX_GAP_MS apart (server createdAt),
//     including across a simulator takeover.
//
//   node scripts/failover_proof.mjs http://localhost 60
//   (meanwhile: docker kill the lease holder; see scripts/kill_holder.sh)
//
// Several followers run at once so some sit on the instance that dies and must
// reconnect with since=<last seq>. Exits non-zero on any gap, duplicate or slow ball.

const base = (process.argv[2] ?? process.env.BASE_URL ?? 'http://localhost').replace(/\/$/, '')
const seconds = Number(process.argv[3] ?? 60)
const followers = Number(process.env.FOLLOWERS ?? 4)
const MAX_GAP_MS = Number(process.env.MAX_GAP_MS ?? 3000)
const wsBase = base.replace(/^http/, 'ws')

function follow(id, until) {
  return new Promise((resolve) => {
    const seqs = []
    const created = new Map()
    const instances = []
    let reconnects = 0
    let lastSeq = null

    const connect = () => {
      const since = lastSeq === null ? '' : `&since=${lastSeq}`
      const ws = new WebSocket(`${wsBase}/ws?matchId=demo${since}`)
      ws.onmessage = (event) => {
        const msg = JSON.parse(event.data)
        if (msg.type === 'hello') instances.push(msg.instance)
        if (msg.type === 'error') ws.close()
        if (msg.type !== 'ball') return
        seqs.push(msg.seq)
        created.set(msg.seq, Date.parse(msg.createdAt) || Number(msg.createdAt))
        lastSeq = lastSeq === null ? msg.seq : Math.max(lastSeq, msg.seq)
      }
      ws.onclose = () => {
        if (Date.now() >= until) return
        reconnects++
        setTimeout(connect, 200 + Math.random() * 300)
      }
      setTimeout(() => ws.readyState <= 1 && ws.close(), Math.max(0, until - Date.now()))
    }
    connect()
    setTimeout(() => resolve({ id, seqs, created, instances, reconnects }), until - Date.now() + 500)
  })
}

const until = Date.now() + seconds * 1000
console.log(`following ${base} with ${followers} clients for ${seconds}s ...`)
const results = await Promise.all(Array.from({ length: followers }, (_, i) => follow(i, until)))

let failed = false
const allCreated = new Map()
for (const r of results) {
  const problems = []
  for (let i = 1; i < r.seqs.length; i++) {
    const prev = r.seqs[i - 1]
    const cur = r.seqs[i]
    if (cur === prev) problems.push(`duplicate ${cur}`)
    else if (cur < prev) problems.push(`out of order ${prev} -> ${cur}`)
    else if (cur !== prev + 1) problems.push(`gap ${prev} -> ${cur}`)
  }
  for (const [seq, at] of r.created) allCreated.set(seq, at)
  const span = r.seqs.length ? `${r.seqs[0]}..${r.seqs.at(-1)}` : 'none'
  console.log(
    `client ${r.id}: ${r.seqs.length} balls (seq ${span}), instances ${r.instances.join(' -> ')}, reconnects ${r.reconnects}, ${problems.length ? 'FAIL ' + problems.slice(0, 5).join(', ') : 'contiguous, no duplicates'}`,
  )
  if (problems.length || r.seqs.length === 0) failed = true
}

const ordered = [...allCreated.entries()].sort((a, b) => a[0] - b[0])
let maxGap = 0
let maxAt = null
for (let i = 1; i < ordered.length; i++) {
  const gap = ordered[i][1] - ordered[i - 1][1]
  if (gap > maxGap) {
    maxGap = gap
    maxAt = `${ordered[i - 1][0]} -> ${ordered[i][0]}`
  }
}
const slow = maxGap > MAX_GAP_MS
console.log(`max gap between consecutive balls: ${maxGap} ms (seq ${maxAt}) ${slow ? `FAIL > ${MAX_GAP_MS}` : `<= ${MAX_GAP_MS} ok`}`)
if (slow) failed = true
console.log(failed ? 'FAIL' : 'PASS')
process.exit(failed ? 1 : 0)
