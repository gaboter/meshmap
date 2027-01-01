#!/usr/bin/env bash
# Собирает файлы релиза в папку release: приложения для Android и iPhone и сервер для Windows.
# Версия берётся из core/Cargo.toml, в app/android/build.gradle.kts и app/ios/project.yml она должна быть такой же.
# iPhone собирает GitHub, поэтому коммит сначала отправляют туда и ждут, пока проверки пройдут.
set -euo pipefail
cd "$(dirname "$0")"

version=$(sed -n 's/^version = "\(.*\)"/\1/p' core/Cargo.toml | head -1)
grep -q "\"$version\"" app/android/build.gradle.kts && grep -q "MARKETING_VERSION: \"$version\"" app/ios/project.yml || { echo "Версии приложения и сервера разные"; exit 1; }

run=$(gh run list --workflow ios.yml --commit "$(git rev-parse HEAD)" --status success --limit 1 --json databaseId --jq '.[].databaseId')
[ -n "$run" ] || { echo "GitHub ещё не собрал этот коммит для iPhone"; exit 1; }

# Своя папка сборки: запущенный сервер держит свой файл, поверх него не записать.
# Пути прячем, иначе в файл попадает имя пользователя.
(cd core && CARGO_ENCODED_RUSTFLAGS="--remap-path-prefix=$(cygpath -w "$HOME")=~" cargo build --release -p meshmap-server --target-dir target/publish)
(cd app && ./gradlew -q :android:assembleRelease)

mkdir -p release
cp app/android/build/outputs/apk/release/android-release.apk "release/meshmap-$version.apk"
cp core/target/publish/release/meshmap.exe "release/meshmap-$version-windows.exe"
fresh=$(mktemp -d)
gh run download "$run" -n meshmap-ipa -D "$fresh"
mv "$fresh/meshmap.ipa" "release/meshmap-$version.ipa"
rmdir "$fresh"
if grep -qai "users.\{1,3\}$(basename "$HOME")" release/*"$version"*; then
    echo "В файлах осталось имя пользователя"
    exit 1
fi
ls -l release
