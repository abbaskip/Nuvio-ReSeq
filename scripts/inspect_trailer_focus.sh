#!/usr/bin/env bash
set -euo pipefail
d=(adb -s emulator-5554)
"${d[@]}" root
"${d[@]}" wait-for-device
"${d[@]}" shell settings put global captive_portal_mode 0
for cmd in iptables ip6tables; do
  "${d[@]}" shell "$cmd" -I OUTPUT '!' -o lo -j REJECT
done
"${d[@]}" install -t build/trailer-fixture/app.apk
"${d[@]}" install -t build/trailer-fixture/test.apk
run_tests() {
  "${d[@]}" logcat -c
  "${d[@]}" shell am instrument -w -e class com.nuvio.tv.mobile.MobileFullscreenTrailerTest io.github.abbaskip.nuvioreseq.mobile.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "build/result-$1.log" &
  runner=$!
  while kill -0 "$runner" 2>/dev/null; do
    "${d[@]}" shell dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp|mObscuringWindow|ImmersiveModeConfirmation|immersive\.cling|NotificationShade' | sort -u | head -n 12 || true
    sleep 1
  done
  wait "$runner"
  "${d[@]}" logcat -d -v time -s 'WindowManager:I' 'InputDispatcher:I' 'WindowOnBackDispatcher:V' 'BackNavigationController:V' 'ActivityTaskManager:I' | grep -Ei 'immersive|focus|back|finishing|permission' | tail -n 65 || true
}
run_tests clean
printf 'System immersive education acknowledgement before adjustment: '
"${d[@]}" shell settings get secure immersive_mode_confirmations
"${d[@]}" shell settings put secure immersive_mode_confirmations confirmed
run_tests acknowledged
