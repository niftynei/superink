#!/bin/sh
# Build and launch an interactive demo in a dedicated Android emulator.
set -eu
cd "$(dirname "$0")/.."
if [ -d .local/sdk ] && [ -d .local/avd ]; then
    export ANDROID_HOME="$PWD/.local/sdk" ANDROID_USER_HOME="$PWD/.local/android-user"
    export ANDROID_AVD_HOME="$PWD/.local/avd"
fi
sdk=${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}
export PATH="$sdk/platform-tools:$sdk/emulator:$PATH"
avd=${SUPERINK_AVD:-SuperInk30}
export ANDROID_ADB_SERVER_PORT=5099
serial=emulator-5584
run_adb() { adb -s "$serial" "$@"; }

demo=sketchpad
window=
for arg in "$@"; do
    case "$arg" in
        --headless) window=-no-window ;;
        --reply)    demo=reply ;;
        *)          echo "Usage: tools/demo-emulator.sh [--reply] [--headless]" >&2; exit 2 ;;
    esac
done
set --
if [ -n "$window" ]; then set -- "$window"; fi
emulator -list-avds | grep -Fxq "$avd" || {
    echo "Create a tablet AVD and set SUPERINK_AVD to its name." >&2
    exit 1
}
./gradlew ":${demo}:assembleDebug"
mkdir -p build
adb start-server
if run_adb get-state >/dev/null 2>&1; then
    echo "Port 5584 is in use. Close the previous emulator first." >&2
    exit 1
fi
emulator -avd "$avd" -port 5584 -no-audio -no-boot-anim -no-snapshot -no-metrics \
    -gpu swiftshader "$@" >build/demo-emulator.log 2>&1 &
pid=$!
stop_demo() {
    if kill -0 "$pid" 2>/dev/null; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" || true
    fi
}
trap stop_demo EXIT
trap 'exit 130' INT TERM
echo "Starting $avd. Emulator output is in build/demo-emulator.log"
attempt=0
until [ "$(run_adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
    attempt=$((attempt+1))
    if [ "$attempt" -ge 120 ] || ! kill -0 "$pid" 2>/dev/null; then
        tail -20 build/demo-emulator.log >&2
        exit 1
    fi
    sleep 1
done
test "$(run_adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
run_adb install -r "android/$demo/build/outputs/apk/debug/$demo-debug.apk"
if [ "$demo" = reply ]; then
    run_adb shell am start -W -n dev.superink.reply/.ReplyActivity
    echo 'Draw with the mouse and choose Preview reply.'
else
    run_adb shell am start -W -n dev.superink.sketchpad/.SketchpadActivity
    echo 'Tap Stylus only to draw with the mouse.'
fi
echo 'Close the emulator window or press Ctrl+C to stop.'
wait "$pid"
