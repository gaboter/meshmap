#!/usr/bin/env bash
# Собирает файлы релиза в папку release: приложение для Android и сервер для Windows.
# Версия берётся из core/Cargo.toml, в app/android/build.gradle.kts она должна быть такой же.
set -euo pipefail
cd "$(dirname "$0")"

version=$(sed -n 's/^version = "\(.*\)"/\1/p' core/Cargo.toml | head -1)
grep -q "\"$version\"" app/android/build.gradle.kts || { echo "Версии приложения и сервера разные"; exit 1; }

# Своя папка сборки: запущенный сервер держит свой файл, поверх него не записать.
# Пути прячем, иначе в файл попадает имя пользователя.
(cd core && CARGO_ENCODED_RUSTFLAGS="--remap-path-prefix=$(cygpath -w "$HOME")=~" cargo build --release -p meshmap-server --target-dir target/publish)
(cd app && ./gradlew -q :android:assembleRelease)

mkdir -p release
cp app/android/build/outputs/apk/release/android-release.apk "release/meshmap-$version.apk"
cp core/target/publish/release/meshmap.exe "release/meshmap-$version-windows.exe"
if grep -qai "users.\{1,3\}$(basename "$HOME")" release/*"$version"*; then
    echo "В файлах осталось имя пользователя"
    exit 1
fi
ls -l release
