# Krikbuzz Live

A realtime cricket match centre with AI. Every ball reaches every fan in well under a second. A fan who drops off the network catches up without missing a ball, and the AI never invents a stat.

**Live:** https://krikbuzz-live-bsbo.onrender.com (an always-live demo match, `demo`, one ball every 2.5 s, looping forever)

## What it does

| | |
|---|---|
| **Live feed** | Ball-by-ball feed, scorebug and full scorecard. Overs count legal balls only; extras, free hits and run rate are correct to the ball. |
| **Realtime** | Native WebSocket fan-out through Redis pub/sub across 2 instances. Reconnect with `since=<seq>` replays every missed ball, in order, before live ones. |
| **Predictions** | Predict the next over's runs bucket (`0-5`, `6-10`, `11+`). It locks when the over starts, allows one prediction per fan per over, scores 10 or 3 points, and has a live leaderboard. |
| **Fan chat** | Realtime chat, a 5 per 10 s rate limit (429), and moderation by a local filter plus the LLM (422). |
| **AI** | One commentary line per ball, checked against the ball's data. "Ask the match" in English or Hinglish, where the model only chooses a typed tool. An innings summary with 3 computed highlights. |
| **Bonus** | Wicket push notifications, an installable PWA with an offline scorecard, and voice Ask. |
| **UI** | Mobile first at 360 px, keyboard and screen-reader support, reduced motion, and loading, empty, error and offline states. |

## How it works

`PROBLEM.md` is the brief. [docs/CONTRACT.md](docs/CONTRACT.md) is every endpoint and message, exactly. [ARCHITECTURE.md](ARCHITECTURE.md) is the architecture and the three walkthrough answers:
- [How a reconnecting fan gets missed balls](ARCHITECTURE.md#1-how-a-reconnecting-fan-gets-every-missed-ball)
- [How the AI is stopped from inventing stats](ARCHITECTURE.md#2-how-the-ai-is-stopped-from-inventing-stats)
- [What breaks first at 100,000 fans](ARCHITECTURE.md#3-what-breaks-first-at-100000-fans)

```
React PWA ──HTTPS/WSS──▶ Caddy ──▶ app1, app2 (Spring Boot 4.2, Java 25) ──▶ PostgreSQL
                                        └──── Redis: pub/sub, simulator lease, rate limits, LLM quotas
```

**Stack:**
- Backend: Spring Boot 4.2 (Java 25, virtual threads, plain `WebSocketHandler`), PostgreSQL with Flyway, Redis.
- Web: React 19, TypeScript, Vite, Tailwind 4, TanStack Query.
- LLMs: Gemini, then Groq, then templates.

## Run it locally

You need Docker, JDK 25 and Node 24.

```sh
cp .env.example deploy/.env       # then set JWT_SECRET (32+ bytes) and the admin account
SITE_ADDRESS=:80 docker compose -f deploy/docker-compose.yml --profile localdb up -d --build
open http://localhost
```

This starts Caddy, two app instances, Redis and Postgres. The LLM keys are optional: without them, commentary uses templates and Ask uses the keyword router.

For development: `mvn -f backend spring-boot:run` and `npm --prefix web run dev` (Vite proxies `/api` and `/ws` to `:8080`).

## Tests and proof

| What | Command | Result |
|---|---|---|
| Backend: unit + Testcontainers (real Postgres and Redis; two-instance replay, holder failover, prediction lock races, RFC 8291 vector) | `mvn -f backend verify` | 499 tests, 0 failures |
| Web unit tests | `npm --prefix web test` | 98 tests |
| Browser journey at 360 px (Playwright: feed, scorecard, Ask, sign-up, chat, offline PWA, push notification, focus, reduced motion) | `npm --prefix web run e2e` | 5 passed |
| Contract test (read-only, safe on the live link) | `BASE_URL=https://krikbuzz-live-bsbo.onrender.com scripts/contract_test.sh` | 22 passed on live |
| Contract test with writes (signup, predictions, chat, 403/409/422/429) | `CONTRACT_WRITE=1 BASE_URL=http://localhost scripts/contract_test.sh` | 34 passed locally |
| WebSocket fan-out load (k6) | `docker run --rm -i -e BASE_URL=http://localhost -e FANS=1000 grafana/k6 run - < loadtest/ws_fanout.js` | see below |
| Crash failover | `node scripts/failover_proof.mjs http://localhost 110` and meanwhile `scripts/kill_holder.sh` | worst ball gap 2.83 s (limit 3 s) |

**Load test.** Each fan follows the match, goes offline for 3 s, then reconnects with `since`. Latency is corrected for clock offset with ping/pong:

| Where | Fans | Deliveries | p95 | Max | Gaps / dupes / replay failures |
|---|---|---|---|---|---|
| **Live link (Render free, 1 instance, 0.1 CPU), from India** | 50 | 1,191 | 77.5 ms | 372 ms | 0 / 0 / 0 |
| Local stack (2 instances) | 1,000 | 23,958 | 64 ms | 163 ms | 0 / 0 / 0 |

## Deployment

- **Live:** the Render free plan (`render.yaml`). One web service serves the web build, `/api` and `/ws`, with free Postgres and Key Value. CI runs every test and then deploys on each push to `main`.
  - Because it is one instance, G1 (two instances behind Redis) is proven on the local stack and in `RealtimeIntegrationTest`.
- **VM path:** `deploy/` has Compose, Caddy and a rolling deploy with drain. Measured: 0 failed out of 633 requests during a full rollout.

## Configuration

Every setting comes from the environment. See [.env.example](.env.example). Secrets (`JWT_SECRET`, the admin password, LLM keys, optional VAPID keys) are never committed. The app refuses to start without `JWT_SECRET`.

## Repository

- `backend/`: Spring Boot app, package `com.krikbuzz`.
- `web/`: React PWA.
- `deploy/`: Compose, Caddy and deploy scripts.
- `loadtest/`: k6.
- `scripts/`: contract test and smoke tests.
- `docs/`: contract and design.
