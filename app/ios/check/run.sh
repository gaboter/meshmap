#!/bin/bash
# Проходит по экранам в симуляторе. Снимки, журнал и отчёт складывает в build/check.
set -euo pipefail
cd "$(dirname "$0")/.."
out="$PWD/build/check"
rm -rf "$out"
mkdir -p "$out"

phone=$(xcrun simctl list devices available -j | jq -r '[.devices[][] | select(.name | startswith("iPhone"))][0].udid')
xcrun simctl bootstatus "$phone" -b
xcrun simctl spawn "$phone" defaults write -g AppleLanguages -array ru
xcrun simctl install "$phone" build/xcode/Build/Products/Debug-iphonesimulator/meshmap.app
xcrun simctl privacy "$phone" grant location app.meshmap
xcrun simctl addmedia "$phone" check/code.png
# Игрок идёт, а не стоит: iPhone присылает новое место, только когда оно меняется.
xcrun simctl location "$phone" start --speed=2 --interval=1 55.7500,37.6200 55.7520,37.6230 55.7500,37.6260 55.7520,37.6290 55.7500,37.6320

passed=0
xcodebuild test-without-building -project meshmap.xcodeproj -scheme meshmap \
    -destination "id=$phone" -derivedDataPath build/xcode -resultBundlePath "$out/walk.xcresult" \
    > "$out/walk.log" 2>&1 || passed=$?

xcrun xcresulttool export attachments --path "$out/walk.xcresult" --output-path "$out/shots" || true
rm -rf "$out/walk.xcresult"
# Журнал приложения, отчёты о падениях и жалобы системы на окна.
xcrun simctl spawn "$phone" log show --last 25m --style compact \
    --predicate 'process == "meshmap" AND (eventMessage CONTAINS[c] "attempt to present" OR eventMessage CONTAINS[c] "exception")' \
    > "$out/system.log" 2>&1 || true
data=$(xcrun simctl get_app_container "$phone" app.meshmap data)
find "$data" -name '*.jsonl' -path '*journal*' -exec cp {} "$out/" \; || true
find ~/Library/Logs/DiagnosticReports -name 'meshmap*' -exec cp {} "$out/" \; || true
grep -E "error:|Test Case|passed|failed" "$out/walk.log" | tail -40
exit "$passed"
