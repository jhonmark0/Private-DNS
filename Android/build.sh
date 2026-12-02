#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-C:/atc/sdk}}"
JAVA="${JAVA_HOME:-C:/atc/jdk/jdk-17.0.21+9}"
SDK="${SDK//\\//}"
JAVA="${JAVA//\\//}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
export JAVA_HOME="$JAVA"
export PATH="$JAVA/bin:$PATH"

APP=app
OUT=build
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

"$BT/aapt2.exe" compile --dir "$APP/res" -o "$OUT/res.zip"
"$BT/aapt2.exe" link -o "$OUT/unaligned.apk" -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  --java "$OUT/gen" --min-sdk-version 24 --target-sdk-version 33 "$OUT/res.zip"

"$JAVA/bin/javac.exe" -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$ANDROID_JAR" -d "$OUT/classes" \
  $(find "$OUT/gen" "$APP/src" -name "*.java")

"$BT/d8.bat" --lib "$ANDROID_JAR" --min-api 24 --output "$OUT/dex" \
  $(find "$OUT/classes" -name "*.class")

"$JAVA/bin/jar.exe" --update --file "$OUT/unaligned.apk" -C "$OUT/dex" classes.dex
"$BT/zipalign.exe" -f -p 4 "$OUT/unaligned.apk" "$OUT/aligned.apk"

if [ ! -f keystore.jks ]; then
  "$JAVA/bin/keytool.exe" -genkeypair -keystore keystore.jks -alias privatedns \
    -keyalg RSA -keysize 2048 -validity 10000 -storepass privatedns -keypass privatedns \
    -dname "CN=Private DNS"
fi

"$BT/apksigner.bat" sign --ks keystore.jks --ks-pass pass:privatedns \
  --key-pass pass:privatedns --out "$OUT/Private DNS.apk" "$OUT/aligned.apk"

echo "APK written to $OUT/Private DNS.apk"
