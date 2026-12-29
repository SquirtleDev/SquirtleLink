# Squirtle Link Broker

Cloudflare Worker + Durable Object that does exactly one job: **introduce a
guest to a hosting PS5 by 8-digit code**. It registers codes, rate-limits
lookups, and relays WebSocket signaling/session-control messages after the
host approves on the TV.

**Media and input never pass through the broker.** The stream goes direct
PS5 ↔ guest over UDP (ICE-lite hole-punch first, TURN relay fallback). The
broker never learns or reveals the PS5's IP before code + console approval,
and signaling payloads (candidates etc.) are only relayed after approval.

Not deployed yet — no Cloudflare account wired up. Deploy steps below are
for a free Cloudflare account when ready.

## Design

- **One Durable Object** (`LinkBroker`, single named instance) serializes
  code registration, guest lookup and rate limiting, holds rooms + hashed
  tokens in DO storage, accepts hibernatable WebSockets tagged
  `host:<code>` / `guest:<code>`, and runs a 1-minute cleanup alarm.
  Personal/small scale by design; shard by code prefix if it ever grows.
- **Code:** 8 digits, crypto-random (rejection-sampled, leading zeros kept,
  shown grouped `4839 2017`), **10-minute expiry, single-use** — the first
  successful guest lookup burns it. Deny/kick/end/leave all require a fresh
  code (TV "New code" / rotate on session end).
- **Anti-brute-force:** 8 digits ≈ 26.6 bits, so lookup is rate-limited per
  IP (hashed with a salt): 5 failed lookups in 10 min → 15-min lockout,
  doubling per repeat lockout up to 120 min. Wrong / expired / used /
  host-offline all return the same `404 invalid_or_expired_code` — no oracle
  for probing which codes exist. Host registration is capped at 30/hour/IP.
  Recommended extra layer once deployed: a Cloudflare WAF rate-limiting rule
  on `POST /v1/guest/lookup`.
- **Tokens:** host and guest each get a 32-byte random token, stored only as
  a SHA-256 hash, scoped to the one session. WebSocket auth via
  `Authorization: Bearer <token>` (browser fallback:
  `Sec-WebSocket-Protocol: squirtle-link, <token>`).
- **Approval gate:** guest lookup only succeeds while the host WebSocket is
  live (client rule: open host socket *before* showing the code on TV).
  Guest then waits; host sends `approve` (view/control) or `deny` from the
  TV flow. `signal` messages are refused until approved.
- **Session control:** host `set-permission` / `kick` / `end`, guest
  `request-control` / `leave`, `ping`/`pong` heartbeat. The broker notifies;
  the host payload enforces View vs Control input gating locally.
- **Reconnect:** 60-second grace with peer notification; a reconnecting
  socket replaces the old one. Approved sessions hard-cap at 12 hours.
  Code expiry only limits *joining* — an approved session outlives it.
- **ICE servers:** STUN defaults returned on approval (configurable via
  `STUN_URLS`). TURN is the relay fallback for CGNAT/double-NAT and must use
  **short-lived credentials minted server-side** (e.g. Cloudflare Realtime
  TURN — first 1,000 GB/month free at study time, then per-GB egress;
  relayed bitrate caps 12 Mbps Control / 8 Watch, labelled "relayed").
  Static `TURN_*` env credentials are supported only as a testing stopgap:
  a leaked static credential is an open relay on your bill. Never embed a
  TURN secret in the apps.

## API

Base URL after deploy: `https://squirtle-link-broker.<your-subdomain>.workers.dev`

| Route | Who | Purpose |
|---|---|---|
| `GET /health` | anyone | `{ "ok": true }` |
| `POST /v1/host/register` | PS5 host | Body `{ consoleName?, hostName? }` → `{ code, codeFormatted, hostToken, expiresAt, wsPath }` |
| `POST /v1/guest/lookup` | guest phone | Body `{ code, displayName?, device?, requestedMode? }` → `{ sessionId, guestToken, host, wsPath }`; burns the code |
| `GET /v1/host/connect?code=…` | PS5 host | WebSocket upgrade, Bearer host token |
| `GET /v1/guest/connect?sessionId=…` | guest phone | WebSocket upgrade, Bearer guest token |

Errors: `400 bad_request` · `401 unauthorized` ·
`404 invalid_or_expired_code` (generic, see above) ·
`410 code_expired` / `session_ended` ·
`429 rate_limited` with `retryAfterSeconds` + `Retry-After` header.

WebSocket messages (JSON):

- Broker → host: `host-connected`, `guest-request`
  (`{ guest: { name, device, requestedMode } }`), `control-requested`,
  `guest-disconnected` / `guest-reconnected` / `guest-left`,
  `request-expired`, `session-ended`, `signal`, `pong`, `error`.
- Broker → guest: `waiting-for-host`, `approved` (`{ mode, iceServers }`),
  `denied`, `permission-changed`, `kicked`, `host-ended`,
  `host-disconnected` / `host-reconnected`, `request-expired`,
  `session-ended`, `signal`, `pong`, `error`.
- Host → broker: `approve { mode: "view"|"control" }`, `deny`,
  `set-permission { mode }`, `kick`, `end`, `signal { payload }`, `ping`.
- Guest → broker: `signal { payload }`, `request-control`, `leave`, `ping`.

`signal.payload` is opaque to the broker (ICE-lite candidates, fingerprints,
session params), capped at 64 KB/message and 300 messages/minute/sender,
and only relayed after approval.

Example flow:

```text
PS5  POST /v1/host/register            -> code 48392017 + hostToken
PS5  WS   /v1/host/connect?code=...    -> host-connected   (TV shows code now)
Guest POST /v1/guest/lookup {code}     -> sessionId + guestToken (code burned)
Guest WS  /v1/guest/connect?...        -> waiting-for-host
Broker -> host: guest-request {Jordan, iPhone, control}
Host TV: Allow control  -> WS approve {mode:"control"}
Broker -> both: approved {mode, iceServers}
Host <-> Guest: signal payloads via broker, then direct UDP stream
Host TV: Kick guest -> WS kick -> guest: kicked (rotate code)
```

## Deploy (free Cloudflare account)

One-time setup, in order:

1. Create a free account at <https://dash.cloudflare.com/sign-up> and verify
   the email. No domain or paid plan needed — `workers.dev` subdomain is
   enough. (Durable Objects with SQLite storage are on the Workers Free
   plan; if Cloudflare's plan terms have changed by deploy time, the deploy
   error will say so — check before paying for anything.)
2. Install Node.js (LTS) if needed, then in this folder:

   ```bash
   cd broker
   npm install
   npx wrangler login
   ```

   `wrangler login` opens the browser to authorize your Cloudflare account.
3. Set the IP-hash salt secret (any long random string):

   ```bash
   npx wrangler secret put IP_HASH_SALT
   ```
4. Deploy:

   ```bash
   npm run deploy
   ```

   Wrangler prints the live URL, e.g.
   `https://squirtle-link-broker.<your-subdomain>.workers.dev`.
5. Smoke-test it:

   ```bash
   curl https://squirtle-link-broker.<your-subdomain>.workers.dev/health
   # {"ok":true}

   curl -X POST https://squirtle-link-broker.<your-subdomain>.workers.dev/v1/host/register \
     -H 'content-type: application/json' -d '{"consoleName":"PS5"}'
   # {"code":"48392017","codeFormatted":"4839 2017","hostToken":"...", ...}
   ```
6. Put that base URL into the host payload + phone client config (broker URL
   is config, never hardcoded per-build). Add the WAF rate-limit rule on
   `POST /v1/guest/lookup` in the Cloudflare dashboard when convenient.
7. TURN (later, when internet guests are being tested): create a Cloudflare
   Realtime TURN key in the dashboard, keep its secret server-side, and add
   short-lived credential minting to `iceServers()` in `src/index.js`.
   Do not ship static TURN credentials in apps.

Local dev without an account:

```bash
cd broker
npm install
npm run check   # node --check src/index.js
npm run dev     # wrangler dev — local Worker + DO at http://localhost:8787
```

## Files

- `src/index.js` — Worker entry + `LinkBroker` Durable Object (all logic).
- `wrangler.toml` — Worker/DO config, STUN var, secret names (no values).
- `package.json` — `check` / `dev` / `deploy` / `tail` scripts.

License: GPL-3.0-only, same as the rest of Squirtle Link (see `../LICENSE`).
