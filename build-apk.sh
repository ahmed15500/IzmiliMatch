#!/bin/bash
# بناء يدوي بدون Gradle: aapt2 + javac + d8 + zipalign + apksigner
# التوقيع: signing/debug.keystore (غير موجود في المستودع — .gitignore)
# كلمة مرور الـkeystore من متغير البيئة IZMILIMATCH_KEY_PASS أو ملف signing/keystore.pass
# (الاثنان خارج المستودع؛ لا تكتب كلمة المرور هنا أبدًا)
set -euo pipefail
cd "$(dirname "$0")"
VERSION_CODE="${VERSION_CODE:-1}"
VERSION_NAME="${VERSION_NAME:-1.0}"
OUT="IzmiliMatch-v${VERSION_CODE}.apk"
JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/jdk17}"
ANDROID_HOME="${ANDROID_HOME:-$HOME/workspace/tools/android-sdk}"
BT="$ANDROID_HOME/build-tools/android-14"
AJAR="$ANDROID_HOME/platforms/android-34/android.jar"
export PATH="$JAVA_HOME/bin:$PATH"
chmod +x "$BT"/* 2>/dev/null || true

if [ -z "${IZMILIMATCH_KEY_PASS:-}" ] && [ -f signing/keystore.pass ]; then
  IZMILIMATCH_KEY_PASS="$(cat signing/keystore.pass)"
fi
if [ -z "${IZMILIMATCH_KEY_PASS:-}" ]; then
  echo "خطأ: عيّن IZMILIMATCH_KEY_PASS أو ضع كلمة مرور الـkeystore في signing/keystore.pass" >&2
  exit 1
fi
export IZMILIMATCH_KEY_PASS

rm -rf build && mkdir -p build/{compiled,classes,dex,gen}
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$AJAR" --manifest app/src/main/AndroidManifest.xml \
  --min-sdk-version 30 --target-sdk-version 34 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --java build/gen build/compiled/res.zip
find app/src/main/java build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 17 -target 17 -cp "$AJAR" -d build/classes @build/sources.txt
"$BT/d8" --lib "$AJAR" --min-api 30 --output build/dex $(find build/classes -name '*.class')
cd build && zip -q unsigned.apk -j dex/classes.dex && cd ..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f signing/debug.keystore ]; then
  mkdir -p signing
  keytool -genkeypair -keystore signing/debug.keystore -alias izmilimatch -keyalg RSA -keysize 2048 \
    -validity 3650 -storepass:env IZMILIMATCH_KEY_PASS -keypass:env IZMILIMATCH_KEY_PASS \
    -dname "CN=IzmiliMatch, O=Ahmed Bahrawy, C=EG" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks signing/debug.keystore \
  --ks-pass env:IZMILIMATCH_KEY_PASS --key-pass env:IZMILIMATCH_KEY_PASS \
  --out "$OUT" build/aligned.apk
"$BT/apksigner" verify --print-certs "$OUT" | head -3
ls -lh "$OUT"
