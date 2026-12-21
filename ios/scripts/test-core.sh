#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
compiler="${SWIFTC:-swiftc}"
"$compiler" -module-cache-path "$temp/cache" -swift-version 5 Replay/ReplayData.swift scripts/ReplayDataTests.swift -o "$temp/data"
"$temp/data"
"$compiler" -module-cache-path "$temp/cache" -swift-version 5 Replay/ReplayData.swift Replay/ModelClient.swift scripts/ModelClientTests.swift -o "$temp/models"
"$temp/models"
