# Squirtle Link

Jailbreak / local PlayStation streaming: play your own jailbroken PS5 on your
phone locally, join somebody else's stream as a guest, and host guests
**directly from the PS5 itself** — join code on the TV, approve / deny,
View / Control, settings, kick and end all on console. The phone is not a
middleman for hosting and does not need to stay open.

Name chosen 2026-12-29. Squirtle Link is a **separate app** from:

- **Squirtle Remote Play** — the PSN Remote Play app. Different protocol,
  different account model, stays separate.
- **Squirtle Station** — the PS App clone. Separate.

## What it is

1. **Play My PS5 (local)** — phone connects to your own jailbroken PS5 on the
   same network, ProsperoSunshine / Moonlight-style, with proper 2D
   PlayStation touch controls (real DualSense buttons studied from real
   references — no invented buttons, no missing buttons).
2. **Join Stream (guest)** — enter an 8-digit code (or QR / deep link), the
   host approves on their PS5 TV, and you watch or control. Stream and input
   go directly between the guest phone and the host PS5 over the internet
   (hole-punch first, relay fallback). No account needed to be a guest.
3. **Host on PS5 (all on console)** — the PS5 host app shows the code on TV,
   you approve guests and pick View-only or Control, change permission, kick,
   or end hosting, all with the controller. See
   [docs/HOST-PLAN.md](docs/HOST-PLAN.md).

Quality defaults are max/best and never silently lowered to fix lag — lag is
fixed in transport (FEC, pacing, jitter discipline, congestion control).
Exact values: [docs/DEFAULTS.md](docs/DEFAULTS.md). Protocol and integration
points: [docs/PROTOCOL.md](docs/PROTOCOL.md). Signaling broker:
[broker/](broker/).

## Honest limits (no fake toggles)

These are hard limits of a jailbroken PS5 today. They will not ship as
settings that pretend to work:

- Console must be **on, jailbroken, with the payload running**. No wake from
  rest mode, no rest-mode hosting, no PS VR streaming.
- **No AV1 encode, no 120 fps capture** (capture ceiling is 60 fps), no
  mic injection into PS5 games/parties (voice chat is app-level between host
  and guests, and is labelled that way), no lightbar readback, no temporal
  (motion-vector) upscaling of a decoded video stream, no input prediction.
- HDR works through the capture path but metadata is generic HDR10 values,
  not per-game metadata — labelled in-app.
- 1440p / 4K capture and HEVC/HDR on newer firmware (incl. 14.42) are
  experimental, firmware/title/output-gated, and opt-in until device-proven.
  On 14.x a second device shares the running stream instead of getting an
  independent capture channel. Capture can occasionally wedge and need a
  console reboot.
- Internet guests need the broker for code rendezvous plus hole-punching or a
  relay. CGNAT / double-NAT means relay, which caps bitrate and is labelled
  "relayed" in-app. Upload multiplies per unicast guest.
- Approving a guest while a game is in the foreground uses a toast + host
  app / controller chord — there is no verified overlay-over-game API, so no
  in-game overlay panel is promised.

## Status

v1.0.9 Android APK Chromebook-verified 2026-12-29 (Host tab/screen with
real PS5 probe and honest host-payload stub, PS-app directional tab and
Settings-category slide animations, Settings gear top-right with
Connect/Join/Host bottom nav, best-quality defaults with Auto bitrate
off, 3-finger tap leaves gameplay; PS button still goes home). Streaming core
(pairing/session/decode/input), guest broker and PS5 host app are
still stubs, labeled in-app. Earlier setup: repo, docs, broker scaffold. Host plan is to
fork/extend ProsperoSunshine and prove 14.42 local HEVC/HDR 1080p60 first —
see the build order in [docs/HOST-PLAN.md](docs/HOST-PLAN.md).
**Platform order (user decision 2026-12-29): Android APK first** (live
Chromebook test loop), iOS parity later — client code stays convertible
(shared protocol/defaults, platform decode/render/touch layers kept thin) so
the iOS build is a port, not a rewrite. Nothing here is device-verified yet;
verification level will be stated per build.

## Credits and license

Squirtle Link is licensed under the **GNU General Public License v3.0**
(see [LICENSE](LICENSE)).

Built on / forked from open-source work — credit where it's due:

- **[ProsperoSunshine](https://github.com/Darkatek7/ProsperoSunshine)**
  (Darkatek7) — native Sunshine fork for PS5; the host side forks/extends
  this. GPL-3.0.
- **[Sunshine](https://github.com/LizardByte/Sunshine)** (LizardByte) — the
  Moonlight-protocol host ProsperoSunshine derives from. GPL-3.0.
- **[Moonlight](https://moonlight-stream.org/)** — the client/protocol
  lineage (moonlight-common-c, moonlight-ios). GPL-3.0.

GPL obligations: because the host is a ProsperoSunshine fork and the client
speaks/links Moonlight-protocol code, distributed builds must ship under
GPL-3.0 with corresponding source available, copyright/license notices kept,
and changes marked. That is why this repo is public and GPL-3.0 from day
one. If you fork Squirtle Link, your fork is GPL-3.0 too.

Squirtle Link is an unofficial homebrew project for consoles you own. It is
not affiliated with Sony Interactive Entertainment or PlayStation. Play your
own console and your own games; guest sessions run on the host's account, so
trophies/saves earned by a guest in Control mode land on the host — the host
UI warns about this before granting control.
