#!/usr/bin/env bash
set -euo pipefail

SDK=/opt/android-sdk
BUILD_TOOLS=$SDK/build-tools/35.0.0
PLATFORM=$SDK/platforms/android-35/android.jar

AAPT2=$BUILD_TOOLS/aapt2
D8=$BUILD_TOOLS/d8
ZIPALIGN=$BUILD_TOOLS/zipalign
APKSIGNER=$BUILD_TOOLS/apksigner

OUT=build
rm -rf "$OUT"
mkdir -p "$OUT/compiled_res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "1) Compiling resources..."
"$AAPT2" compile --dir res -o "$OUT/compiled_res"

echo "2) Linking resources and generating R.java..."
"$AAPT2" link \
  -I "$PLATFORM" \
  --manifest AndroidManifest.xml \
  --java "$OUT/gen" \
  -o "$OUT/unsigned.apk" \
  "$OUT"/compiled_res/*.flat

echo "3) Compiling Java sources..."
javac \
  --release 8 \
  -classpath "$PLATFORM" \
  -d "$OUT/classes" \
  $(find src "$OUT/gen" -name "*.java")

echo "4) Converting bytecode to DEX..."
"$D8" \
  --min-api 21 \
  --lib "$PLATFORM" \
  --output "$OUT/dex" \
  $(find "$OUT/classes" -name "*.class")

echo "5) Packaging classes.dex into APK..."
cp "$OUT/unsigned.apk" "$OUT/with_dex.apk"
(cd "$OUT/dex" && zip -q -u "../with_dex.apk" classes.dex)

echo "6) Zipaligning..."
"$ZIPALIGN" -f 4 "$OUT/with_dex.apk" "$OUT/aligned.apk"

KEYSTORE="$OUT/release.jks"
if [ ! -f "$KEYSTORE" ]; then
  echo "7) Generating signing keystore..."
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -alias litepdf \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -storepass litepdf123 \
    -keypass litepdf123 \
    -dname "CN=LitePDF, O=LitePDF, C=EG" \
    >/dev/null 2>&1
fi

echo "8) Signing APK..."
"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias litepdf \
  --ks-pass pass:litepdf123 \
  --key-pass pass:litepdf123 \
  --out "$OUT/LitePDF-v1.0.0.apk" \
  "$OUT/aligned.apk"

echo "9) Verifying APK..."
"$APKSIGNER" verify --verbose "$OUT/LitePDF-v1.0.0.apk"
ls -lh "$OUT/LitePDF-v1.0.0.apk"
