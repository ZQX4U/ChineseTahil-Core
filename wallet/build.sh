#!/bin/bash
# Build CTWallet.apk manual, versi tampilan 2.0.0 (versionCode internal naik terus agar APK baru bisa dipasang menimpa yang lama tanpa menghapus data dompet). (aapt2 + javac + d8 + zipalign + apksigner), tanpa Android Studio/Gradle daemon.
set -e
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/android/jdk-17.0.21.1+2}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="${BT:-$HOME/workspace/tools/android/sdk/build-tools/34.0.0}"
AJ="${AJ:-$HOME/workspace/tools/android/sdk/platforms/android-34/android.jar}"
rm -rf build-manual && mkdir -p build-manual/classes build-manual/dex
"$BT/aapt2" compile --dir app/src/main/res -o build-manual/res.zip
"$BT/aapt2" link -o build-manual/base.apk -I "$AJ" --manifest app/src/main/AndroidManifest.xml \
  --java build-manual/gen --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 67 --version-name 2.0.0 build-manual/res.zip
find app/src/main/java build-manual/gen -name "*.java" > build-manual/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "$AJ:libs/core.jar" -d build-manual/classes @build-manual/sources.txt
(cd build-manual/classes && zip -qr ../classes.jar .)
"$JAVA_HOME/bin/java" -Xmx1g -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 24 \
  --lib "$AJ" --output build-manual/dex build-manual/classes.jar libs/core.jar
cp build-manual/base.apk build-manual/unsigned.apk
(cd build-manual/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build-manual/unsigned.apk build-manual/aligned.apk
if [ ! -f debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore debug.keystore -storepass android \
    -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=ZQ Debug,O=ZQ,C=ID"
fi
# v1+v2+v3 signing for widest install compatibility (incl. Android 7)
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out CTWallet.apk build-manual/aligned.apk
"$BT/apksigner" verify CTWallet.apk && echo "BUILD OK: CTWallet.apk"
ls -lh CTWallet.apk
