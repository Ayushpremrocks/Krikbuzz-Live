#!/usr/bin/env node
// End-to-end chat check against a running stack. It creates two fan accounts, so point it at a
// local or staging stack, not the live link:
//
//   node scripts/chat_smoke.mjs http://localhost
//
// Locally, Caddy balances sockets across app1 and app2, so the two listeners usually sit on
// different instances: a message posted through one must reach both, via Redis.
// Checks the order auth -> length -> rate limit -> moderation, the 429 Retry-After, that a
// blocked message is never published, and history. Exits non-zero on any failure.

const base = (process.argv[2] ?? process.env.BASE_URL ?? 'http://localhost').replace(/\/$/, '')
const wsBase = base.replace(/^http/, 'ws')
const CHAT = '/api/matches/demo/chat'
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
  return { status: res.status, retryAfter: res.headers.get('retry-after'), body: await res.json().catch(() => null) }
}

async function fan(name) {
  const email = `smoke-${Date.now()}-${Math.random().toString(36).slice(2)}@example.com`
  const res = await call('POST', '/api/auth/signup', { email, password: 'password123', name })
  if (res.status !== 201) throw new Error(`signup failed: ${res.status}`)
  return { id: res.body.user.id, token: res.body.token, name }
}

function listen() {
  const ws = new WebSocket(`${wsBase}/ws?matchId=demo`)
  const listener = { ws, instance: null, chats: [] }
  ws.onmessage = (event) => {
    const m = JSON.parse(event.data)
    if (m.type === 'hello') listener.instance = m.instance
    if (m.type === 'chat') listener.chats.push(m)
  }
  return new Promise((resolve) => ws.addEventListener('open', () => setTimeout(() => resolve(listener), 300)))
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const listeners = [await listen(), await listen(), await listen()]
console.log(`listeners on instances: ${listeners.map((l) => l.instance).join(', ')}`)

const asha = await fan('Smoke Asha')
const ravi = await fan('Smoke Ravi')
const tag = `smoke ${Date.now()}`

check((await call('POST', CHAT, { text: 'hello' })).status === 401, 'no token is 401')
check((await call('POST', CHAT, { text: 'x'.repeat(281) })).status === 401, 'auth is checked before length (401, not 400)')
check((await call('POST', CHAT, { text: '   ' }, asha.token)).status === 400, 'blank message is 400')
check((await call('POST', CHAT, { text: 'x'.repeat(281) }, asha.token)).status === 400, '281 characters is 400')
check((await call('POST', CHAT, { text: '🏏'.repeat(280) }, asha.token)).status === 201, '280 emoji (code points) is 201')

const sent = await call('POST', CHAT, { text: `${tag} what a shot` }, asha.token)
check(sent.status === 201 && sent.body.user.name === 'Smoke Asha' && sent.body.text === `${tag} what a shot`, `post is 201 with the author (${sent.status})`)

const blocked = await call('POST', CHAT, { text: `${tag} you are a ch*tiya` }, ravi.token)
check(blocked.status === 422 && blocked.body?.error === 'moderation_blocked', `abuse is 422 moderation_blocked (${blocked.status})`)
const hinglish = await call('POST', CHAT, { text: `${tag} teri maa ki` }, ravi.token)
check(hinglish.status === 422, `Hinglish abuse is 422 (${hinglish.status})`)

// Asha has sent 2 counted messages; 3 more fit, the 6th in 10 s is 429.
const burst = []
for (let i = 0; i < 4; i++) burst.push(await call('POST', CHAT, { text: `${tag} burst ${i}` }, asha.token))
check(burst.slice(0, 3).every((r) => r.status === 201), 'messages 3-5 in the window are 201')
const limited = burst[3]
check(limited.status === 429 && Number(limited.retryAfter) >= 1 && Number(limited.retryAfter) <= 10,
  `6th message in 10 s is 429 with Retry-After ${limited.retryAfter}`)
const limitedAbuse = await call('POST', CHAT, { text: 'idiot' }, asha.token)
check(limitedAbuse.status === 429, `rate limit is checked before moderation (${limitedAbuse.status})`)

await sleep(1500)
for (const [i, l] of listeners.entries()) {
  const mine = l.chats.filter((m) => m.text.startsWith(tag))
  check(mine.some((m) => m.id === sent.body.id && m.seq === undefined && typeof m.ts === 'number'),
    `listener ${i} (${l.instance}) got the message over the socket, no seq`)
  check(!mine.some((m) => /ch\*tiya|teri maa/.test(m.text)), `listener ${i} never saw a blocked message`)
  check(mine.filter((m) => m.id === sent.body.id).length === 1, `listener ${i} got it exactly once`)
  l.ws.close()
}

const history = await call('GET', `${CHAT}?limit=100`)
const texts = history.body.messages.map((m) => m.text)
check(history.status === 200 && texts.includes(`${tag} what a shot`) && !texts.some((t) => t.includes('ch*tiya')), 'history has the message and not the blocked ones')
const ids = history.body.messages.map((m) => m.id)
check(ids.every((id, i) => i === 0 || id > ids[i - 1]), 'history is newest last')
check((await call('GET', `${CHAT}?limit=0`)).status === 400, 'limit=0 is 400')
check((await call('GET', '/api/matches/nope/chat')).status === 404, 'unknown match is 404')

console.log(failed ? 'FAIL' : 'PASS')
process.exit(failed ? 1 : 0)
