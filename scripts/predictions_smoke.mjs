#!/usr/bin/env node
// End-to-end prediction check against a running stack (it creates three fan accounts, so
// point it at a local or staging stack, not the live leaderboard):
//
//   node scripts/predictions_smoke.mjs http://localhost
//
// Three fans call the open over with different buckets; a duplicate and a late call must be
// 409; the socket must announce the lock, then the score; points must be 10 / 3 / 0 by the
// over's real runs; the leaderboard must rank them. Exits non-zero on any failure.

const base = (process.argv[2] ?? process.env.BASE_URL ?? 'http://localhost').replace(/\/$/, '')
const wsBase = base.replace(/^http/, 'ws')
const TIMEOUT_MS = 60_000
let failed = false

function check(ok, what) {
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${what}`)
  if (!ok) failed = true
}

async function call(method, path, body, token) {
  const res = await fetch(base + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: res.status, body: await res.json().catch(() => null) }
}

async function fan(name) {
  const email = `smoke-${Date.now()}-${Math.random().toString(36).slice(2)}@example.com`
  const res = await call('POST', '/api/auth/signup', { email, password: 'password123', name })
  if (res.status !== 201) throw new Error(`signup failed: ${res.status}`)
  return { id: res.body.user.id, token: res.body.token, name }
}

const bucketOf = (runs) => (runs <= 5 ? '0-5' : runs <= 10 ? '6-10' : '11+')
const order = ['0-5', '6-10', '11+']
const points = (p, a) => [10, 3, 0][Math.abs(order.indexOf(p) - order.indexOf(a))]

// Wait until an over is in progress with at least 3 legal balls left, so the calls land in time.
let open
for (let i = 0; i < 40; i++) {
  open = (await call('GET', '/api/matches/demo/predictions/open')).body
  if (open.available && open.ballsUntilLock >= 3) break
  await new Promise((r) => setTimeout(r, 1000))
}
console.log(`open window: edition ${open.edition}, innings ${open.innings}, over ${open.over}, locks in ${open.ballsUntilLock} balls`)

const fans = [await fan('Smoke Low'), await fan('Smoke Mid'), await fan('Smoke High')]
const ws = new WebSocket(`${wsBase}/ws?matchId=demo`)
const seen = { locked: false, scored: null, leaderboard: false }
const done = new Promise((resolve, reject) => {
  const timer = setTimeout(() => reject(new Error('timed out waiting for the over to be scored')), TIMEOUT_MS)
  ws.onmessage = (event) => {
    const m = JSON.parse(event.data)
    const same = m.edition === open.edition && m.innings === open.innings && m.over === open.over
    if (m.type === 'prediction_window' && m.status === 'locked' && same) seen.locked = true
    if (m.type === 'prediction_scored' && same) seen.scored = m
    if (m.type === 'leaderboard' && seen.scored) {
      seen.leaderboard = true
      clearTimeout(timer)
      resolve()
    }
  }
})

const target = { innings: open.innings, over: open.over }
for (const [i, f] of fans.entries()) {
  const res = await call('POST', '/api/matches/demo/predictions', { ...target, bucket: order[i] }, f.token)
  check(res.status === 201 && res.body.status === 'pending' && res.body.edition === open.edition, `${f.name} calls ${order[i]}: ${res.status}`)
}
const dup = await call('POST', '/api/matches/demo/predictions', { ...target, bucket: '0-5' }, fans[0].token)
check(dup.status === 409 && dup.body.error === 'conflict', `duplicate call is 409 conflict (${dup.status})`)
check((await call('POST', '/api/matches/demo/predictions', { ...target, bucket: '0-5' })).status === 401, 'no token is 401')
check((await call('POST', '/api/matches/demo/predictions', { ...target, bucket: '5-10' }, fans[0].token)).status === 400, 'bad bucket is 400')

await done
ws.close()
check(seen.locked, `socket announced over ${open.over} locked`)
const actual = bucketOf(seen.scored.runs)
check(seen.scored.bucket === actual, `socket scored over ${open.over}: ${seen.scored.runs} runs -> ${seen.scored.bucket}`)

const late = await call('POST', '/api/matches/demo/predictions', { ...target, bucket: '0-5' }, (await fan('Smoke Late')).token)
check(late.status === 409, `a call after the over started is 409 (${late.status})`)

for (const [i, f] of fans.entries()) {
  const mine = (await call('GET', '/api/matches/demo/predictions', undefined, f.token)).body.predictions[0]
  const expected = points(order[i], actual)
  check(mine.status === 'scored' && mine.points === expected && mine.actualRuns === seen.scored.runs,
    `${f.name} (${order[i]}) scored ${mine.points}, expected ${expected}`)
}
const board = (await call('GET', '/api/matches/demo/leaderboard')).body.leaderboard
const rows = fans.map((f) => board.find((r) => r.userId === f.id))
check(rows.every(Boolean), 'all three fans are on the leaderboard')
check(board.every((r, i) => i === 0 || r.points <= board[i - 1].points), 'leaderboard is ordered by points')

console.log(failed ? 'FAIL' : 'PASS')
process.exit(failed ? 1 : 0)
