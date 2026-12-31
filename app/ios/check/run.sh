#!/bin/bash
# Ставит приложение в симулятор, запускает и складывает снимки и журналы в build/check.
set -euo pipefail
cd "$(dirname "$0")/.."
out=build/check
mkdir -p "$out"

phone=$(xcrun simctl list devices available -j | jq -r '[.devices[][] | select(.name | startswith("iPhone"))][0].udid')
xcrun simctl bootstatus "$phone" -b
xcrun simctl install "$phone" build/xcode/Build/Products/Debug-iphonesimulator/meshmap.app
xcrun simctl privacy "$phone" grant location app.meshmap
xcrun simctl location "$phone" set 55.75,37.62

xcrun simctl launch --stdout="$PWD/$out/stdout.txt" --stderr="$PWD/$out/stderr.txt" "$phone" app.meshmap
sleep 15
xcrun simctl io "$phone" screenshot "$out/start.png"
# Упавшего приложения в списке нет.
xcrun simctl spawn "$phone" launchctl list | grep app.meshmap || { cat "$out/stderr.txt"; exit 1; }
