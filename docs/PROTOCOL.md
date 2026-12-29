# Squirtle Link — Protocol & Integration Points

Two planes:

1. **Local plane (Moonlight/Sunshine protocol)** — phone ↔ own PS5 on LAN,
   and the media/input plane everywhere. Host is a ProsperoSunshine fork.
2. **Guest plane (broker signaling + direct media)** — 8-digit code
   rendezvous through the broker ([../broker/](../broker/)), then media and
   input flow directly PS5 ↔ guest (hole-punch, TURN relay fallback). The
   broker never carries media.

Platform order: Android APK client first, iOS parity later (convertible
client — same protocol both sides).

## Local: discovery & pairing (ProsperoSunshine)

Reference host on the user's LAN: PS5 at **192.168.1.143**, Sunshine HTTP
base port **47989** (i.e. `http://192.168.1.143:47989`). LAN IPs change —
discovery/manual-IP must not hardcode this; it's the known-good test target.

ProsperoSunshine ports (base movable; defaults):

| Port | Proto | Use |
|---|---|---|
| 47984 | TCP | HTTPS (paired, mutual TLS) |
| 47989 | TCP | HTTP NVHTTP discovery/pairing (`/serverinfo`, `/pair`) |
| 48010 | TCP | RTSP session setup |
| 47998 | UDP | Video RTP/FEC |
| 47999 | UDP | Control (ENet, AES-GCM) |
| 48000 | UDP | Audio RTP (Opus) |
| 47990 | TCP | Host web UI — LAN/Tailscale only, **never port-forward** |
| 47995 | TCP | Control socket — unauthenticated, localhost default, **never forward** |
| 47996 | TCP | Diagnostics while page open |
| 9021 | TCP | ELF loader — **never forward** |

### Discovery

- mDNS/Bonjour `_nvstream._tcp` browse on LAN + manual IP entry fallback
  (directed broadcast per interface; limited broadcast gets dropped on some
  networks — learned on the PSN app, same caution here).
- `GET http://<host>:47989/serverinfo` → host name, unique ID, state,
  supported codecs/HDR, pairing status. Poll with timeout; show console
  state cards (ready / streaming / needs-setup / away), rename/remove,
  saved consoles with fixed identity per console.

### Pairing (Moonlight PIN flow)

Standard GameStream/Moonlight pairing — a **4-digit PIN shown by the client,
typed on the host** (PS5 host app / web UI / control socket). This PIN is a
local approval step, *not* internet authentication (that's the broker's
8-digit code + console approve).

1. Client generates RSA keypair + self-signed cert, random salt.
2. `GET /pair?phrase=getservercert&salt=…&clientcert=…` (NVHTTP) — host
   shows/accepts the PIN the client displays; PIN + salt derive the AES key
   that decrypts the server's challenge/response exchange
   (`clientchallenge`, `serverchallengeresp`, `clientpairingsecret` phases).
3. On success both sides pin each other's certs; pairing persists on the
   host (`/data/prosperosunshine/` state), rename/unpair supported, removing
   a device ends its stream.
4. All later control goes over HTTPS 47984 with mutual TLS (pinned certs):
   `/applist`, `/launch`, `/resume`, `/cancel`, app list with cover art,
   hidden-apps and per-device profiles honoured.

Client obligations (custom client, Moonlight-compatible first): NVHTTP
discovery/pairing RSA cert + PIN AES, HTTPS mutual TLS pinned, RTSP/SDP
negotiation, UDP RTP + Reed–Solomon FEC video, Opus audio, ENet control with
AES-GCM, input/rumble/adaptive-trigger/motion/LED/HDR messages, hardware
decode (MediaCodec Android first / VideoToolbox iOS), stats. Reuse
moonlight-common-c lineage where possible — GPL-3.0, obligations in README.
Clean-room reimplementation is large and compatibility-risky; don't.

### Stream session (local)

- RTSP `DESCRIBE/SETUP/PLAY` on 48010 negotiates codec (HEVC Main 10
  default, H.264 fallback visible), resolution/fps (1080p60 stable cap;
  1440p/4K experimental gated), bitrate (50 Mbps local default — see
  [DEFAULTS.md](DEFAULTS.md)), HDR, FEC %, packet size, encryption.
- Video UDP 47998: RTP + RS FEC (adaptive, base 10% LAN), reference-frame
  invalidation / LTR recovery where encoder+decoder prove it, IDR last
  resort. No B-frames/lookahead; capture start vsync-aligned.
- Audio UDP 48000: Opus stereo 48 kHz 192 kbps, FEC/PLC. (5.1/7.1
  experimental, off default.)
- Control UDP 47999 (ENet, encrypted): input state 120 Hz +
  change-immediate, rumble, adaptive triggers (experimental on phone),
  motion, touchpad, HDR metadata messages, ping/RTT, IDR requests,
  held-input release on drop (target ≤500 ms).
- Host input side: native virtual DualSense per gamepad (touchpad+motion),
  virtual KBM, genre profiles; PS/Create gating host-first-controller by
  default, guests ignored unless opted in; spectator = no input;
  controller-passing; real-controller takeover detection.
- Multi-device: max 2 capture channels generally, further devices share;
  14.x second device joins the running stream (shared mode/bitrate);
  mismatched HDR/codec refused; unicast copy per player (upload multiplies).

## Guest: broker signaling → direct media

Flow (broker code in [../broker/](../broker/), design in its README):

1. Host starts hosting on PS5 → host payload registers with broker → broker
   returns 8-digit code (10-min expiry, single-use) + host token. TV shows
   the code (mock 06). Host holds broker WebSocket.
2. Guest enters code in app (or QR/deep link) → broker lookup (rate-limited,
   lockout, generic error) burns the code and introduces the guest to the
   host over WebSocket. Guest sees "waiting for host" — no stream yet.
3. Host approves **Allow control / Allow view only / Deny** on TV (mock 07).
   Broker forwards the decision; only then are signaling messages relayed.
4. Host and guest exchange ICE-lite candidates via broker `signal` messages
   (host-reflexive via STUN, relay via short-lived TURN credentials minted
   by the broker — secret never in apps), hole-punch, and establish the
   direct encrypted UDP path. Relayed sessions are labelled and bitrate-
   capped (12 Mbps Control / 8 Watch).
5. Media/input then run the same Moonlight-style session as local (same
   codec/FEC/input rules, WAN defaults: FEC base 30%, bitrate auto cap
   25 Mbps Control / 15 Watch), with guest permission profile applied
   host-side (spectator for View; virtual pad for Control; system buttons
   locked unless granted).
6. Host can change permission / kick / end from the TV live-session screen
   (mock 08); broker control messages mirror this to the guest. Code rotates
   on session end / New code.

Evolution note: stock GameStream's 3 UDP + 3 TCP is NAT-hostile. Guest path
targets a single-UDP multiplex (video/audio/control/input over one socket
pair) to make hole-punching reliable; local LAN keeps stock Moonlight
compatibility so existing Moonlight clients still work against the host.
Full WebRTC was rejected for the host: heavy/unproven on PS5 and abandons
Moonlight compatibility. Browser guests (later) are the exception — WebRTC,
H.264 baseline, labelled limits, native app recommended.

Advanced fallbacks (labelled, never default): UPnP (renews/removes itself;
double-NAT/CGNAT impossible), manual port-forward of stream ports only
(**never** 47990/47995/9021), experimental IPv6, Tailscale payload
(userspace forward, account friction). Encryption: optional upstream default
becomes **mandatory for WAN guests**, on for LAN.

## Integration points

| Piece | Talks to | Via |
|---|---|---|
| PS5 host app (TV UI, mocks 06–08) | Host payload (ProsperoSunshine fork) | Localhost IPC; foreground app + background payload is the proven pattern. No overlay-over-game API — toast + app/chord for join requests. |
| Host payload | Broker | HTTPS register + WebSocket introduction/signaling (host token auth). |
| Phone client — local | Host payload | Discovery + NVHTTP pairing (47989), HTTPS (47984), RTSP (48010), UDP 47998/47999/48000. |
| Phone client — guest | Broker, then host directly | HTTPS lookup + WebSocket signaling; media/input direct UDP after approve. |
| Broker | TURN provider | Mints short-lived credentials server-side once configured; STUN is public. |
| Voice/chat/reactions | App-level channel (host + guests) | Separate from game audio; **not** injected into PS5 game/party (no such path). |

## Security rules

- 8-digit code = 26.6 bits: 10-min expiry, single-use, per-IP rate limit +
  lockout, generic lookup errors, regenerate per session, broker hides PS5
  IP until code + console approval. 4-digit Moonlight PIN is local-only.
- Tokens (host/guest) are random, hashed at rest in the broker, scoped to
  one session; signaling relay only after host approval.
- Never forward 47990 (web), 47995 (control socket), 9021 (ELF loader).
- Guest defaults: Watch mode, system buttons/mic/clip/macros/KBM/launch off,
  standby privacy non-disableable, host approve every new device.
