#!/bin/bash
# Build CTWallet.apk manual, versi tampilan 1.0.1 (versionCode internal naik terus agar APK baru bisa dipasang menimpa yang lama tanpa menghapus data dompet). (aapt2 + javac + d8 + zipalign + apksigner), tanpa Android Studio/Gradle daemon.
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
  --version-code 70 --version-name 1.0.1 build-manual/res.zip
find app/src/main/java build-manual/gen -name "*.java" > build-manual/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "$AJ:libs/core.jar" -d build-manual/classes @build-manual/sources.txt
(cd build-manual/classes && zip -qr ../classes.jar .)
"$JAVA_HOME/bin/java" -Xmx1g -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 24 \
  --lib "$AJ" --output build-manual/dex build-manual/classes.jar libs/core.jar
cp build-manual/base.apk build-manual/unsigned.apk
(cd build-manual/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build-manual/unsigned.apk build-manual/aligned.apk
# Penandatanganan: TIDAK ada lagi default kunci debug untuk rilis.
# - Rilis: tetapkan CT_RELEASE_KEYSTORE ke berkas keystore rilis
#   milik pemilik proyek (di luar repo). Alias bawaan "ctwallet"
#   (CT_RELEASE_KEY_ALIAS untuk mengganti). Kata sandi diminta
#   interaktif oleh apksigner, atau lewat CT_RELEASE_KS_PASS dan
#   CT_RELEASE_KEY_PASS dari lingkungan lokal pemilik proyek;
#   jangan tulis kata sandi di script/repo/chat.
# - Tanpa keystore rilis: berhenti pada APK unsigned yang jelas
#   namanya, untuk ditandatangani pemilik proyek sendiri.
# - Debug lokal hanya bila CT_ALLOW_DEBUG_SIGNING=1 eksplisit, dan
#   hasilnya berlabel debug; APK debug tidak boleh dirilis.
if [ -n "${CT_RELEASE_KEYSTORE:-}" ]; then
  if [ ! -f "$CT_RELEASE_KEYSTORE" ]; then
    echo "GAGAL: CT_RELEASE_KEYSTORE tidak ditemukan: $CT_RELEASE_KEYSTORE" >&2
    exit 1
  fi
  SIGN_ARGS=(sign --ks "$CT_RELEASE_KEYSTORE"
    --ks-key-alias "${CT_RELEASE_KEY_ALIAS:-ctwallet}"
    --v1-signing-enabled true --v2-signing-enabled true
    --v3-signing-enabled true --out CTWallet.apk)
  if [ -n "${CT_RELEASE_KS_PASS:-}" ]; then
    SIGN_ARGS+=(--ks-pass "pass:$CT_RELEASE_KS_PASS")
  fi
  if [ -n "${CT_RELEASE_KEY_PASS:-}" ]; then
    SIGN_ARGS+=(--key-pass "pass:$CT_RELEASE_KEY_PASS")
  fi
  "$BT/apksigner" "${SIGN_ARGS[@]}" build-manual/aligned.apk
  "$BT/apksigner" verify --verbose --print-certs CTWallet.apk
  echo "BUILD OK (ditandatangani keystore rilis): CTWallet.apk"
  echo "Periksa sidik jari sertifikat di atas sama dengan catatan rilis."
  ls -lh CTWallet.apk
elif [ "${CT_ALLOW_DEBUG_SIGNING:-}" = "1" ]; then
  echo "PERINGATAN: menandatangani dengan kunci DEBUG untuk uji lokal saja." >&2
  echo "APK debug ini TIDAK boleh dirilis ke publik." >&2
  if [ ! -f debug.keystore ]; then
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore debug.keystore -storepass android \
      -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
      -dname "CN=ZQ Debug,O=ZQ,C=ID"
  fi
  "$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out CTWallet-debug.apk build-manual/aligned.apk
  "$BT/apksigner" verify CTWallet-debug.apk
  echo "BUILD OK (DEBUG, bukan rilis): CTWallet-debug.apk"
  ls -lh CTWallet-debug.apk
else
  cp build-manual/aligned.apk CTWallet-unsigned.apk
  echo "BUILD UNSIGNED: CTWallet-unsigned.apk" >&2
  echo "APK ini BELUM ditandatangani dan tidak untuk dipasang/dirilis." >&2
  echo "Untuk rilis, jalankan ulang dengan CT_RELEASE_KEYSTORE=<keystore rilis pemilik proyek>." >&2
  echo "Untuk uji lokal berkunci debug, tetapkan CT_ALLOW_DEBUG_SIGNING=1 secara eksplisit." >&2
  ls -lh CTWallet-unsigned.apk
  if [ "${CT_REQUIRE_RELEASE_SIGNING:-}" = "1" ]; then
    echo "GAGAL: CT_REQUIRE_RELEASE_SIGNING=1 tetapi keystore rilis tidak diberikan." >&2
    exit 1
  fi
fi
