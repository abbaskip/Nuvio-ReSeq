#!/usr/bin/env bash
set -euo pipefail
export ANDROID_SERIAL=emulator-5554
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
out=build/perf-comparison
mkdir -p "$out"
[[ "$(adb shell getprop ro.debuggable | tr -d '\r')" == 1 ]]
adb root
adb wait-for-device
[[ "$(adb shell id -u | tr -d '\r')" == 0 ]]
adb shell wm size 1920x1080
adb shell wm density 320
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell settings put global http_proxy 127.0.0.1:38793
adb shell settings put global global_http_proxy_exclusion_list 127.0.0.1,localhost
adb reverse tcp:38791 tcp:38791
adb reverse tcp:38793 tcp:38793
python3 scripts/stability_fixtures.py --channels 200 --movies 20 >"$out/fixture-server.txt" 2>&1 &
server=$!
trap 'kill "$server" || true' EXIT
curl --retry 15 --retry-delay 1 --retry-connrefused -fsS http://127.0.0.1:38791/sports > "$out/feed.json"
for side in published before integration integration before published; do
    iter=${iter:-0}; iter=$((iter+1)); here="$out/$iter-$side"
    mkdir -p "$here"
    pkg=io.github.abbaskip.nuvioreseq
    adb install "build/comparison/$side/target.apk"
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell wm dismiss-keyguard
    adb shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n "$pkg/androidx.profileinstaller.ProfileInstallReceiver" >"$here/profile.txt"
    grep -Eq 'result=(1|2)([^0-9]|$)' "$here/profile.txt"
    adb shell cmd package compile -f -m speed-profile "$pkg"
    python3 scripts/performance-fixtures/release_navigation.py --serial "$ANDROID_SERIAL" --user 0 --package "$pkg" --output "$here/results.json"
    adb uninstall "$pkg"
done
