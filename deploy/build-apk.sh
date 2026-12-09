#!/usr/bin/env bash
# Build the Shield APK. --no-daemon: a lingering Gradle daemon can keep classes.dex locked on Windows.
# Also leaves a copy named after the app version (filmografo-<version>.apk): that is the file to attach to a release.
set -euo pipefail
cd "$(dirname "$0")/../client"
export JAVA_HOME="C:/Android/jdk-21.0.13.1+2" ANDROID_HOME="C:/Android/sdk"
./gradlew assembleRelease --no-daemon --console=plain -q
VERSION=$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' app/build.gradle.kts)
OUT=app/build/outputs/apk/release
cp "$OUT/app-release.apk" "$OUT/filmografo-$VERSION.apk"
ls -la "$OUT/filmografo-$VERSION.apk"
