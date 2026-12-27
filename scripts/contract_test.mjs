// Contract test: every endpoint and message in PROBLEM.md's "Required contract", with the exact
// strings. Read-only by default, so it is safe on the live link. CONTRACT_WRITE=1 also signs up a
// fan and exercises predictions and chat (local or staging only). With ADMIN_EMAIL and
// ADMIN_PASSWORD set, it also checks that simulate returns 200 for the admin.
//
//   node scripts/contract_test.mjs https://krikbuzz-live-bsbo.onrender.com
//   CONTRACT_WRITE=1 node scripts/contract_test.mjs http://localhost
const base = (process.argv[2] ?? process.env.BASE_URL ?? 'http://localhost').replace(/\/$/, '')
const write = process.env.CONTRACT_WRITE === '1'
const wsBase = base.replace(/^http/, 'ws')

let passed = 0
let failed = 0
const check = (name, ok, detail = '') => {
  if (ok) passed++
  else failed++
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${!ok && detail ? `  -> ${detail}` : ''}`)
}

async function call(method, path, { body, token, raw } = {}) {
  const headers = { Accept: 'application/json' }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (token) headers.Authorization = `Bearer ${token}`
  const res = await fetch(base + path, { method, headers, body: raw ?? (body === undefined ? undefined : JSON.stringify(body)) })
  const text = await res.text()
  let json = null
  try {
    json = text ? JSON.parse(text) : null
  } catch {}
  return { status: res.status, json, headers: res.headers }
}

const isError = (r, status) => r.status === status && typeof r.json?.error === 'string' && typeof r.json?.message === 'string'
const increasing = (seqs) => seqs.every((s, i) => Number.isInteger(s) && (i === 0 || s > seqs[i - 1]))
const consecutive = (seqs) => seqs.every((s, i) => i === 0 || s === seqs[i - 1] + 1)

/** Opens /ws and collects messages until `done(messages)` or the timeout. */
function collect(query, done, timeoutMs) {
  return new Promise((resolve) => {
    const messages = []
    const ws = new WebSocket(`${wsBase}/ws?${query}`)
    const finish = (why) => {
      clearTimeout(timer)
      try {
        ws.close()
      } catch {}
      resolve({ messages, why })
    }
    const timer = setTimeout(() => finish('timeout'), timeoutMs)
    ws.onmessage = (e) => {
      const m = JSON.parse(e.data)
      m._at = Date.now()
      messages.push(m)
      if (done(messages)) finish('done')
    }
    ws.onclose = (e) => finish(`closed ${e.code}`)
    ws.onerror = () => finish('error')
  })
}

/**
 * How the server rejected a socket: the close code if it arrives, and the code in the `error`
 * message sent first. Some proxies (Render's edge) drop server close frames, so CONTRACT.md makes
 * the message the authoritative signal; either one carrying the code passes.
 */
function rejection(query) {
  return new Promise((resolve) => {
    const ws = new WebSocket(`${wsBase}/ws?${query}`)
    let messageCode = null
    const done = (closeCode) => {
      clearTimeout(timer)
      try {
        ws.close()
      } catch {}
      resolve({ closeCode, messageCode })
    }
    const timer = setTimeout(() => done(null), 5000)
    ws.onmessage = (e) => {
      const m = JSON.parse(e.data)
      if (m.type === 'error') messageCode = m.code
    }
    ws.onclose = (e) => done(e.code)
  })
}

async function checkRejection(query, code) {
  const r = await rejection(query)
  const how = r.closeCode === code ? `close ${code}` : r.messageCode === code ? `error message ${code}, close frame ${r.closeCode ?? 'not received'}` : ''
  check(`/ws?${query} is rejected with ${code}${how ? ` (${how})` : ''}`, how !== '', JSON.stringify(r))
}

console.log(`Contract test against ${base}${write ? ' (write mode)' : ' (read-only)'}\n`)

// ---- health ----
const health = await call('GET', '/api/health')
check('GET /api/health -> 200 {"status":"ok"}', health.status === 200 && health.json?.status === 'ok', JSON.stringify(health.json))

// ---- matches ----
const matches = await call('GET', '/api/matches')
const demo = matches.json?.matches?.find((m) => m.id === 'demo')
check('GET /api/matches lists the always-live demo match', matches.status === 200 && demo !== undefined, JSON.stringify(matches.json)?.slice(0, 200))

// ---- balls ----
const all = await call('GET', '/api/matches/demo/balls')
const allSeqs = (all.json?.balls ?? []).map((b) => b.seq)
check('GET /balls -> {"balls":[...]} with increasing integer seq', all.status === 200 && allSeqs.length > 0 && increasing(allSeqs), `n=${allSeqs.length}`)
const latest = allSeqs.at(-1) ?? 0
const since = Math.max(0, latest - 10)
const after = await call('GET', `/api/matches/demo/balls?since=${since}`)
const afterSeqs = (after.json?.balls ?? []).map((b) => b.seq)
check('GET /balls?since=<seq> returns every ball after seq, in order, no gaps',
  after.status === 200 && afterSeqs[0] === since + 1 && afterSeqs.every((s) => s > since) && consecutive(afterSeqs), `since=${since} got ${afterSeqs.slice(0, 3)}…`)
const sample = after.json?.balls?.[0]
check('a ball has type "ball", matchId, innings, over and the score',
  sample?.type === 'ball' && sample?.matchId === 'demo' && Number.isInteger(sample?.innings) && Number.isInteger(sample?.over) && typeof sample?.score?.runs === 'number',
  JSON.stringify(sample)?.slice(0, 200))
check('GET /balls?since=abc -> 400 {error,message}', isError(await call('GET', '/api/matches/demo/balls?since=abc'), 400))
check('GET /api/matches/nope/balls -> 404', isError(await call('GET', '/api/matches/nope/balls'), 404))

// ---- WebSocket: live ----
const live = await collect('matchId=demo', (ms) => ms.filter((m) => m.type === 'ball').length >= 3, 12_000)
const liveBalls = live.messages.filter((m) => m.type === 'ball')
check('/ws sends live balls: "type":"ball" with increasing integer seq', liveBalls.length >= 3 && increasing(liveBalls.map((b) => b.seq)), `${liveBalls.length} balls, ${live.why}`)
const gaps = liveBalls.slice(1).map((b, i) => b._at - liveBalls[i]._at)
check('a ball at least every 3 s', gaps.length > 0 && Math.max(...gaps) <= 3200, `gaps ${gaps.join(', ')} ms`)
check('only "ball" messages carry seq; every message has ts',
  live.messages.every((m) => (m.type === 'ball') === ('seq' in m) && Number.isInteger(m.ts)),
  JSON.stringify(live.messages.find((m) => (m.type === 'ball') !== ('seq' in m) || !Number.isInteger(m.ts)))?.slice(0, 160))

// ---- WebSocket: reconnect replay ----
const head = (await call('GET', `/api/matches/demo/balls?since=${Math.max(0, latest - 1)}`)).json?.balls?.at(-1)?.seq ?? latest
const replayFrom = Math.max(0, head - 8)
const replay = await collect(`matchId=demo&since=${replayFrom}`, (ms) => ms.some((m) => m.type === 'ball' && m.seq >= head + 2), 15_000)
const replaySeqs = replay.messages.filter((m) => m.type === 'ball').map((b) => b.seq)
check(`/ws?since=${replayFrom} replays every missed ball, then live, no gaps or duplicates`,
  replaySeqs[0] === replayFrom + 1 && consecutive(replaySeqs) && replaySeqs.at(-1) >= head + 2, `${replaySeqs.join(',')} (${replay.why})`)
await checkRejection('matchId=nope', 4404)
await checkRejection('matchId=demo&since=abc', 4400)

// ---- auth-gated endpoints, without a token ----
check('POST /predictions without token -> 401', isError(await call('POST', '/api/matches/demo/predictions', { body: { innings: 1, over: 20, bucket: '6-10' } }), 401))
check('POST /chat without token -> 401', isError(await call('POST', '/api/matches/demo/chat', { body: { text: 'hi' } }), 401))
check('POST /simulate without token -> 401', isError(await call('POST', '/api/matches/demo/simulate', { body: {} }), 401))
check('POST /api/auth/login with a wrong password -> 401', isError(await call('POST', '/api/auth/login', { body: { email: 'nobody@example.com', password: 'wrong-password' } }), 401))
check('POST /api/auth/signup with a bad email -> 400', isError(await call('POST', '/api/auth/signup', { body: { email: 'not-an-email', password: 'password123', name: 'X' } }), 400))

// ---- leaderboard and ask (public) ----
const board = await call('GET', '/api/matches/demo/leaderboard')
check('GET /leaderboard -> {"leaderboard":[...]}', board.status === 200 && Array.isArray(board.json?.leaderboard))
const ask = await call('POST', '/api/matches/demo/ask', { body: { question: 'who is the top scorer?' } })
check('POST /ask {question} -> 200 {"answer":"..."}', ask.status === 200 && typeof ask.json?.answer === 'string' && ask.json.answer.length > 0, JSON.stringify(ask.json))
const refuse = await call('POST', '/api/matches/demo/ask', { body: { question: 'who will win the next IPL?' } })
check('Ask refuses what the data cannot answer', refuse.status === 200 && refuse.json?.tool === 'cannot_answer', JSON.stringify(refuse.json)?.slice(0, 200))
check('POST /ask with an empty question -> 400', isError(await call('POST', '/api/matches/demo/ask', { body: { question: '' } }), 400))

// ---- write mode: a real fan ----
if (write) {
  const email = `contract-${Date.now()}@example.com`
  const signup = await call('POST', '/api/auth/signup', { body: { email, password: 'password123', name: 'Contract Fan' } })
  check('POST /api/auth/signup -> 201 {"token","user"} (role fan)', signup.status === 201 && typeof signup.json?.token === 'string' && signup.json?.user?.role === 'fan', JSON.stringify(signup.json)?.slice(0, 200))
  const token = signup.json?.token
  const role = await call('POST', '/api/auth/signup', { body: { email: `x${email}`, password: 'password123', name: 'Sneaky', role: 'admin' } })
  check('a "role" in the signup body is ignored', role.json?.user?.role === 'fan')
  check('signing up the same email again -> 409', isError(await call('POST', '/api/auth/signup', { body: { email, password: 'password123', name: 'Again' } }), 409))
  const login = await call('POST', '/api/auth/login', { body: { email, password: 'password123' } })
  check('POST /api/auth/login -> 200 {"token","user"}', login.status === 200 && typeof login.json?.token === 'string' && login.json?.user?.email === email)

  check('POST /simulate as a fan -> 403', isError(await call('POST', '/api/matches/demo/simulate', { body: {}, token }), 403))
  check('bucket "5-10" -> 400', isError(await call('POST', '/api/matches/demo/predictions', { body: { innings: 1, over: 5, bucket: '5-10' }, token }), 400))
  const open = (await call('GET', '/api/matches/demo/predictions/open', { token })).json
  if (open?.available) {
    const p = await call('POST', '/api/matches/demo/predictions', { body: { innings: open.innings, over: open.over, bucket: '6-10' }, token })
    check(`POST /predictions for the open over (${open.innings}.${open.over}) -> 201`, p.status === 201, JSON.stringify(p.json))
    check('the same over again -> 409', isError(await call('POST', '/api/matches/demo/predictions', { body: { innings: open.innings, over: open.over, bucket: '11+' }, token }), 409))
  } else {
    console.log('SKIP  no over open for predictions right now (between innings or editions)')
  }
  const started = (sample?.over ?? 1)
  const late = await call('POST', '/api/matches/demo/predictions', { body: { innings: sample?.innings ?? 1, over: started, bucket: '0-5' }, token })
  check('predicting an over that has started -> 409', isError(late, 409), `${late.status} ${JSON.stringify(late.json)}`)

  const chat = await call('POST', '/api/matches/demo/chat', { body: { text: 'Contract test says hi' }, token })
  check('POST /chat {text} -> 201', chat.status === 201 && chat.json?.text === 'Contract test says hi')
  check('abusive chat -> 422', isError(await call('POST', '/api/matches/demo/chat', { body: { text: 'you are a f*cking idiot' }, token }), 422))
  let limited = null
  for (let i = 0; i < 6 && !limited; i++) {
    const r = await call('POST', '/api/matches/demo/chat', { body: { text: `burst ${i}` }, token })
    if (r.status === 429) limited = r
  }
  check('chat over 5 per 10 s -> 429 with Retry-After', limited !== null && Number(limited.headers.get('retry-after')) > 0)
}

if (process.env.ADMIN_EMAIL && process.env.ADMIN_PASSWORD) {
  const admin = await call('POST', '/api/auth/login', { body: { email: process.env.ADMIN_EMAIL, password: process.env.ADMIN_PASSWORD } })
  const sim = await call('POST', '/api/matches/demo/simulate', { body: { action: 'status' }, token: admin.json?.token })
  check('POST /simulate as admin -> 200', sim.status === 200 && Number.isInteger(sim.json?.lastSeq), JSON.stringify(sim.json))
}

console.log(`\n${failed === 0 ? 'ALL PASS' : 'FAILURES'}: ${passed} passed, ${failed} failed`)
process.exit(failed === 0 ? 0 : 1)
