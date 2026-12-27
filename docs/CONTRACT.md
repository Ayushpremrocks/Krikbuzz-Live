# Krikbuzz Live: contract notes

`PROBLEM.md` is the source of truth. This file records how we read every part of its **Required contract** and every decision the contract leaves open. Graders call these paths with these exact strings, so **never rename a path, field, message type or bucket value**.

Items marked **(+)** are additions the contract does not require. Everything not marked comes directly from `PROBLEM.md`.

## Conventions

- JSON everywhere, UTF-8, `camelCase` field names.
- Auth: `Authorization: Bearer <jwt>`. The token is a JWT signed with HS256, expires after 12 hours and carries the claims `sub` (user id), `role` and `name`.
- Roles: `fan` (the default) and `admin`. Signup never sets the role, and a `role` field in the signup body is ignored. The admin is seeded from `ADMIN_EMAIL` / `ADMIN_PASSWORD`.
- Every error response has the body `{"error":"<code>","message":"<human text>"}`.

| Status | `error` code | When |
|---|---|---|
| 400 | `validation_failed` | Bad or missing input |
| 401 | `unauthorized` | Missing, invalid or expired token; wrong login |
| 403 | `forbidden` | Authenticated but the wrong role |
| 404 | `not_found` | Unknown match or route |
| 409 | `conflict` | Duplicate email, duplicate prediction, or prediction for an over that has started |
| 422 | `moderation_blocked` | Chat message judged abusive |
| 429 | `rate_limited` | Too many requests. The response includes a `Retry-After` header in seconds. |

- The only match id is `demo`. Any other id returns 404 (REST) or close code 4404 (WS).

## REST endpoints

### `GET /api/health`
Returns 200 `{"status":"ok"}`. Public.

### `POST /api/auth/signup`
Body: `{email, password, name}`.

| Field | Rule |
|---|---|
| `email` | Valid format, case-insensitive, unique |
| `password` | 8–72 characters (72 is BCrypt's limit) |
| `name` | 1–40 characters after trimming |

- Success: **201** `{"token":"...","user":{"id":1,"email":"...","name":"...","role":"fan"}}`.
- 400 for invalid input, 409 if the email is already registered.

### `POST /api/auth/login`
Body: `{email, password}`. Returns **200** with the same body as signup, or 401 for wrong credentials. A wrong password and an unknown email get the identical 401 response.

### (+) `GET /api/me`
Needs a token. Returns **200** `{"user":{"id":1,"email":"...","name":"...","role":"fan"}}`, read fresh from the database. 401 without a valid token.

### `GET /api/matches`
Public. Returns:
```json
{"matches":[{"id":"demo","title":"...","status":"live","edition":42,
  "teams":{"home":"...","away":"..."},"score":{"innings":1,"runs":87,"wickets":2,"overs":"10.3"}}]}
```

### (+) `GET /api/matches/:id`
Public. Returns the match detail plus the full computed scorecard (batting, bowling, extras, fall of wickets, target and result) for the current edition.

### `GET /api/matches/:id/balls?since=<seq>`
Public. Returns `{"balls":[ ... ]}`: every retained ball with `seq > since`, in ascending `seq` order.
- If `since` is omitted, it is treated as `0`, so the response holds every retained ball.
- Retention is the latest 3 editions. If `since` is older than that, the response starts at the oldest retained ball.
- 400 if `since` is not a non-negative integer. 404 for an unknown match.
- Each ball object has exactly the shape of the WebSocket `ball` message (below), plus `commentary` (string or null) and `commentarySource` (`gemini`, `groq`, `template` or null).

### `POST /api/matches/:id/predictions`
Needs a token, otherwise 401. Body: `{innings, over, bucket}`.

| Field | Rule |
|---|---|
| `innings` | `1` or `2` |
| `over` | **1-based**, `1`–`20`. Over 5 is the deliveries shown as 4.1–5.0. |
| `bucket` | Exactly `"0-5"`, `"6-10"` or `"11+"` |

- The prediction binds to the **current edition** on the server. Once an edition's final ball is bowled, predictions bind to the next edition, which starts on the next tick.
- Any over that has **not yet started** in that edition can be predicted. The UI offers only the next over.
- Success: **201** `{"id":..,"edition":..,"innings":..,"over":..,"bucket":"6-10","status":"pending","points":0,"actualRuns":null,"createdAt":".."}`.
- 400 for invalid fields (checked after the token, before the match exists check). **409** if this user already predicted that over, the over has already started (it is locked), or its innings has already ended (its remaining overs will never be bowled).
- An admin restart abandons the edition: every pending prediction in it, including the over in progress, is void.

### (+) `GET /api/matches/:id/predictions/open`
The token is optional. Returns `{"edition":..,"innings":..,"over":..,"ballsUntilLock":..,"available":true,"myPrediction":null|{...}}`.
- The over is the next one not yet started: the over after the one being bowled, or, between overs, the one about to start. After the 20th over of an innings it is over 1 of the chase, then over 1 of the next edition.
- `available` is `false` only during the chase's 20th over. Nothing in the edition can still be predicted then, and predictions bind to the current edition until it ends, so the next edition's over 1 is shown but cannot be called yet (a call returns 409).
- `ballsUntilLock` counts the **legal** balls left in the over being bowled (wides and no-balls add deliveries). `0` means the predicted over starts, and locks, with the next delivery.

### (+) `GET /api/matches/:id/predictions`
Needs a token. The caller's latest 20 predictions, newest first: `{"predictions":[{...,"status":"pending"|"scored"|"void","points":..,"actualRuns":..}]}`.

### `GET /api/matches/:id/leaderboard`
Public. Returns:
```json
{"leaderboard":[{"rank":1,"userId":7,"name":"Asha","points":43,"predictions":12}]}
```
- Points are cumulative across all editions of the match.
- Ranking is competition ranking (1, 1, 3), ordered by points descending, then name.
- `predictions` counts every prediction the fan made for the match (pending, scored and void).
- Shows the top 50. Reads are cached for 1 s; the socket's `leaderboard` message carries a fresh top 50 whenever an over is scored.

### `POST /api/matches/:id/chat`
Body: `{text}`. The server checks in this order:

| Order | Check | Failure |
|---|---|---|
| 1 | Token | 401 |
| 2 | Trimmed length 1–280 | 400 |
| 3 | Rate limit: 5 per 10 s per user, Redis sliding window | 429 |
| 4 | Moderation: local filter, then LLM | 422 |

If every check passes, the message is saved and published.
- Success: **201** `{"id":..,"user":{"id":..,"name":".."},"text":"..","createdAt":".."}`.
- Every request that passes checks 1 and 2 counts toward the rate limit, including ones moderation then rejects.
- Length is counted in Unicode code points after trimming, so an emoji counts as 1. Control characters become spaces.
- **429** carries `Retry-After` (whole seconds until the oldest counted message leaves the window). The window is per user per match and is checked atomically by one Lua script, so a burst of parallel requests lets exactly 5 through.
- **Moderation:**
  - The local filter normalises the text first: case, look-alike letters, leetspeak inside words, separators (`f.u.c.k`), repeated letters and Devanagari nukta.
  - It then matches English, Hindi and Hinglish word lists, masked spellings (`ch*tiya`), insults aimed at a person (`you idiot`, `tu pagal`), threats and set phrases.
  - If the local filter passes the text, the LLM classifier (Phase 6, through `LlmClient`) gets 2.5 s in all. A provider with a fallback behind it gets two thirds of what is left, so Gemini gets 1.67 s and Groq the rest. A timeout or error lets the local verdict stand.
  - A blocked message is neither saved nor published. The error body is `{"error":"moderation_blocked","message":...}`.
- The saved message is published to every instance and reaches each socket as `{type:"chat",id,user,text,createdAt,ts}`. A chat message carries no `seq`.

### (+) `GET /api/matches/:id/chat?limit=50`
Public. Returns `{"messages":[...]}` for the current edition and earlier retained ones, newest last. `limit` is 1–100 (default 50); anything else is 400. Unknown match is 404.

### `POST /api/matches/:id/ask`
Public, IP rate limited to 10 per minute (429). Body: `{question}`, 1–300 characters, otherwise 400.
- Checks, in order: unknown match 404, question 1–300 code points after trimming (else 400), then 10 per minute per client IP (429 with `Retry-After`). The IP is the first `X-Forwarded-For` hop the proxy passes on.
- Returns **200** `{"answer":"...","tool":"top_scorer","source":"gemini"}`. `answer` is the contract field; `tool` and `source` (`gemini`, `groq` or `keywords`) are additions that show how it was answered.
- **How an answer is made:**
  1. The model (Gemini, else Groq) sees only the question, wrapped as `<question>…</question>` and declared untrusted, and must call exactly one typed tool. It never sees match data and never writes the answer.
  2. The server validates the tool and its arguments strictly (`innings` 1–2, `over` 1–20, `player` a string of at most 60 characters). Any unknown tool, wrong type or missing argument discards the call.
  3. With no model, or a discarded call, the keyword router picks the tool (English and Hinglish).
  4. The server runs the tool over the current edition's balls with the same pure reducer as the scorecard and writes the answer from a fixed template. There is no model-written SQL, text or arithmetic.
- Tools: `score`, `run_rate`, `required_rate`, `target`, `top_scorer`, `top_wicket_taker`, `batter_figures(player)`, `bowler_figures(player)`, `last_over`, `over_summary(over)`, `fall_of_wickets`, `extras`, `partnership`, `boundaries`, `current_batters`, `current_bowler`, `result` (most take an optional `innings`), and `cannot_answer(reason)`.
- Player names are matched to this edition's squads by surname, forgiving one typo (two for long names). An unknown name gets "I couldn't find a player called …".
- Unanswerable questions (predictions, opinions, other matches, real players, anything off topic, prompt injection) still return 200, with a clear refusal that lists what can be asked.

### (+) `GET /api/matches/:id/summaries`
Public. G2 innings summaries, newest first: the current edition's, then the previous edition's (the chase summary is otherwise gone one ball after the result). Each is `{edition, innings, ballSeq, summary, highlights[3], source, createdAt}`. Unknown match is 404.
- Written once per innings, when it ends (`PK(match_id, edition, innings)`, insert-if-absent), off the bowling thread.
- The **three highlights** are computed from the innings and written from templates: the top scorer, the best bowler (or the tightest spell) and the biggest over. They are never model-written.
- The **summary** sentence may come from the model, which sees only a facts snapshot of the innings. It is rejected for the template if it uses a number not in the facts, names a player or team not in the facts, names the wrong winner, or is not short plain text.

### (+) Wicket alerts (Web Push)
- `GET /api/push/key` is public: `{"enabled":true,"publicKey":"<VAPID, base64url>"}`, or `{"enabled":false}`.
- `POST /api/push/subscriptions` needs a token (401). The body is the browser's `PushSubscription.toJSON()`: `{endpoint, keys:{p256dh, auth}}`. Success is **201** `{"subscribed":true}`.
  - It returns 400 unless the endpoint is `https` on a browser push service (FCM, Mozilla, Windows, Apple), with no user info or port, at most 1024 chars. Our server POSTs there, so no other URL is accepted (no SSRF).
  - It also returns 400 unless `p256dh` is a P-256 point on the curve and `auth` is 16 bytes.
  - Subscribing again updates the existing row. A fan keeps their 5 newest browsers.
- `GET /api/push/subscriptions?endpoint=` returns `{"subscribed":bool}` for the signed-in fan.
- `DELETE /api/push/subscriptions {endpoint}` returns **204**. It removes only the caller's own row.
- Sending:
  - Only the simulator's lease holder sends, after the wicket ball is committed and published, so each wicket is sent once.
  - The alert is `{title, body, tag, seq}`, for example `WICKET! A. Varma 28 (19)` and `c G. Rawat b P. Hansda · River Rangers 63/3 (7.5 ov)`. `seq` is the wicket ball's seq.
  - It is encrypted for each browser (RFC 8291 `aes128gcm`) and signed with VAPID (RFC 8292). Headers: `TTL: 120`, `Urgency: high`, `Topic: wicket`.
  - If the push service answers 404 or 410, the subscription is deleted.
  - Delivery is best effort. If the holder crashes between the commit and the send, that one alert is lost. A ball is never lost.
- VAPID keys come from `VAPID_PUBLIC_KEY` and `VAPID_PRIVATE_KEY`. Without them, a key pair is derived from `JWT_SECRET` by HKDF, so every instance agrees on it.

### (+) `GET /api/ai/status`
Public. `{"providers":[{name,model,configured,breaker,usedToday,dailyCap,ok,failed}],"fallback":"template"}`. It never includes keys.

### `POST /api/matches/:id/simulate`
Admin only: 401 without a token, **403** for a fan. Optional body `{"action":"status"|"restart"}`. The default is `status`.
- `restart` ends the current edition now (result `abandoned`) and starts a new edition on the next tick. `seq` keeps increasing.
- Returns **200** `{"status":"running","edition":..,"lastSeq":..,"leaseHolder":"app1"}`. `status` is `running` (a lease holder exists), `restarting` (right after a restart request) or `stopped` (no holder).
- Any instance can answer: a restart is a Redis flag that the lease holder acts on at its next tick. The abandoned edition ends with a `match_event` of kind `result` and result `"Match abandoned"`.

## WebSocket: `/ws?matchId=<id>&since=<seq>`

- Public: no token. Plain WebSocket. **No STOMP, no SockJS.**
- Every server message is a JSON text frame with `type` and `ts` (server send time, epoch ms).
- **Only `type:"ball"` messages carry a field named `seq`.** Every other message refers to a ball with `ballSeq`.

### Connection sequence
1. The server sends `{"type":"hello","matchId":"demo","edition":42,"latestSeq":10345,"instance":"app2","ts":...}`.
2. If `since` was given, the server replays every retained ball with `seq > since`, in order. After each replayed ball comes that ball's stored `commentary` message, if it has one.
3. The server sends `{"type":"caught_up","lastSeq":10345,"ts":...}`. This also happens when there was nothing to replay or `since` was omitted.
4. Live messages follow.

There are no gaps, duplicates or reordering between replay and live (see `ARCHITECTURE.md`).

If `since` is ahead of the server (`since > latestSeq`), the connection simply goes live. `latestSeq` in `hello` lets the client notice.

When the server rejects a connection (4400 or 4404), it first sends `{"type":"error","code":4404,"error":"not_found","message":"...","ts":...}` (`error` is `bad_request` for 4400), then closes with that code about 200 ms later. Some proxies (Render's edge) drop close frames sent by the server, so the message is the authoritative signal: on `error`, clients should close the socket themselves. Server-initiated 1012/1013 closes get the same treatment in Phase 3.

| Close code | Meaning |
|---|---|
| 4400 | `since` is not a non-negative integer, or `matchId` is missing |
| 4404 | Unknown match |
| 1013 | The client was too slow and its outbound queue filled. It should reconnect with `since`. |
| 1012 | The server is restarting. The client should reconnect with `since`. |

### `ball`
```json
{"type":"ball","seq":10346,"matchId":"demo","edition":42,"innings":1,
 "over":11,"ballInOver":4,"overs":"10.4",
 "batter":"R. Kale","nonStriker":"D. Mistry","bowler":"S. Rao",
 "runsBat":1,"extras":null,"totalRuns":1,"isLegal":true,"freeHit":false,
 "wicket":null,
 "score":{"runs":88,"wickets":2,"legalBalls":64,"overs":"10.4","runRate":8.25},
 "target":null,"createdAt":1767225600123,"ts":1767225600140}
```

| Field | Meaning |
|---|---|
| `over` | 1-based over number |
| `ballInOver` | Count of legal balls bowled so far in this over, 0–6 |
| `extras` | `{"type":"wide"\|"noball"\|"bye"\|"legbye","runs":n}` or `null` |
| `wicket` | `{"kind":"bowled"\|"caught"\|"lbw"\|"runout"\|"stumped","playerOut":"..","fielder":".."\|null}` or `null` |
| `score` | The innings state after this ball, from the pure scorecard function |
| `createdAt` | Commit time of the ball |
| `ts` | Send time of this message |

### Other message types
| type | Fields |
|---|---|
| `commentary` | `ballSeq, text, source` (`gemini`\|`groq`\|`template`) |
| `chat` | `id, user{id,name}, text, createdAt` |
| `prediction_window` | `edition, innings, over, status` (`open`\|`locked`), `ballSeq`. `locked` comes with an over's first delivery; `open` names the next over to predict, sent then and when an innings or edition ends. |
| `prediction_scored` | `edition, innings, over, runs, bucket, ballSeq`. Sent for every over when it ends, whether or not anyone predicted it; `bucket` is the bucket the over's runs fell in. |
| `leaderboard` | `top[]`, with the same item shape as REST |
| `match_event` | `kind` (`edition_start`\|`innings_end`\|`result`), details, `ballSeq` |
| `innings_summary` | `edition, innings, ballSeq, summary, highlights[3], source` (G2, once per innings) |
| `heartbeat` | Sent every 15 s, alongside WS ping frames |
| `pong` | The reply to a client `{"type":"ping"}` |

## Match rules (simulator)

- A ball is bowled every 2.5 s, and the gap is never more than 3 s, including between overs, innings and editions.
- `demo` loops forever. Each loop is a new `edition`, with fresh random squads and outcomes.
- `seq` never resets across editions or restarts.
- Only one simulator bowls: it holds a Redis lease (`SET NX PX`) that always expires 150 ms after the next ball is due; the holder extends it as it bowls each ball, and standbys retry every 50 ms. If the holder crashes at any moment, a standby resumes from the database and bowls within about 2.8 s of the previous ball, so the gap stays under 3 s. Each ball's transaction is fenced by `UPDATE matches SET last_seq = last_seq + 1 WHERE last_seq = ?`, and `PRIMARY KEY (match_id, seq)` is the final guard.
- T20 rules: 20 overs, 10 wickets, at most 4 overs per bowler, no bowler bowls two overs in a row.
  - Wides and no-balls are not legal balls. A no-ball gives a free hit.
  - The chase ends as soon as the target is reached.
  - Tie result: `"Match tied"`, with no super over, so innings is always 1 or 2.

## Predictions

| Rule | How it works |
|---|---|
| Lock | An over locks in the **same DB transaction** that inserts its first delivery. |
| Scoring | Uses all runs in the over, extras included. |

| Actual bucket compared with predicted | Points |
|---|---|
| Same bucket | 10 |
| Adjacent bucket (`0-5`↔`6-10`, `6-10`↔`11+`) | 3 |
| Otherwise | 0 |

- If an innings ends mid-over, that over is scored on the runs made.
- A predicted over that never starts is **void** and scores 0 points.
- Scoring is idempotent: it only moves rows out of `status='pending'`, so a replayed or retried scoring changes nothing.
- How the lock holds under load: a prediction's transaction reads the `matches` row `FOR SHARE`, so it waits for any ball transaction (which updates that row) and then sees the over's row if that ball started it. Both sides first queue on a Postgres advisory lock (shared for predictions, exclusive for the ball): without it, a steady stream of `FOR SHARE` readers can keep the ball's update waiting. With it, the ball waits only for predictions already in flight.

## Data retention

- **Commentary:** every ball gets exactly one line, written after the ball is published, so it never delays a ball. While any fan is connected to any instance, highlight balls (wickets, boundaries, extras, free hits, an over's last ball; `COMMENTARY_LLM_BALLS=all` for every ball) ask the model first, with a 3 s timeout. The model sees only that delivery's facts. Its line is rejected, and the template used instead, if it names a player or team not in the ball, uses a number other than the ball's runs, claims a wicket or boundary that did not happen, or is not one plain line of at most 140 characters.
- **LLM budget:** each provider has a shared per-minute and per-day quota in Redis. Ask and moderation may use all of it; commentary only the unreserved 60%. Three failures in a row open a provider's circuit breaker for 30 s.
- Balls (with their commentary) and chat are kept for the **latest 3 editions**. Older editions are pruned when a new edition starts.
- Users and predictions are kept, because the leaderboard needs them.

## Players

All teams and players are fictional.
