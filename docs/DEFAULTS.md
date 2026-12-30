# Squirtle Link — Best Defaults (exact values)

Source: jailbreak-streaming deep study, 2026-12-29 (41 systems studied).
These are the shipping defaults. Changing one needs a measured reason, not a
vibe.

**Rule: defaults are highest quality with best performance, and quality is
never lowered for performance.** Performance comes from latency/FEC/pacing/
input transport. Auto bitrate is OFF by default; if the user turns it on it
respects their floor/cap and shows active values live. Values marked *device-prove* must be measured on the
user's hardware (PS5 14.42; Android/Chromebook first, iPhone 14 for iOS
parity) before being called final. Every setting must actually work — no
fake toggles — and mutual exclusions (HDR / framegen / upscale) are explained
in-app with the active value shown.

Presets (Competitive / Balanced / Cinematic + Custom) disclose exact values
and never hide numbers; defaults below are Cinematic-quality local /
Balanced WAN guest.

## Video

| Setting | Default | Reasoning |
|---|---|---|
| Codec local owner | HEVC Main 10 | Best quality/bitrate PS5 encoder; H.264 fallback only decode failure, visible. |
| Codec WAN guest | HEVC Main 10; browser H.264 | Guest phone decode proven; browser baseline (HEVC inconsistent in browsers). |
| Resolution local | Native follow PS5 output, cap 1080p60 stable | 1440p/4K experimental fw/title-gated, opt-in labelled. |
| Resolution WAN Control guest | 1080p | Max stable; 720p only user pick or relay cap labelled. |
| Resolution Watch guest | 1080p | Same stream; per-viewer lower only viewer choice/host cap. |
| FPS | 60 | Capture ceiling. 30 only user pick. |
| Bitrate local owner | 50 Mbps HEVC | ProsperoSunshine non-13.00 cap; >50 noise/test only. |
| Bitrate WAN Control | Max quality (50 Mbps setting); Auto bitrate OFF by default, opt-in cap 25 / floor 12 Mbps | Quality never lowered automatically (user rule 2026-12-29); performance via FEC/pacing/input. Auto only if user enables it, never below floor without warning. |
| Bitrate WAN Watch | Max quality; Auto OFF by default (opt-in cap 15 Mbps) | Same no-auto-lowering rule. |
| Bitrate relayed (TURN) | Label relayed; cap 12 Mbps Control / 8 Watch only when Auto is user-enabled | Relay limits are shown, never silently applied. |
| HDR | ON if game+console+phone chain HDR, generic-metadata label | Best picture; SDR games untouched. Off only user. |
| Colour | Rec.2020 HDR / Rec.709 SDR, 10-bit pipe | 10-bit even SDR where encoder allows; label actual. |
| Upscaler | MetalFX spatial iOS / FSR1 EASU Android ON when stream < display | Spatial only (temporal needs motion vectors/depth decoded video lacks); GPU ms shown *device-prove*. |
| Sharpen RCAS | 50% | FSR pattern; slider 0–100. |
| Debanding | ON | Cheap, fixes stream banding. |
| Frame generation | OFF Control; OFF Watch (opt-in 30→60) | Interpolation holds a frame (+16.7 ms measured at 60 base). Watch label added ms live. Never market generated fps as responsiveness. |
| Display mode | Fit (letterbox), pan/zoom available | Never stretch default; Fill/Stretch user pick. |
| Frame pacing | Lowest Latency | Smooth option available. |
| V-Sync client | ON matched refresh / direct mapping | Tearing vs latency measured *device-prove*; expose toggle. |

## Network / latency

| Setting | Default | Reasoning |
|---|---|---|
| FEC local LAN | Adaptive, base 10%, range 0–20% | Clean LAN waste low; escalate on loss. |
| FEC WAN Control | Adaptive, base 30%, range 20–40% | 40% FEC measured much fewer lost frames under random loss vs 20%; overhead shown. |
| FEC Watch | Adaptive base 20% | Watch tolerates retransmit/smooth buffer. |
| Jitter buffer Control | Adaptive 0–1 frame, max 16.7 ms @60 | Drop late frames, no queue. |
| Jitter Watch | 33 ms; Smooth Watch opt-in 100 ms | Sync chat; smooth only if fewer stalls measured. |
| NACK | ON deadline-only | Retransmit useless after frame deadline = waste. |
| RFI/LTR | ON where encoder+decoder prove; IDR last | Fewer keyframe spikes. Experimental label on 14.42. |
| Pacing | ON, burst ≤16 KB groups | No frame dump onto the wire. |
| Congestion | Delay-based BBR/GCC-style, bitrate steps ±10% max 2/s *device-prove* | Avoid queueing; safe encoder bitrate-change rate unknown on 14.42. |
| Encryption | Mandatory WAN, ON LAN | LAN cost negligible. |
| Input rate | 120 Hz state, change-immediate, x2 redundant WAN | Priority queue over video. |
| Input heartbeat / release | 60 Hz heartbeat; release held ≤500 ms hard drop target | Beat upstream ~2 s release; *device-prove*. |
| QoS marking | ON best-effort | Label router-dependent. |
| Reconnect | Auto 3 tries backoff 0.5/1/2 s, then verdict+fix | No infinite spinner. |

## Controls

| Setting | Default | Reasoning |
|---|---|---|
| Layout | Real 2D DualSense full, all buttons | Actual PlayStation buttons studied from real references; no missing buttons, no invented glyphs. |
| Opacity global | 55%, per-element editable | Gameplay stays visible. |
| Left stick | Floating; right stick fixed | Both editable in the layout editor. |
| Deadzone | 8% sticks, 5% triggers | Drift-safe start; calibration wizard. |
| Stick curve | Linear, sensitivity 1.00 | No hidden acceleration. |
| Touchpad | Dedicated pad + double-tap click; fullscreen swipe optional | Portal-style zones. |
| Double-tap L3/R3 | ON | Portal pattern. |
| Gyro | OFF; preset ADS-hold offered | Sens 1.00, invert off. |
| Macros/turbo | OFF; guest macros forbidden until host allows | Abuse control. |
| Haptics phone | ON intensity 70% | Fallback rumble; pad rumble 100%. |
| Auto-hide controls | ON when physical pad active; tap-show | Clean screen with a real controller. |
| Per-game profile | Auto-load title ID, generic fallback | Curated layout + fallback. |

## Audio / voice / guest / host

| Setting | Default | Reasoning |
|---|---|---|
| Game audio | Opus stereo 48 kHz 192 kbps, FEC/PLC on | Quality headroom; 5.1/7.1 experimental off (channel order guessed, HDMI LPCM required). |
| A/V sync offset | 0 ms, slider ±200 ms | Sync control. |
| Voice join | Muted, push-to-talk | Open-mic opt-in. |
| Voice codec | Opus 64 kbps FEC, echo-cancel+NS on | App voice host↔guests, **not game mic** — labelled (no mic injection exists). |
| Chat overlay | ON fade 5 s, slow-mode off, filter host option | Host moderation. |
| New guest mode | Watch | Control granted by host, never assumed. |
| Guest system buttons/mic/clip/macros/KBM/launch | OFF until granted | Controller-only default, extended. |
| Host approve | ON every new device; trusted auto-approve OFF | Ask every time (mock 06). |
| Code expiry | 10 min, single-use, rotate on session end | 8 digits ≈ 26.6 bits — short expiry + rate limit is the security. |
| Queue | ON; turn timer OFF (host 5/10/15); idle warn 60 s skip 120 s | No 1-hour cap. |
| Idle kick Watch | 10 min, host editable/off | — |
| Standby privacy | ON non-disableable guests | Never leak home/menus/settings to guests. |
| Viewer reactions/ping | ON Watch, host disable | Share Screen-style. |
| Clip ring | 30 s host ON, guests OFF until granted; extend 60 s | Save encoded stream, no re-encode where possible. |
| Stats overlay | OFF gameplay, one-tap; session report always recorded local | Clean screen, honest data retained. |
| Presence/ON AIR | ON, raw code never shown | Join carries the code, never displays it publicly. |
| Autoload host | OFF manual start; opt-in | Autoload crash history on user's console. |
| Trusted devices | Empty; forget-all available | — |
