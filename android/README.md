# Squirtle Link — Android (APK first)

Separate jailbreak/local PS streaming client. Phone plays own PS5 locally
(ProsperoSunshine/Moonlight-style) and joins other people's PS5-hosted
streams by 8-digit code. Hosting itself lives on the PS5 (separate worker).
iOS port follows via CONVERSION.md parity contract.

- Package `com.squirtledev.squirtlelink`, v1.0.0 (1), name "Squirtle Link"
- Build: `./build.sh` (manual aapt2 → javac → d8 → zipalign → apksigner,
  same route as SquirtleStation/android; own preserved keystore
  `squirtlelink.keystore`, password in `signing.properties` chmod 600)
- Output: `~/workspace/your_files/SquirtleLink-v1.0.0-android.apk`
- Preview: `python3 preview/render_preview.py` →
  `~/workspace/your_files/SquirtleLink-preview-v1.0.0.png`
  (host render labeled PREVIEW, not a device screenshot)

## Real vs stub (v1.0.0 scaffold)

Real: all screens/settings persisted (deep-study defaults), approved
touch controls interactive (multi-touch, pressed states, draggable
sticks, haptics), host discovery probe (HTTP serverinfo :47989 against
manual IP, honest found/not-found), join code/permission/voice state.

Stub (labeled in-app, never fake-connected): Moonlight protocol core
(pairing/session/decode/input), guest broker path, PS5 host app.
Network stats show "—" until a real session exists.

Verification: host build + APK inspect + preview render QA vs mocks.
NOT device/Chromebook-verified yet, streaming NOT proven.
