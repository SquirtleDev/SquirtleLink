# Squirtle Link — Host Plan (PS5 all-on-console hosting)

Vision (user, 2026-12-29): hosting guests must be doable **all on the PS5**.
The PS5-side host app/menu hosts directly — code shown on the TV, approve /
deny, View / Control permissions, settings, kick / end on console. The guest
receives the stream directly from the PS5 over the internet and guest input
returns directly to a PS5 virtual controller. The phone is not a middleman
and does not need to stay open for hosting. The phone app is for (a) playing
your own PS5 locally and (b) joining somebody else's stream as a guest.

Squirtle Link is separate from Squirtle Remote Play (PSN) and Squirtle
Station. Name chosen 2026-12-29 (working title in the mocks was
"Squirtle Beam" — retired; mock layouts stay, only the name changes).

**Platform order (user decision 2026-12-29): Android APK first** — the phone
client is built and live-tested as an APK on the Chromebook loop first, iOS
parity later. Keep the client convertible: shared protocol, defaults and
session logic; thin platform layers for decode (MediaCodec / VideoToolbox),
render/upscale (FSR1 EASU / MetalFX spatial) and touch. iOS is a port of the
proven client, not a second design.

## Host: fork ProsperoSunshine (GPL-3.0)

The host mostly already exists. [ProsperoSunshine](https://github.com/Darkatek7/ProsperoSunshine)
is a native Sunshine fork on PS5 (GPL-3.0, public source, LLVM18 + PS5
Payload SDK) with multi-device joining, spectator / View-only, per-device
profiles, PS/menu gating, kick, controller-passing, and UPnP/Tailscale
internet options. **Fork and extend it** rather than writing a clean-room
host. GPL-3.0 obligations apply to the fork and to any distributed client
linking Moonlight-protocol code — this repo is public GPL-3.0 from day one
(see README credits).

What the fork adds on top of upstream:

1. **Short-code rendezvous** — register an 8-digit code with the broker
   ([../broker/](../broker/)), no port-forward and no Tailscale account
   required for guests.
2. **NAT traversal** — ICE-lite hole-punch PS5 ↔ guest, relay (TURN)
   fallback for CGNAT/double-NAT, single-UDP multiplex evolution to reduce
   NAT hostility vs. the stock GameStream 3 UDP + 3 TCP layout. Encryption
   mandatory on WAN.
3. **Console-native host UI** — the TV screens below, driving the existing
   profiles / spectator / kick machinery.
4. **Guest system** — queue for Control, per-guest permissions, ban list,
   turn timer, standby privacy (below).

Firmware reality: upstream is maintainer-tested on 13.00; 14.42 host start
and streaming are user-reported (v1.0.0 notes), not maintainer-verified.
HEVC/HDR/1440p/4K are experimental switches on untested firmware. On 14.x a
second device joins the running stream instead of getting an independent
capture channel (max 2 channels generally, further devices share; mismatched
HDR/codec refused; same-mode shares picture at host bitrate, unicast copy per
player so upload multiplies). Capture can wedge and need a reboot. All of
this gets device-proven on the user's 14.42 console or labelled experimental
— never marketed as stable before that.

## PS5 TV host UI spec (approved mocks 06–08)

Approved 2026-12-29 ("looks great") — keep these screens as-is apart from the
name change to Squirtle Link. Reference mocks:
`JailbreakStream-mocks/06-ps5-tv-host-home.png`,
`07-ps5-tv-guest-approval.png`, `08-ps5-tv-live-session.png`.
Style: feels like a PlayStation app — dark translucent cards over a dimmed
game/home backdrop, white primary pill button, dark secondary pills, red-tint
destructive pills, PS glyph footer hints (✕ Select · ○ Back · □/△ action),
clock top-right, app name + "Host" top-left. Controller-navigable throughout.

### 06 — Host home ("Host a stream")

- Headline "Host a stream", subcopy: "Friends join straight from this PS5.
  Your phone does not need to stay open."
- **Join code card** (left, large): label "JOIN CODE", the 8-digit code huge
  and grouped `4839 2017`, divider, green status dot + "Ready for guests ·
  Direct from PS5".
- **Session card** (right): rows label/value —
  Permission: *Ask every time* · Quality: *1080p · 60 fps* ·
  Codec: *HEVC · HDR* · Guest PS / Create: *Locked*.
- Buttons: **Start hosting** (white pill, primary) · **New code** (dark
  pill — rotating kills the old code instantly).
- Footer: ✕ Select · ○ Back · □ Copy code.
- Code rules behind this screen: 8 digits ≈ 26.6 bits, so ≤10-minute expiry,
  single-use (one guest introduction per code), rate-limited/locked-out
  lookups at the broker, regenerate per session, broker hides the PS5 IP
  until code + console approval. See [../broker/README.md](../broker/README.md).

### 07 — Guest approval

- Centered card over dimmed backdrop: guest avatar initial, "**Jordan wants
  to join**", subline "iPhone · Code 4839 2017" (device + the code they
  used, so the host can sanity-check).
- "Choose what Jordan can do" with three stacked pills:
  **Allow control** (white, primary) · **Allow view only** (dark) ·
  **Deny** (red tint).
- Footnote: "PS and Create stay locked for guests".
- Nothing streams to the guest before this decision — approval happens on
  the console before the guest sees anything. New guests default to Watch;
  Control is granted here or later. Guest system buttons (PS/Create/Options),
  mic, clip, macros, KBM and launch are all off until granted.
- Foreground-game reality: no verified overlay-over-game API exists, so a
  join request while a game is foreground arrives as a toast + open host app
  / controller chord into this screen. Do not promise an in-game overlay
  panel.

### 08 — Live session

- Headline "Live session", green dot + "Jordan is controlling · 24:18"
  (who + mode + elapsed; no hard session cap).
- Left: live preview tile of what's being streamed with a stats strip under
  it — `1080p60 · HEVC · 34.8 Mbps · 18 ms` (resolution/fps, codec, active
  bitrate, latency; honest active values, incl. "relayed" when on TURN).
- Right **Host controls** card: Permission: *Control* · Quality: *1080p ·
  60 fps* · Voice chat: *On* · Queue: *1 waiting*, then **Kick guest**
  (red-tint pill).
- Buttons: **End hosting** (red tint) · **Change permission** (dark —
  View ↔ Control live, without dropping the guest).
- Footer: ✕ Select · ○ Back · △ New code.
- Kick ends that guest only; End hosting ends everyone and rotates the code.
  Persistent ban (device ID), kick-all panic, idle kick and turn timer sit
  behind Host controls / session settings (defaults in
  [DEFAULTS.md](DEFAULTS.md)).

### Host rules the UI enforces

- **Standby privacy (non-disableable for guests):** guests never see the PS5
  home screen, menus or settings. Host leaves the game → guests get a
  standby image. Approved-apps gating on top.
- **Host override:** the host's real controller always wins; real-pad
  takeover is detected (upstream feature) and cuts guest input.
- **Warn before Control:** guest play lands on the host's account —
  trophies/saves are the host's. The approval flow says so.
- **Queue:** 1 controlling + waiting queue for Control with request button,
  optional host-set turn timer (5/10/15 min), idle warn/skip. Watch guests
  are separate from the Control queue.
- **Per-guest permissions** with has / active / trying-without-permission
  state: controller, touchpad, system buttons, mic, chat, clip, macros,
  KBM, launch. Controller slot order shown and reorderable; per-guest
  latency shown.
- **Trusted devices:** optional auto-approve list, **off by default**, empty
  at first, forget-all available. Default is ask every time (mock 06).
- **Autoload off by default** (manual start; opt-in only — autoload has a
  crash history on the user's console).

## Broker design (summary)

Full design + code: [../broker/](../broker/) (Cloudflare Worker + Durable
Object, not deployed yet — deploy steps in its README).

- PS5 host registers → broker mints the 8-digit code (10-min, single-use)
  and a host token; host holds a WebSocket to the broker.
- Guest looks up the code (rate-limited, lockout on brute force, generic
  error so there's no oracle for valid codes) → code is burned, broker
  introduces guest to host over WebSocket.
- Host approves View/Control or denies **on the TV**; only then does the
  broker relay signaling (ICE candidates etc.) between host and guest.
- Media/input never pass through the broker: direct hole-punched UDP
  PS5 ↔ guest, TURN relay only as fallback. Broker also mints short-lived
  TURN credentials (secret never embedded in apps) once a TURN provider is
  configured.
- Broker hides the PS5's IP until code + console approval.

## Build order

1. **Fork ProsperoSunshine; prove 14.42 local first** — HEVC/HDR 1080p60,
   virtual DualSense pad, rumble on the user's console; measure
   encode/decode/frame age. Label anything unproven experimental.
2. **Phone client local play — Android APK first** (Chromebook live loop):
   MediaCodec decode, FSR1 EASU + RCAS, real 2D DualSense touch controls +
   editor, stats/session report. Client structured for iOS conversion
   (VideoToolbox / MetalFX spatial) with iOS parity after Android proves out.
3. **PS5 host app TV UI** (mocks 06–08) + approve / View-Control / kick over
   the existing profiles/spectator machinery.
4. **Broker guest path** — code + ICE-lite/TURN, queue/permissions/ban, app
   voice/chat/reactions.
5. **WAN tuning + extras** — adaptive FEC/ABR tuning, browser guest
   (H.264 baseline, labelled limits), iOS parity build, per-game layout
   packs.

Test before shipping at every step and state the verification level
(host/simulator vs. real console/phone) — no "fixed" claims from a build log.

## Honest limits

Must appear in product copy; none of these ship as fake toggles:

- **No wake / no rest-mode hosting.** Console must be on, jailbroken, payload
  running. Moonlight-style hosts cannot wake a PS5; rest mode may hang or be
  unreachable. No PS VR streaming.
- **No AV1 encode** (Avcap2 does H.264/HEVC only), **no 120 fps capture**
  (30/60 only), no 4:4:4 promise.
- **No mic injection** into PS5 games/parties — no verified path. Voice is
  app-level host↔guest chat, labelled as such.
- **No lightbar readback**; haptic waveform fidelity is rough/one-channel
  host-side. Adaptive triggers are proven only on the Moonlight-PC +
  DualSense path — experimental on phone until the chain is device-proven,
  with a stiff-trigger failsafe release.
- HDR metadata is generic HDR10 values, not per-game. 5.1/7.1 audio is
  experimental with guessed channel order (needs HDMI LPCM config).
  1440p/4K capture is experimental and refused by some titles / 1080p apps /
  120 Hz output.
- 14.42 streaming is user-reported, not maintainer-verified; second device
  shares the stream on 14.x; capture wedge may need reboot; game start/quit
  pauses A/V ~2 s.
- Internet guests need broker + hole-punch/relay; CGNAT relay caps bitrate
  and costs egress; upload multiplies per unicast guest.
- Overlay approval over a running game is unproven — toast + host app/chord
  is the honest flow.
- GPL-3.0 obligations on fork + client (see README).
