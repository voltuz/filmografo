#!/usr/bin/env bash
# Build the Shield APK. --no-daemon: a lingering Gradle daemon can keep classes.dex locked on Windows.
set -euo pipefail
cd "$(dirname "$0")/../client"
export JAVA_HOME="C:/Android/jdk-21.0.13.1+2" ANDROID_HOME="C:/Android/sdk"
./gradlew assembleRelease --no-daemon --console=plain -q
ls -la app/build/outputs/apk/release/app-release.apk
