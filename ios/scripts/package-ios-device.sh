#!/bin/bash
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
out="${1:?Usage: bash ios/scripts/package-ios-device.sh OUTPUT_DIRECTORY}"
mkdir -p "$out"
out="$(cd "$out" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

archive="$work/Replay-iOS-Device-unsigned.xcarchive"
xcodebuild -project "$root/ios/Replay.xcodeproj" -scheme Replay \
  -configuration Release -destination 'generic/platform=iOS' \
  -archivePath "$archive" -derivedDataPath "$work/build" \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY= archive
app="$archive/Products/Applications/Replay.app"
test -d "$app"
xcrun lipo -verify_arch arm64 "$app/Replay"
xcrun vtool -show-build "$app/Replay" | grep -Eq 'platform[[:space:]]+IOS[[:space:]]*$'
test ! -e "$app/embedded.mobileprovision"
test ! -e "$app/_CodeSignature"
# Keep the intermediate archive format. No signed or installable IPA is produced without provisioning.
/usr/bin/ditto -c -k --keepParent "$archive" "$out/Replay-iOS-Device-unsigned.xcarchive.zip"
