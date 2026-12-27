# Krikbuzz Live

**A realtime cricket match centre with AI.** Every ball reaches every fan in well under a second. A fan who loses network catches up without missing a ball, and the AI never invents a stat.

### ▶ Live: **https://krikbuzz.me**

The site runs an always-live T20 match, `demo`, with one ball every 2.5 s, looping forever. It's simulated, as the brief asks: each loop is a new edition with random fictional teams.

<p>
  <img src="docs/screenshots/live.png" width="200" alt="Live tab: scorebug, a SIX moment banner, wicket alerts, last innings summary, this over">
  <img src="docs/screenshots/scorecard.png" width="200" alt="Scorecard tab: batting table, extras, yet to bat, fall of wickets">
  <img src="docs/screenshots/predict.png" width="200" alt="Predict tab: next over's runs bucket, locks in 5 balls, leaderboard">
  <img src="docs/screenshots/ask.png" width="200" alt="Ask tab: questions answered from the ball data, with the source shown">
</p>

## What it does

| | |
|---|---|
| **Live feed** | Ball-by-ball feed, scorebug and full scorecard. Overs count legal balls only; extras, free hits and run rate are correct to the ball. |
| **Realtime** | Native WebSockets, fanned out through Redis pub/sub across 2 instances. Reconnecting with `since=<seq>` replays every missed ball, in order, before live ones. |
| **Predictions** | Call the next over's runs: `0-5`, `6-10` or `11+`. It locks when the over starts, allows one call per fan per over, scores 10 for the exact bucket or 3 for an adjacent one, and has a live leaderboard. |
| **Fan chat** | Realtime chat, rate-limited to 5 messages per 10 s (429), with abuse blocked by a local filter plus the LLM (422). English, Hindi and Hinglish. |
| **AI commentary** | Exactly one line per ball. Model lines are checked against that ball's data and fall back to a template if they invent anything. |
| **Ask the match** | Ask in English or Hinglish ("kitne run chahiye?"). The model only picks a stat to look up; the server computes the answer. Predictions, opinions and prompt injection get a clear refusal. |
| **Innings summary** | When an innings ends: three computed highlights (top scorer, best bowler, biggest over) and a checked summary sentence. |
| **Bonus** | Wicket push notifications, an installable PWA whose scorecard opens offline, and voice Ask. |
| **UI** | Mobile first at 360 px: keyboard and screen-reader support, reduced motion, and loading, empty, error and offline states. |

## Try it in a minute

1. Open https://krikbuzz.me. The **Live** tab updates every 2.5 s, and the green pill shows your round-trip time.
2. **Ask** "who is the top scorer?" or "kitne run chahiye?". Then try "who will win?" and watch it refuse.
3. **Sign in** (create an account) to **Predict** the next over and join the **Chat**.
4. Turn off your network for a few seconds, then turn it back on. The feed catches up without a gap.

Or call the API directly:

```sh
curl https://krikbuzz.me/api/health
curl "https://krikbuzz.me/api/matches/demo/balls?since=0"
curl -X POST https://krikbuzz.me/api/matches/demo/ask -H 'Content-Type: application/json' -d '{"question":"who is the top scorer?"}'
```

WebSocket: `wss://krikbuzz.me/ws?matchId=demo&since=<last seq>`. Every endpoint and message is in [docs/CONTRACT.md](docs/CONTRACT.md).

## How it works

```
React PWA ──HTTPS/WSS──▶ Caddy ──▶ app1, app2 (Spring Boot 4.2, Java 25) ──▶ PostgreSQL (source of truth)
                                        └──── Redis: pub/sub, simulator lease, rate limits, LLM quotas
```

- **One simulator at a time.** The instance that bowls holds a Redis lease, and each ball's transaction is fenced on `last_seq`. If that instance crashes, another takes over within one ball. The worst gap measured was 2.83 s, against a 3 s limit.
- **Commit, then publish.** A ball is committed to Postgres, published to Redis, and each instance fans it out to its own sockets. Each socket has a bounded queue and one writer, so a slow phone only drops itself.
- **Gapless replay.** A reconnecting socket buffers live balls while the missed ones are sent from the database, then goes live on the hub's dispatcher thread. That rules out gaps, duplicates and reordering.
- **The AI never produces a fact.** Facts come from SQL and one pure scorecard function. The model only chooses, phrases or classifies, and every output is validated before anyone sees it. Calls go to Gemini, then Groq, then templates, with timeouts, circuit breakers and daily quotas.

The full design, with answers to the walkthrough questions, is in **[ARCHITECTURE.md](ARCHITECTURE.md)**:
- [How a reconnecting fan gets missed balls](ARCHITECTURE.md#1-how-a-reconnecting-fan-gets-every-missed-ball)
- [How the AI is stopped from inventing stats](ARCHITECTURE.md#2-how-the-ai-is-stopped-from-inventing-stats)
- [What breaks first at 100,000 fans](ARCHITECTURE.md#3-what-breaks-first-at-100000-fans)

**Stack**

| Part | Technology |
|---|---|
| Backend | Spring Boot 4.2, Java 25, virtual threads, a plain `WebSocketHandler` (no STOMP), PostgreSQL with Flyway, Redis |
| Web | React 19, TypeScript, Vite, Tailwind 4, TanStack Query, vite-plugin-pwa |
| AI | `gemini-3.5-flash-lite`, then `openai/gpt-oss-20b` on Groq, then templates |

## Proof

| What | Command | Result |
|---|---|---|
| Backend: unit tests plus Testcontainers (real Postgres and Redis): two-instance replay, crash failover, prediction lock races, the RFC 8291 push vector | `mvn -f backend verify` | **502 tests, 0 failures** |
| Ask evaluation: 51 questions through both the LLM router and the keyword router | part of `verify` (`AskEvalTest`) | all pass |
| Web unit tests | `npm --prefix web test` | **98 passed** |
| Browser journey at 360 px (Playwright): feed, scorecard, Ask, sign-up, chat, offline PWA, push notification, focus, reduced motion | `npm --prefix web run e2e` | **5 passed** |
| Contract test on the live link (read-only) | `BASE_URL=https://krikbuzz.me scripts/contract_test.sh` | **22 / 22** |
| Contract test with writes: signup, predictions, chat, and the 403, 409, 422 and 429 paths | `CONTRACT_WRITE=1 BASE_URL=http://localhost scripts/contract_test.sh` | **34 / 34** locally |
| Crash failover | `node scripts/failover_proof.mjs http://localhost 110` and meanwhile `scripts/kill_holder.sh` | worst ball gap **2.83 s** (limit 3 s) |

**Load test** ([loadtest/ws_fanout.js](loadtest/ws_fanout.js), k6). Every fan follows the match, goes offline for 3 s, then reconnects with `since`. Latency is corrected for clock offset with ping/pong.

| Where | Fans | Deliveries | Median | p95 | Max | Gaps / duplicates / replay failures |
|---|---|---|---|---|---|---|
| **https://krikbuzz.me** (Render free plan, 1 instance), from India | 50 | 1,189 | 59 ms | **80 ms** | 173 ms | **0 / 0 / 0** |
| Local stack (2 instances) | 1,000 | 23,958 | 22 ms | **64 ms** | 163 ms | **0 / 0 / 0** |

```sh
docker run --rm -i -e BASE_URL=https://krikbuzz.me -e FANS=50 grafana/k6 run - < loadtest/ws_fanout.js
```

## Run it locally

You need Docker. JDK 25 and Node 24 are only needed for development.

```sh
cp .env.example deploy/.env    # set JWT_SECRET (32+ chars) and the admin account; LLM keys are optional
SITE_ADDRESS=:80 docker compose -f deploy/docker-compose.yml --profile localdb up -d --build
```

Open http://localhost. This is the full production shape: Caddy, two app instances, Redis and Postgres.
- **Without LLM keys:** commentary uses templates and Ask uses the keyword router.
- **The admin account** (for `/simulate`) is seeded from `ADMIN_EMAIL` and `ADMIN_PASSWORD`.

| Task | Command |
|---|---|
| Backend with hot reload | `mvn -f backend spring-boot:run` |
| Web dev server (proxies `/api` and `/ws` to `:8080`) | `npm --prefix web run dev` |
| Stop the stack | `docker compose -f deploy/docker-compose.yml --profile localdb down` |

## Deployment

- **Live:** the Render free plan (`render.yaml`). One web service serves the React build, `/api` and `/ws` from the same origin, with free Postgres and Key Value.
  - CI runs every test, then deploys on each push to `main`.
  - `krikbuzz.me` points at it, so the link stays the same if hosting moves.
- **VM path:** `deploy/` has Docker Compose, Caddy and a rolling deploy with drain. Measured: 0 failed out of 633 requests during a full rollout.

## Known limitations

- **Two instances (G1) runs locally, not on the live link.** The free plan runs one instance, so G1 is proven on the local stack and in `RealtimeIntegrationTest`.
- **Not every commentary line is AI-written.** Free LLM tiers allow hundreds of calls a day, but a ball comes every 2.5 s. So the model writes highlight balls (wickets, boundaries, extras, the last ball of an over) while fans are watching, and templates write the rest. Each line shows its source. `COMMENTARY_LLM_BALLS=all` sends every ball to the model when there's quota for it.
- **Render's edge drops WebSocket close frames.** When the server rejects a socket, it first sends an `error` message with the code (4400 or 4404), and that message is the authoritative signal.
- **Wicket alerts are best effort.** A crash between committing a ball and sending the alert loses that one alert, never a ball.

## Configuration

Every setting comes from the environment: see [.env.example](.env.example). Secrets (`JWT_SECRET`, the admin password, LLM keys, optional VAPID keys) are never committed, and the app refuses to start without `JWT_SECRET`.

## Repository

| Path | What |
|---|---|
| `backend/` | Spring Boot app (`com.krikbuzz`): `match`, `realtime`, `prediction`, `chat`, `moderation`, `ai`, `ask`, `summary`, `push`, `auth` |
| `web/` | React PWA, with Playwright tests in `web/e2e` |
| `deploy/` | Docker Compose, Caddy and the rolling deploy |
| `loadtest/` | k6 WebSocket fan-out test |
| `scripts/` | Contract test, smoke tests, failover proof |
| `docs/` | [CONTRACT.md](docs/CONTRACT.md) and screenshots |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Design and the walkthrough answers |
