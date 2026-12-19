#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
serial=${1:?Specify the Android emulator serial, e.g. emulator-5584}
case "$serial" in emulator-[0-9]*) ;; *) echo "Only emulator serials are allowed" >&2; exit 1;; esac
run_adb() { adb -s "$serial" "$@"; }
test "$(run_adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 || {
    echo "Expected an Android emulator" >&2; exit 1;
}
./gradlew :sketchpad:assembleDebug :sketchpad:assembleDebugAndroidTest \
    :reply:assembleDebug :reply:assembleDebugAndroidTest
run_suite() {
    dir=android/$1/build/outputs/apk
    run_adb install -r -t "$dir/debug/$1-debug.apk"
    run_adb install -r -t "$dir/androidTest/debug/$1-debug-androidTest.apk"
    result=$(run_adb shell am instrument -w "dev.superink.$1.test/dev.superink.$1.$2")
    printf '%s\n' "$result"
    echo "$result" | grep -q "$3"
}
run_suite sketchpad EmulatorChecks 'SuperInk emulator checks passed'
run_suite reply ReplyChecks 'Ink Reply embedding checks passed'
