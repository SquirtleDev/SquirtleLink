# Squirtle Link — Android (APK first)

Separate jailbreak/local PS streaming client. Phone plays own PS5 locally
(ProsperoSunshine/Moonlight-style) and joins other people's PS5-hosted
streams by 8-digit code. Hosting itself lives on the PS5 (separate worker).
iOS port follows via CONVERSION.md parity contract.

- Package `com.squirtledev.squirtlelink`, v1.0.6 (7), name "Squirtle Link"
- Build: `./build.sh` (manual aapt2 → javac → d8 → zipalign → apksigner,
  same route as SquirtleStation/android; own preserved keystore
  `squirtlelink.keystore`, password in `signing.properties` chmod 600 —
  neither is ever committed)
- Output: `~/workspace/your_files/SquirtleLink-v1.0.6-android.apk`

## v1.0.6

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
