# Squirtle Link — Android → iOS conversion map

APK first (user direction 2026-12-29). This file is the parity contract:
the SwiftUI port must reproduce tokens, layout fractions, defaults and
honesty rules exactly. Design source: approved mocks
`~/workspace/your_files/JailbreakStream-mocks/` 01–05 (controls 03/04
approved "perfectttttt" 2026-12-29). Defaults source: deep-study Part 6
(`~/workspace/research_notes/jailbreak-streaming-deep-study-20261229/report.md`).

## Shared design tokens (MainActivity constants → LinkTheme)

| Token | Value | SwiftUI |
|---|---|---|
| BG | `#05070A` | `Color(hex: 0x05070A)` |
| CARD | `#171B21` | card background |
| CARD2 | `#20262F` | raised card / code boxes / tab pill |
| SUB | `#9AA3AE` | secondary text |
| BLUE | `#2E8CFF` | slider fill, spinner, code cursor |
| GREEN | `#22D35F` | toggles on, status dot, host pill text |
| LINE | `#2A313B` | hairlines |
| Design width | 390 dp portrait; gameplay unit = height/390 | same, use GeometryReader |
| Page margin | 22 | `.padding(.horizontal, 22)` |
| Card radius | 20–22, chips 16, pills = height/2 | same |
| Title | 40 light, subtitle 15 SUB | `.font(.system(size:40, weight:.light))` |
| Primary button | white pill, black 16–17 medium | same |
| Toggle | 54×32, green on + white knob + dark check | custom, not system Toggle |
| Slider | 5pt track, blue fill, 22pt white knob | custom |

## Screens (Android state → SwiftUI)

| Android | SwiftUI | Notes |
|---|---|---|
| `screen 0` drawConnect | `ConnectView` | Host card (gradient art + PS watermark, status overlay), Play My PS5 pill, live quality chips from settings, Join card, Hosting card, status line, Preview touch controls |
| `screen 1` drawJoin | `JoinView` | 8 code boxes + in-app keypad, request card (ready/connecting spinner), Control/View segmented pill, voice toggle, Send/Cancel |
| `screen 2` drawSettings | `SettingsView` | Sections VIDEO / CONTROLS / AUDIO & NETWORK, scrollable |
| `screen 3` drawGameplay | `GameplayView` | Landscape, approved controls, "Not connected — preview · tap PS to exit" |
| drawTabBar | custom tab bar | Connect / Join / Settings, selected pill CARD2 |
| drawHeader | header view | PS logo asset + "Squirtle Link" / "Jailbreak streaming" + gear → Settings |
| Orientation switch in showScreen | `UIWindowScene.requestGeometryUpdate` | Portrait menus, landscape gameplay |

## Settings model (Settings.java → LinkSettings ObservableObject + UserDefaults)

Same keys and defaults; every value feeds `SessionConfig`:
codec HEVC, resolution 1080p, fps 60, bitrate 50 Mbps (5–100),
HDR on, upscale on (Android FSR label → iOS "MetalFX"), sharpen RCAS 50%,
frame generation OFF, button opacity 55% (20–100), haptics on,
game audio on (Stereo), mic on, voice chat on,
host_ip `192.168.1.143`, join_code, join_control (Control default).
Network stats row shows "— · — loss" until a real session reports values.

## Streaming seams (Streaming.java → HostDiscovery/Pairing/StreamSession)

- `Streaming.probe(ip)` → `HostDiscovery.probe`: real HTTP GET
  `http://<ip>:47989/serverinfo` (Sunshine/ProsperoSunshine), parses
  hostname + PairStatus, reports found/not-found honestly. iOS twin uses
  URLSession + NWBrowser `_nvstream._tcp` mDNS; manual IP field both.
- `Pairing` / `PairingState`, `StreamSession` / `SessionState`,
  `SessionConfig`: identical types; TODO = Moonlight protocol core
  (moonlight-common-c): pairing PIN/cert, RTSP, RTP decode
  (MediaCodec ↔ VideoToolbox), Opus audio, 120 Hz input, FEC/NACK stats.
- Guest join: broker lookup + ICE to PS5 host is TODO both platforms;
  UI must keep reporting unreachable honestly until integrated.
- Never fake-connect, never fake stats, no toggle without a real effect.

## Gameplay controls geometry (fractions of w/h, approved 03/04)

- Green status dot: center (0.018w, 0.032h), r 4.
- Triggers L2/L1/R1/R2: centers x 0.078/0.201/0.799/0.922 w, y 0.095h,
  half-size (0.056w, 0.052h), pill radius = half-height.
- Share / Options: x 0.365w / 0.635w, y 0.105h, 30×48 straight vertical
  pills, label under. Share = upload glyph, Options = 3 lines.
- Touchpad: center (0.5w, 0.105h), half (0.087w, 0.062h), DualSense
  curved trapezoid (wide flat top, sides curve in, rounded bottom),
  "TOUCH PAD" label.
- D-pad: center (0.105w, 0.66h), 4 petals only — no background circle,
  no center hub. Petal offset 50, half-size 27×32 (UD) / 32×27 (LR),
  angled outer face tapering to center point, filled direction triangle.
- Sticks: L (0.238w, 0.76h), R (0.688w, 0.76h); outer ring r54 stroke
  only, thumb r35 + inner ring r29, no center dot/ticks, L3/R3 under.
  Thumb drags, clamp 26, springs back.
- Face buttons: diamond center (0.888w, 0.60h), offset 54, r39;
  △ top □ left ○ right ✕ bottom, glyphs drawn as paths (exact shapes,
  not font glyphs), stroke 3.2.
- PS logo: (0.5w, 0.865h) h38, tap = exit preview. Mute pill:
  (0.5w, 0.945h) 68×28, toggles mic setting.
- Fill alpha = opacity setting; stroke alpha = min(1, opacity+0.38);
  pressed = blue-tinted fill + haptic (gated by haptics setting).
  Multi-touch: each pointer tracked independently (iOS: DragGesture
  per control or UIKit touch tracker like Remote Play needed).

## Assets

- App icon: regular PS Remote Play icon extracted from
  `JailbreakStream-mocks/logos-v2/reference-appstore-icons.png` top-left
  tile (360px source, corners filled, upscaled). iOS: same source →
  AppIcon sizes.
- `assets/ps-logo.png`: real PS logo (from SquirtleStation resources),
  trimmed, 512px. iOS: bundle as resource.
