#!/bin/sh
# Build CTWallet iOS 1.0.0 di Mac: tes inti, lalu build simulator.
# Untuk iPhone asli/TestFlight, buka CTWallet.xcodeproj di Xcode,
# pilih tim pengembang pada Signing & Capabilities, lalu Run/Archive.
set -eu
cd "$(dirname "$0")/.."

if ! command -v xcodebuild >/dev/null 2>&1; then
    echo "xcodebuild tidak ditemukan. Build iOS wajib memakai Mac dengan Xcode." >&2
    exit 1
fi

echo "== Tes inti wallet (swift test) =="
swift test

echo "== Build aplikasi (simulator) =="
xcodebuild \
    -project CTWallet.xcodeproj \
    -scheme CTWallet \
    -configuration Debug \
    -destination 'generic/platform=iOS Simulator' \
    CODE_SIGNING_ALLOWED=NO \
    build

echo "Build selesai. Untuk perangkat asli, atur tim pengembang di Xcode."
