#!/usr/bin/env bash
# Use a fresh, disposable emulator. Never reset or uninstall existing app data here.
set -euo pipefail
: "${FAMILY_DISPOSABLE_AVD:?Set FAMILY_DISPOSABLE_AVD to an isolated emulator serial}"
[[ "$FAMILY_DISPOSABLE_AVD" =~ ^emulator-[0-9]+$ ]]
device=(adb -s "$FAMILY_DISPOSABLE_AVD")
if "${device[@]}" shell pm path house.movies | grep -q package; then
    echo 'Use a fresh AVD with no Family Movies installation.' >&2
    exit 1
fi
./gradlew :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest :windowsApp:testClasses
"${device[@]}" install androidApp/build/outputs/apk/debug/androidApp-debug.apk
"${device[@]}" install androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk
./gradlew :windowsApp:test --rerun --tests '*EmulatorBridge'
