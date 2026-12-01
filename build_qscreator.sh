#!/usr/bin/env bash
set -euo pipefail

export ANDROID_HOME="$HOME/android"
export ANDROID_SDK_ROOT="$HOME/android"
GRADLE_BIN="$HOME/.gradle/wrapper/dists/gradle-8.13-bin/5xuhj0ry160q40clulazy9h7d/gradle-8.13/bin/gradle"
BUILD_DIR="/tmp/qscreator-build"

trap 'rm -rf "$BUILD_DIR"' EXIT
rm -rf "$BUILD_DIR"
cp -r /mnt/c/Adb_XiaomiPad6/Adb/Antigravity/QSApp/QSCreator "$BUILD_DIR"
cd "$BUILD_DIR"
echo "sdk.dir=$ANDROID_HOME" > local.properties

"$GRADLE_BIN" :app:assembleRelease --no-daemon

mkdir -p /mnt/c/Adb_XiaomiPad6/Adb/Antigravity/QSApp/out
cp -f "$BUILD_DIR/app/build/outputs/apk/release/app-release.apk" /mnt/c/Adb_XiaomiPad6/Adb/Antigravity/QSApp/out/QSCreator.apk
ls -lh /mnt/c/Adb_XiaomiPad6/Adb/Antigravity/QSApp/out/QSCreator.apk
unzip -l /mnt/c/Adb_XiaomiPad6/Adb/Antigravity/QSApp/out/QSCreator.apk | grep -E 'classes.*\.dex|resources\.arsc' || true
