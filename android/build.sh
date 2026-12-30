#!/usr/bin/env bash
# Squirtle Link Android build (manual, no Gradle — same route as Station):
# aapt2 -> javac -> d8 -> zipalign -> apksigner
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/workspace/tools/jdk-17"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$HOME/workspace/tools/android-sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
OUT="$HOME/workspace/your_files/SquirtleLink-v1.0.12-android.apk"
WORK=build/work
rm -rf "$WORK"; mkdir -p "$WORK/classes" "$WORK/gen"

# Preserved Squirtle Link signing key (created once, never regenerated).
# Password lives in signing.properties (chmod 600), never printed.
if [ ! -f squirtlelink.keystore ]; then
  PW=$(head -c 24 /dev/urandom | base64 | tr -d '/+=' | head -c 24)
  printf 'storePassword=%s\nkeyAlias=squirtlelink\nkeyPassword=%s\n' "$PW" "$PW" > signing.properties
  chmod 600 signing.properties
  keytool -genkeypair -keystore squirtlelink.keystore -alias squirtlelink \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$PW" -keypass "$PW" \
    -dname "CN=Squirtle Link, O=SquirtleDev" >/dev/null 2>&1
  echo "created squirtlelink.keystore (preserved for future updates)"
fi
PW=$(grep '^storePassword=' signing.properties | cut -d= -f2)

"$BT/aapt2" compile --dir res -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml --java "$WORK/gen" -A assets "$WORK/res.zip"
javac -encoding UTF-8 -source 17 -target 17 -cp "$ANDROID_JAR" -d "$WORK/classes" \
  "$WORK/gen/com/squirtledev/squirtlelink/R.java" \
  src/com/squirtledev/squirtlelink/MainActivity.java \
  src/com/squirtledev/squirtlelink/Settings.java \
  src/com/squirtledev/squirtlelink/Streaming.java
"$BT/d8" --lib "$ANDROID_JAR" --output "$WORK" $(find "$WORK/classes" -name '*.class')
cd "$WORK" && zip -q unsigned.apk classes.dex && cd - >/dev/null
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
"$BT/apksigner" sign --ks squirtlelink.keystore --ks-pass "pass:$PW" \
  --ks-key-alias squirtlelink --key-pass "pass:$PW" --out "$OUT" "$WORK/aligned.apk"
"$BT/apksigner" verify "$OUT"
rm -f "$OUT.idsig"
ls -l "$OUT"; sha256sum "$OUT"
