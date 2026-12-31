#!/bin/sh
# Перед сборкой в Xcode: ядро на Rust, общий код на Kotlin и карта. Запускает Xcode, переменные приходят от него.
set -eu
cd "$SRCROOT"

case "$PLATFORM_NAME" in
    iphonesimulator) target=aarch64-apple-ios-sim ;;
    *) target=aarch64-apple-ios ;;
esac
# SDKROOT от Xcode мешает собирать вспомогательные программы под сам Mac.
(
    unset SDKROOT
    cd ../../core
    IPHONEOS_DEPLOYMENT_TARGET=16.0 cargo rustc --release -p meshmap-ffi --target "$target" --crate-type staticlib
)
mkdir -p "build/core/$PLATFORM_NAME"
cp "../../core/target/$target/release/libmeshmap.a" "build/core/$PLATFORM_NAME/"

cd ..
./gradlew :map:prepareIosMap :shell:embedAndSignAppleFrameworkForXcode --console=plain
