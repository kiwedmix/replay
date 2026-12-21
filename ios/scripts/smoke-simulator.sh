#!/usr/bin/env bash
set -euo pipefail
app="${1:?Pass built Simulator app}"
output="${2:?Pass PNG filename}"
device="$(xcrun simctl list devices available -j | python3 -c '
import json,sys
r=json.load(sys.stdin)["devices"]
for version in sorted(r,reverse=True):
    for d in r[version]:
        if d["name"].startswith("iPhone") and d.get("isAvailable"):
            print(d["udid"])
            raise SystemExit
raise SystemExit("No iPhone Simulator is available")
')"
trap 'xcrun simctl shutdown "$device" >/dev/null 2>&1 || true' EXIT
xcrun simctl boot "$device"
xcrun simctl bootstatus "$device" -b
xcrun simctl status_bar "$device" override --time "9:41" --dataNetwork wifi --wifiMode active --wifiBars 3 --batteryState charged --batteryLevel 100 || true
# Ad-hoc signing is only for the Simulator; this product is not an iPhone distribution build.
codesign --force --sign - "$app"
xcrun simctl install "$device" "$app"
xcrun simctl launch "$device" io.github.kiwedmix.replay.ios
sleep 3
xcrun simctl io "$device" screenshot "$output"
