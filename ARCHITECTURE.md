# Krikbuzz Live: architecture

This document explains how the system works and why. The exact API and message shapes live in [CONTRACT.md](docs/CONTRACT.md). It answers the three walkthrough questions directly:
- [How a reconnecting fan gets missed balls](#1-how-a-reconnecting-fan-gets-every-missed-ball)
- [How the AI is stopped from inventing stats](#2-how-the-ai-is-stopped-from-inventing-stats)
- [What breaks first at 100,000 fans](#3-what-breaks-first-at-100000-fans)

```
Browser (React PWA) ──HTTPS/WSS──▶ Caddy ──▶ app1, app2 (Spring Boot 4, Java 25, virtual threads)
                                                 │            │
                                     Redis (pub/sub, lease,   └─ PostgreSQL (source of truth:
                                     rate limits, LLM quota)      users, balls, predictions, chat)
```
- **Live link (Render free plan):** one instance serves the web build, `/api` and `/ws`.
- **Local Compose stack:** the full two-instance system behind Caddy. G1, failover and the 1,000-fan test run here.

## The ball pipeline

One simulator runs at a time, on whichever instance holds a Redis lease. Every 2.5 s it bowls one ball in **one transaction**:
1. **Fence:** `UPDATE matches SET last_seq = last_seq + 1 WHERE last_seq = ?`. A stale holder updates zero rows and stops.
2. **Insert the ball.** `PRIMARY KEY (match_id, seq)` is the last guard against a duplicate seq.
3. **Lock predictions:** on an over's first delivery, insert its `overs` row.
4. **Score:** at an over's end, score its predictions (`WHERE status = 'pending'`, so scoring is idempotent).

After the commit, the holder publishes the ball to Redis. Each instance's hub fans it out to its own sockets.

The lease expires at *next ball due + 150 ms* and is extended as each ball is bowled. If the holder is killed, a standby takes over within one ball. The worst gap measured was 2.83 s, against a 3 s limit (`scripts/failover_proof.mjs`). The new holder rebuilds the match state by replaying the edition's stored balls through the same pure scorecard function, so nothing is lost or repeated.

`seq` never resets. The `demo` match loops forever, and each loop is a new `edition` with random teams.

## 1. How a reconnecting fan gets every missed ball

The client remembers the last `seq` it rendered and reconnects to `/ws?matchId=demo&since=<seq>`, with exponential backoff and jitter. The server then:
1. **Registers the socket as BUFFERING** in the hub. Live balls for it now queue up instead of being sent.
2. **Sends every stored ball with `seq > since`** from Postgres, in order, each followed by its commentary line.
3. **Calls `goLive` on the hub's single dispatcher thread.** It flushes the buffer, drops anything already sent in step 2 (`seq <= lastSent`), and marks the socket LIVE.

Ball dispatch and `goLive` run on the same thread, so a live ball can't slip in between the DB read and going live. The client then gets `caught_up`.

Guards on both sides:
- **The hub repairs its own gaps.** If Redis delivers seq 105 after 103, the hub reads 104 from the DB first. It also polls `matches.last_seq` every second, which catches a lost last message.
- **The client dedupes by `seq`.** If it ever sees a jump, it refills the gap over REST (`/balls?since=`).
- **Slow clients can't hold anyone up.** Each socket has its own bounded queue and one writer. A full queue closes that socket with 1013, and the client reconnects with `since`.

Proof:
- `RealtimeIntegrationTest` replays across two instances (socket on app2, ball bowled on app1) and kills the holder.
- `scripts/ws_smoke.mjs` and `scripts/contract_test.mjs` check replay against a running stack.
- The k6 run below makes every fan reconnect with `since` mid-test. There were 0 gaps, 0 duplicates and 0 replay failures across 1,000 fans.

## 2. How the AI is stopped from inventing stats

The rule: **the model never produces a fact.** Facts come from SQL and the pure scorecard function. The model may choose, phrase or classify, and every output is checked before anyone sees it.

| Feature | What the model may do | What stops invention |
|---|---|---|
| **Ask the match** | Choose one typed tool (`top_scorer`, `batter_figures{name}`, `over_summary{over}`, ... or `cannot_answer`) | The server validates the arguments: names are matched against the squad and overs against 1–20. It runs parameterised queries and **writes the answer from a template**. There is no model-written SQL, arithmetic or answer text. A keyword router (English and Hinglish) answers when the model is down. Questions about predictions, opinions, other matches or real players get a clear refusal. `AskEvalTest` runs 51 questions through both routers. |
| **Commentary** | Rephrase one ball | The prompt holds only that ball's fields. The output is rejected for the template if it contains a number not in the ball, a player or team not in the ball, a wicket or boundary that didn't happen, or more than 140 characters (`CommentaryValidator`). It runs after the ball is published, so it never blocks the feed. Every ball gets exactly one line, and the source (`gemini`, `groq` or `template`) is shown. |
| **Innings summary (G2)** | Rephrase a facts snapshot | The three highlights are computed, not generated. The summary sentence is rejected if it uses a number not in the facts, an unknown name or the wrong winner (`SummaryValidator`). |
| **Moderation** | Answer ABUSIVE or OK | The local filter runs first (leetspeak, separators and Hindi/Hinglish lists). The LLM gets 2.5 s in all (Gemini 1.67 s, then Groq with the rest); if both are down or slow, the local decision stands. |

Chat and question text is wrapped as data and never treated as instructions. All calls go through `LlmClient`: Gemini, then Groq, then templates. Each provider has a timeout, a circuit breaker, and a Redis per-minute and daily quota. 40% of the quota is reserved for Ask and moderation, so commentary can't starve them. Commentary also calls the LLM only while fans are watching.

## 3. What breaks first at 100,000 fans

Measured on the local stack (two app instances with 1 GB each, Caddy 256 MB, one laptop), 1,000 fans each reconnected once:

- p95 delivery latency was 64 ms and the maximum 163 ms.
- There were 0 gaps, duplicates or replay failures.
- app1 and app2 used about 400 MB each. **Caddy was at 194 of its 256 MB.**

At 100× that, the failures arrive in this order:

1. **The edge proxy's memory and file descriptors.** One Caddy holds every socket. At 100k that means 100k file descriptors and several GB of buffers. *Fix:* several proxies behind DNS or a cloud load balancer, raised `ulimit -n`, and smaller per-connection buffers.
2. **Fan-out CPU per instance.** Each ball is serialised once and the same frame is written to every socket. At 2 instances × 50k sockets, a ball is 50k writes per instance in well under a second. Virtual threads make that cheap, but TLS and syscalls add up. *Fix:* more app instances (the hub is already stateless apart from its sockets, and Redis pub/sub fans out to all of them), and terminate TLS at the load balancer.
3. **The reconnect storm after a deploy or network blip.** 100k clients reconnecting with `since` means 100k DB reads of the same few balls. *Fix:* jittered backoff (already in place), plus serving replay from an in-memory ring of the last N balls per instance, so only very old `since` values hit Postgres.
4. **Postgres connections for REST reads.** Scorecard polls from 100k phones. *Fix:* cache `GET /api/matches/demo` for one ball (2.5 s) at the edge or in Redis. It changes only when a ball is bowled.
5. **Chat fan-out and moderation.** Every message goes to every socket, and the LLM moderation quota runs out quickly. *Fix:* shard chat rooms, sample or slow-mode at high volume, and let the local filter decide when the quota is gone (already the fallback).

The things that **don't** break first are the ones designed for it: the single writer (one ball every 2.5 s whatever the audience), prediction locking (an advisory lock plus a unique constraint), and per-socket queues (a slow phone only drops itself).

## Predictions

- **Locking:** an over locks in the same transaction that inserts its first delivery. Prediction transactions read the `matches` row `FOR SHARE` after taking the shared advisory lock, and the ball takes it exclusively. A prediction therefore either commits before the first ball or sees the lock and gets 409.
- **No double predictions:** a unique constraint on (user, match, edition, innings, over) turns a duplicate into 409.
- **Scoring:** 10 points for the exact bucket and 3 for the adjacent one, counting all runs including extras. If an innings ends mid-over, that over is scored on the runs made. Overs that never start are void.

## Bonus features

- **Wicket push:** Web Push with VAPID.
  - **Who sends:** the lease holder sends each wicket once, after it is published.
  - **Encryption:** each payload is encrypted for its browser (RFC 8291), and the code reproduces the RFC's test vector byte for byte.
  - **No SSRF:** endpoints must belong to a known push service.
  - **Keys:** without explicit VAPID keys, a key pair is derived from `JWT_SECRET` with HKDF, so the live link needed no new secret.
  - **Delivery is best effort:** a crash between the commit and the send loses one alert, never a ball.
- **Offline scorecard (PWA):** the service worker precaches the shell and serves the last match reads network-first, so the scorecard opens with no network. The Playwright test checks this offline.
- **Voice Ask:** the Web Speech API in Indian English. The final transcript goes through the same Ask path, and typing always works.

## Load test numbers

| Where | Fans | Deliveries | p95 latency | Max | Gaps / dupes / replay failures |
|---|---|---|---|---|---|
| **Live link (Render free, 1 instance, 0.1 CPU), from India** | 50 | 1,191 | 77.5 ms | 372 ms | 0 / 0 / 0 |
| Local stack (2 instances) | 50 | 597 | 9 ms | 13 ms | 0 / 0 / 0 |
| Local stack (2 instances) | 1,000 | 23,958 | 64 ms | 163 ms | 0 / 0 / 0 |

Each fan follows the match, goes offline for 3 s, reconnects with `since` and must get every missed ball in order. Latency is corrected for clock offset by ping/pong (this machine's clock was 756 ms off Render's, which would otherwise read as latency). Run it with `loadtest/ws_fanout.js` (see the README).
