#!/usr/bin/env bash
set -euo pipefail
device=(adb -s emulator-5554)
"${device[@]}" root
"${device[@]}" wait-for-device
"${device[@]}" shell settings put global captive_portal_mode 0
for cmd in iptables ip6tables; do
  "${device[@]}" shell "$cmd" -I OUTPUT '!' -o lo -j REJECT
  "${device[@]}" shell "$cmd" -C OUTPUT '!' -o lo -j REJECT
done

if [[ "$TEST_TRAILERS" == true ]]; then
  # The Android first-fullscreen tutorial can take focus before the test sends Back.
  "${device[@]}" shell settings put secure immersive_mode_confirmations confirmed
  "${device[@]}" install -t build/trailer-fixture/app.apk
  "${device[@]}" install -t build/trailer-fixture/test.apk
  "${device[@]}" shell am instrument -w -e class com.nuvio.tv.mobile.MobileFullscreenTrailerTest io.github.abbaskip.nuvioreseq.mobile.debug.test/androidx.test.runner.AndroidJUnitRunner | tee build/trailer-test.log
  grep -F 'OK (2 tests)' build/trailer-test.log
  "${device[@]}" shell am force-stop io.github.abbaskip.nuvioreseq.mobile.debug
fi

apk=(build/mobile-downloads/*-universal.apk)
python3 scripts/mobile_smoke.py "$SMOKE_SCOPE" --apk "${apk[0]}"
package=io.github.abbaskip.nuvioreseq.mobile
"${device[@]}" shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n "$package/androidx.profileinstaller.ProfileInstallReceiver" | grep -E 'result=(1|2)(,|$)'
"${device[@]}" shell cmd package compile -f -m speed-profile "$package" | grep Success
if [[ "$TEST_PROVIDERS" == true ]]; then
  "${device[@]}" shell pm clear "$package"
  python3 scripts/mobile_smoke.py --providers-only --apk "${apk[0]}"
fi
