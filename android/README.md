# Squirtle Link — Android (APK first)

Separate jailbreak/local PS streaming client. Phone plays own PS5 locally
(ProsperoSunshine/Moonlight-style) and joins other people's PS5-hosted
streams by 8-digit code. Hosting itself lives on the PS5 (separate worker).
iOS port follows via CONVERSION.md parity contract.

- Package `com.squirtledev.squirtlelink`, v1.0.9 (10), name "Squirtle Link"
- Build: `./build.sh` (manual aapt2 → javac → d8 → zipalign → apksigner,
  same route as SquirtleStation/android; own preserved keystore
  `squirtlelink.keystore`, password in `signing.properties` chmod 600 —
  neither is ever committed)
- Output: `~/workspace/your_files/SquirtleLink-v1.0.9-android.apk`

## v1.0.9

- Host area: bottom nav is Connect / Join / Host; Settings moved to the
  real PS-app gear top-right on every main screen. Host screen has a
  real PS5 probe (Check PS5), Start Hosting, guest-code display
  (placeholder dashes — never a fake code), guest approval
  View/Control/Deny, live-session permission/kick/end, and a Host
  settings link. Hosting itself is an honest stub until the PS5 host
  payload is integrated: Start Hosting probes, then says so.
- Animations: directional PS-app tab transitions — pill/colors swap
  instantly (pill never slides), outgoing page holds then slides away
  and fades, incoming slides over from the travel direction, fades in
  and settles down; back reverses direction. Settings is PS-app
  categories (Video, Latency & Network, Controls, Audio & Voice,
  Guest & Host, App): tap pushes the category page, floating white
  circular back button pops. Long-press help pill unchanged.
- Defaults = best: highest quality with best performance, quality
  never lowered automatically (HEVC 1080p60, 50 Mbps, HDR, FSR upscale,
  RCAS 50%, debanding; performance via FEC 30% / jitter 17 ms / pacing /
  NACK / 120 Hz redundant input; frame generation off for latency).
  Auto bitrate now OFF by default with a one-time migration; Best
  Defaults preset audited against docs/DEFAULTS.md (Voice chat was
  missing from the preset and SessionConfig — fixed).
- Gameplay: 3-finger tap leaves gameplay to home (hint updated);
  PS button still goes home. Holding three controls does not exit.

## v1.0.8

- Little DualSense-style triangle arrows centered in each D-pad
  petal, pointing its direction. Nothing else changed.

## v1.0.4

- Stick max travel 20dp -> 24dp: thumb pulls further past the outer
  ring edge, input value clamps at max, whitening beyond the limit.
  D-pad center aligned level with face-button diamond, petals equal
  cardinal radius/symmetrical.

## v1.0.3

- Joysticks mirrored around the PS logo at equal distance both sides
  (stage fx 0.265 / 0.735, PS at 0.5), spaced clear of the logo;
  top-left green dot smaller/more transparent again; Share/Options
  text-only pills, no glyph icons; L3/R3 labels inside thumb centers.

## v1.0.2

- Controls tweak (user Chromebook feedback 2026-12-29): stick ring/thumb
  centers pixel-snapped concentric at rest, single thumb edge; D-pad
  shield petals lengthened radially a little; stick max travel
  17dp -> 20dp with past-limit whitening at the new limit; top-left
  green session dot smaller and more transparent.

## v1.0.1

- Real PlayStation-app assets only (extracted in SquirtleStation, copied
  verbatim into `assets/`): `ps-logo.png` 2048x1584, `icon_gear.png`,
  `icon_headset.png`, `icon_bell.png`, `tab_play.png`, `tab_search.png`
  (288x288), `tab_social.png` 1152x1152. Drawn with stepwise downscale +
  filtered bitmap + tint, no boxed backgrounds, no invented icons.
- Full grouped Settings (61 rows): Video, Latency & Network, Controls,
  Audio & Voice, Guest & Host, App — defaults from `docs/DEFAULTS.md`.
  Every value persists (SharedPreferences) and is copied into
  `SessionConfig`. Long-press any setting for a small bottom pill
  explaining it (translucent dark, no outline, auto-dismiss).
  Button remapping screen stores per-button mapping. Best-defaults
  preset + reset included. No AV1 / 120 fps capture / mic-injection
  options (PS5 cannot do them).
- Settings that apply visibly in this client now: opacity, control
  size/layout, deadzones, stick curve, haptics + intensity, theme,
  stats overlay, display fit, keep-screen-on, recording indicator.
  Stream-engine values are stored into the session config for the core
  and are not claimed as live until it lands.
- Gameplay controls: plain translucent flat style with soft feathered
  white edge (PS4 Remote Play reference), no reflections. Wedge/petal
  D-pad (no arrows), face diamond at reference spacing, smaller
  buttons, thinner Share/Options pills, touchpad shape with no label,
  smaller PS/Mute, translucent green session dot, sticks centered.
  Pulling a stick a little past its limit makes the thumb slightly
  whiter (eased, subtle). Landscape 844:390 stage letterboxes in
  portrait windows instead of squishing/overlapping.
- QA hooks (intent extras): `--ei screen N`, `--ei scroll N`,
  `--es set key=value`, `--es help <key>`, `--ef lstickx/rstickx …`.

## Real vs stub

Real: all screens/settings persisted, touch controls interactive
(multi-touch, pressed states, draggable sticks, haptics), host discovery
probe (HTTP serverinfo :47989 against manual IP, honest found/not-found),
join code/permission/voice state, remapping, help pills.

Stub (labeled in-app, never fake-connected): Moonlight protocol core
(pairing/session/decode/input), guest broker path, PS5 host app.
Network stats show "—" until a real session exists.

Verification: Chromebook-verified 2026-12-29 (install -r, every screen +
settings sections + gameplay + long-press pill + toggle/persistence/
theme/stats + discovery probe screenshots). Streaming core NOT proven.
