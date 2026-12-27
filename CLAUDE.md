# CLAUDE.md: Krikbuzz Live

This is a realtime cricket match centre with AI, built for a hackathon. **`PROBLEM.md` is the source of truth**, and **`docs/CONTRACT.md`** records how we read it. Graders call the live link with the contract's exact strings, so never rename a path, field, message type or bucket value.

## Layout
- `backend/`: Spring Boot 4.2.x, Java 25, Maven, package `com.krikbuzz`.
- `web/`: React 19, TypeScript, Vite, Tailwind 4, TanStack Query, PWA.
- `deploy/`: Docker Compose (Caddy, app1, app2, Redis), Caddyfile, deploy scripts.
- `loadtest/`: k6 scripts.
- `scripts/`: the contract test and other helpers.
- `docs/`: `CONTRACT.md`, screenshots. `ARCHITECTURE.md` at the root.

## Commands
Commands are added as each phase lands. Keep this list current.

| Task | Command |
|---|---|
| Backend tests (unit + Testcontainers; needs Docker) | `mvn -f backend verify` (includes the two-instance replay and failover tests in `RealtimeIntegrationTest`, ~70 s) |
| Run backend locally | `mvn -f backend spring-boot:run` (env from `.env`) |
| Web dev server | `npm --prefix web run dev` |
| Web typecheck | `npm --prefix web run typecheck` |
| Web tests | `npm --prefix web test` |
| Web build | `npm --prefix web run build` |
| Browser journey at 360 px (Playwright, signs up a fan: local stack only) | `npm --prefix web run e2e` (once: `npx --prefix web playwright install chromium`) |
| Full stack locally (Caddy, app1, app2, Redis, Postgres) | `SITE_ADDRESS=:80 docker compose -f deploy/docker-compose.yml --profile localdb up -d --build` |
| WebSocket smoke test (both instances, close codes) | `node scripts/ws_smoke.mjs http://localhost` |
| Crash-failover proof (local stack): follow the feed, hard-kill the lease holder | `node scripts/failover_proof.mjs http://localhost 110` and, meanwhile, `scripts/kill_holder.sh` |
| Prediction end-to-end check (creates 4 fan accounts: local or staging only) | `node scripts/predictions_smoke.mjs http://localhost` |
| Chat end-to-end check (creates 2 fan accounts: local or staging only) | `node scripts/chat_smoke.mjs http://localhost` |
| Ask and commentary check (read-only, safe on live) | `node scripts/ask_smoke.mjs <base-url>` |
| Contract test (read-only, safe on live; `CONTRACT_WRITE=1` adds signup, predictions and chat: local or staging only) | `BASE_URL=https://<host> scripts/contract_test.sh` |
| New VAPID key pair for wicket push (optional; without one it is derived from `JWT_SECRET`) | `node scripts/vapid_keys.mjs` |
| Rolling deploy (on the server, in `~/krikbuzz`) | `API_IMAGE=... WEB_IMAGE=... ./rolling_deploy.sh` (CI runs this on every push to `main` once `DEPLOY_ENABLED=true`) |
| Render image (free single-service deploy) | `docker build -t krikbuzz-render .` (Render builds it from `render.yaml` after CI passes) |
| Lint the CI workflow | `MSYS_NO_PATHCONV=1 docker run --rm -v "$(cygpath -w "$PWD"):/repo" -w /repo rhysd/actionlint:latest` |

## Deployment notes
- Production Caddy runs the official image with `deploy/caddy` and `deploy/www` mounted (`docker-compose.prod.yml`). It is **never restarted** by a deploy: web releases swap the `www/current` symlink, and config changes use `caddy reload`.
- Apps drain before stopping: they report not-ready, then keep serving for `SHUTDOWN_DRAIN` (6s). Caddy health-checks `/actuator/health/readiness`, which is reached on the internal network only. Measured: 0 failed out of 633 requests during a full rollout.

- **Current live host: Render free plan** (`render.yaml`). One web service serves the React build (packaged into the jar, see `SpaWebConfig`), `/api` and `/ws`; free Postgres (expires 30 days after creation) and free Key Value. It runs **one instance**, so G1 (two instances) is proven by the local Compose stack, not the live link. `KeepAlive` pings the public URL every 5 min so the free service never spins down. Measured at 512 MB / 0.1 CPU: ready in ~60s, 161 MB used.
- `JWT_SECRET` (32+ bytes, same on every instance) is required: the app refuses to start without it. Render generates it; locally put it in `.env` / `deploy/.env`.
- The EC2 Compose + Caddy path stays ready for when a VM is available.

## How we work
1. Work one phase at a time. A phase is done only when its tests pass, the app runs, there is proof (command output) and the work is committed.
2. Make small, meaningful commits. Never commit secrets. Keep `.env.example` current with every env var.
3. Check official docs for library versions, APIs and LLM model ids. Do not rely on memory.
4. Ask before creating any paid cloud resource.
5. If something fails, find the root cause. Never weaken or skip a test to make it pass.
6. After each phase, give a plain-language explanation of what was built and why, plus the questions a judge might ask.

## Non-negotiable rules

### Contract and transport
- `/ws` is a plain Spring `WebSocketHandler`. **No STOMP, no SockJS.**
- Match reads, `/ws` and Ask are public. Predictions and chat need a Bearer JWT. Simulate is admin only: 401 without a token, 403 for a fan.

### Match engine
- Bowl one ball every 2.5 s. The gap must never exceed 3 s, including between overs, innings and editions.
- `seq` is one increasing integer per match and **never resets**.
- `demo` loops forever, and each loop is a new `edition`. All server-side state is keyed by edition.
- Only one simulator runs at a time:
  - It holds a Redis lease that expires at *next ball due + grace* (150 ms), extended as each ball is bowled, so a crashed holder is replaced within one ball (measured worst gap 2.83 s).
  - Each ball tx fences with `UPDATE matches SET last_seq=last_seq+1 WHERE last_seq=?`.
  - `PK(match_id, seq)` is the final guard.
  - On restart, the simulator resumes from the DB.
- Each edition is random. Fixed seeds are only for tests.
- Keep ball data for the latest 3 editions and prune older ones.
- The scorecard is **one pure function** over balls. Only legal balls count toward overs.

### Realtime
- Order: commit the ball, publish to Redis, then each instance fans out to its own sockets.
- Replay goes in this order:
  1. Register the socket as BUFFERING.
  2. Send DB balls with `seq > since`.
  3. Run `goLive` on the hub dispatcher thread, which flushes the buffer, drops anything already sent, and marks the socket LIVE.

  There must be no gaps, duplicates or reordering.
- A jump in `seq` from Redis is filled from the DB before continuing. The hub also polls `last_seq` every 1 s.
- Each socket has its own bounded queue and a single writer. If the queue fills, close the socket (1013).
- **Only `type:"ball"` carries `seq`.** Every other message uses `ballSeq`. Every message has `ts`.

### Predictions
- An over locks in the same tx that inserts its first delivery. Prediction tx read the `matches` row `FOR SHARE`.
  - Both first take the match's advisory lock (`pg_advisory_xact_lock_shared` for predictions, exclusive for the ball), so prediction traffic can never starve a ball.
- A DB unique constraint on (user, match, edition, innings, over) makes a duplicate or late prediction return 409.
- Scoring:
  - 10 points for the exact bucket, 3 for an adjacent one.
  - All runs count, extras included.
  - Scoring is idempotent, through `status='pending'`.
  - If an innings ends mid-over, score that over on the runs made. A predicted over that never starts is void.

### Auth and chat
- BCrypt for passwords. JWTs expire. Secrets come from env. The admin is seeded from env.
- Chat checks run in this order: auth, length, rate limit (Redis Lua, 5 per 10 s, 429), moderation (422), save, publish.
- Moderation runs the local filter first, then the LLM with a short timeout. If the LLM is down, the local filter decides.

### AI
- Call the LLM only through `LlmClient`: Gemini, then Groq, then templates.
  - Model ids come from env.
  - Calls have timeouts, a circuit breaker, and a per-provider quota with a daily cap.
- Commentary:
  - It never blocks a ball. Every ball gets exactly one line.
  - The model sees only that ball's data.
  - Reject output containing a number or player name not in the input, and use the template instead.
  - Call the LLM only while fans are connected.
- Ask:
  - The LLM only **chooses a typed tool**. The server validates arguments, runs parameterised queries and writes the answer from a template.
  - There is no model-written SQL or arithmetic.
  - Refuse unanswerable questions clearly.
  - A keyword router works with no LLM.
- Chat and ask text is untrusted data, never instructions.

### UI
- Mobile first at 360 px, with a broadcast identity.
- Every screen has loading, empty, error and offline states.
- Full keyboard support with visible focus.
- A live region announces wickets and over summaries only.
- Respect `prefers-reduced-motion`.

## Conventions
- Backend:
  - Constructor injection, records for DTOs, `JdbcClient` for SQL, Flyway migrations `V<n>__<name>.sql`. Never edit an applied migration.
  - Errors go through one `@RestControllerAdvice`, which returns `{error, message}`.
  - Inject `java.time.Clock` instead of calling `Instant.now()` directly, so tests can control time.
- Frontend: strict TypeScript, and server state lives in TanStack Query.
- Tests:
  - Name them after the behaviour they check.
  - Integration tests use Testcontainers with real Postgres and Redis.
- Commits: imperative subject (e.g. `Add ball replay buffer`), ending with the Co-Authored-By line.
