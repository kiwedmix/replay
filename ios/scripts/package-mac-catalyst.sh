#!/bin/bash
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
out="${1:?Usage: bash ios/scripts/package-mac-catalyst.sh OUTPUT_DIRECTORY}"
mkdir -p "$out"
out="$(cd "$out" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

xcodebuild -project "$root/ios/Replay.xcodeproj" -scheme Replay \
  -configuration Release -destination 'generic/platform=macOS,variant=Mac Catalyst' \
  -derivedDataPath "$work/build" ARCHS='arm64 x86_64' ONLY_ACTIVE_ARCH=NO \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY= build

built="$work/build/Build/Products/Release-maccatalyst/Replay.app"
test -d "$built"
exe="$built/Contents/MacOS/Replay"
xcrun lipo -verify_arch arm64 x86_64 "$exe"
xcrun vtool -arch arm64 -show-build "$exe" | grep -Eq 'platform[[:space:]]+MACCATALYST'
xcrun vtool -arch x86_64 -show-build "$exe" | grep -Eq 'platform[[:space:]]+MACCATALYST'

mkdir "$work/image"
app="$work/image/Replay.app"
/usr/bin/ditto "$built" "$app"
# A local test signature only: no Apple certificate, identity or secret is used.
/usr/bin/codesign --force --sign - \
  --entitlements "$root/ios/Replay/Replay-Catalyst.entitlements" "$app"
/usr/bin/codesign --verify --deep --strict --verbose=2 "$app"
ln -s /Applications "$work/image/Applications"
hdiutil create -quiet -volname 'Replay' -fs HFS+ -srcfolder "$work/image" -format UDZO \
  "$work/Replay-macOS-Catalyst-universal.dmg"
hdiutil verify "$work/Replay-macOS-Catalyst-universal.dmg"
mv "$work/Replay-macOS-Catalyst-universal.dmg" "$out/"
