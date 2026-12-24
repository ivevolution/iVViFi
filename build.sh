#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ]; then
  echo "Please set ANDROID_SDK or ANDROID_HOME." >&2
  exit 1
fi

VER="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$ROOT/AndroidManifest.xml" | head -n 1)"
VER="${VER:-0.0.0}"

BT="$(find "$SDK/build-tools" -maxdepth 1 -mindepth 1 -type d | sort -V | tail -n 1)"
ANDROID_JAR="$(find "$SDK/platforms" -name android.jar | sort -V | tail -n 1)"
KEYSTORE="${KEYSTORE_PATH:-$ROOT/build/ivvifi.jks}"
KS_ALIAS="${KEYSTORE_ALIAS:-IVVIFI}"
# Local debug fallback only; override via env vars for release
KS_PASS="${KEYSTORE_PASS:-android}"

rm -rf "$ROOT/build/gen" "$ROOT/build/obj" "$ROOT/build/dex" "$ROOT/build/res_compiled"
mkdir -p "$ROOT/build/gen" "$ROOT/build/obj" "$ROOT/build/dex" "$ROOT/build/res_compiled"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -alias "$KS_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=iVViFi, OU=RF, O=iVViFi, L=Local, ST=Local, C=CN" >/dev/null 2>&1
fi

"$BT/aapt2" compile --dir "$ROOT/res" -o "$ROOT/build/res_compiled/res.zip"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest "$ROOT/AndroidManifest.xml" \
  -A "$ROOT/assets" --java "$ROOT/build/gen" \
  -o "$ROOT/build/unsigned.apk" "$ROOT/build/res_compiled/res.zip"

find "$ROOT/src" "$ROOT/build/gen" -name "*.java" > "$ROOT/build/sources.txt"
javac -g:none --release 11 -encoding UTF-8 -classpath "$ANDROID_JAR" -d "$ROOT/build/obj" @"$ROOT/build/sources.txt"

CLASS_FILES=()
while IFS= read -r cf; do
  CLASS_FILES+=("$cf")
done < <(find "$ROOT/build/obj" -name "*.class" | sort)

R8_JAR=""
if [ -f "$BT/lib/d8.jar" ] && javap -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 >/dev/null 2>&1; then
  R8_JAR="$BT/lib/d8.jar"
elif [ -d "$SDK/cmdline-tools" ]; then
  CAND="$(find "$SDK/cmdline-tools" -name "r8.jar" 2>/dev/null | head -n 1 || true)"
  if [ -n "$CAND" ] && javap -cp "$CAND" com.android.tools.r8.R8 >/dev/null 2>&1; then
    R8_JAR="$CAND"
  fi
fi

if [ -n "$R8_JAR" ] && [ -f "$ROOT/proguard-rules.pro" ] && [ "${DISABLE_R8:-0}" != "1" ]; then
  echo "DEX compiler: R8 ($R8_JAR)"
  java -cp "$R8_JAR" com.android.tools.r8.R8 \
    --release --min-api 26 --lib "$ANDROID_JAR" \
    --pg-conf "$ROOT/proguard-rules.pro" \
    --output "$ROOT/build/dex" "${CLASS_FILES[@]}"
else
  echo "DEX compiler: d8 ($BT/d8)"
  "$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" \
    --output "$ROOT/build/dex" "${CLASS_FILES[@]}"
fi

python3 - "$ROOT/build/unsigned.apk" "$ROOT/build/dex/classes.dex" << 'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a") as zf:
    zf.write(sys.argv[2], "classes.dex", compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
PY

OUT_APK="$ROOT/build/iVViFi_v${VER}.apk"
"$BT/zipalign" -p -f 4 "$ROOT/build/unsigned.apk" "$ROOT/build/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT_APK" "$ROOT/build/aligned.apk"

"$BT/apksigner" verify "$OUT_APK"
"$BT/zipalign" -c 4 "$OUT_APK"
echo "Built: $OUT_APK"
