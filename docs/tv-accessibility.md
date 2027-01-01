# ReSeq TV navigation

Use the **Android Settings** shortcut at the top of the Settings menu to open the TV’s own settings. This shortcut works without Accessibility.

For Google TV smart-home controls, choose **Google Home** in Apps or under **Settings → Launcher**. Choose the Google Home tile in the dashboard that opens. The panel depends on the TV, Google account and connected home. See [Google’s Home panel setup](https://support.google.com/chromecast/answer/15158065).

## Set up Home

In **Settings → Launcher**, turn on **Use ReSeq as TV launcher**. Approve the Android Home request if offered. ReSeq checks where the TV actually sends Home. If the TV still opens its built-in launcher, choose **Use Home override** to set up ReSeq TV navigation. The built-in launcher stays installed.

If Android turns the service off, open ReSeq from the apps list and go to the owner profile’s Home screen. Choose **Open Accessibility** in the **Restore ReSeq Home** prompt and enable **ReSeq TV navigation**. If the switch is blocked, **More options** opens the setup guide. If you dismissed the prompt, go to **Settings → Launcher → ReSeq TV navigation**.

### Restart ReSeq

Choose **Settings → Launcher → Restart ReSeq** or **Settings → About → Restart ReSeq** on TV. On mobile, go to **Settings → About and credits → About → Restart ReSeq**. Confirm to reopen the start screen. This closes the current screens and may discard unsaved changes. It preserves saved settings and accounts and keeps the app process and Android services running.

On return, ReSeq refreshes the Home button override when TV navigation is connected. If Android still lists the service as enabled, ReSeq allows ten seconds for it to reconnect before offering help. If Force Stop removed the permission, the owner’s Home screen offers help immediately.

### Reopening ReSeq during TV maintenance

On some Google TVs, Android gives the stock launcher priority even when ReSeq holds the Home role. A force-stop can remove ReSeq TV navigation from the enabled accessibility services. This includes the `-S` flag on `adb shell am start`.

To recreate the ReSeq screen while leaving its services running, use `python scripts/deploy_tv.py --serial SERIAL --relaunch` with ReSeq in front and playback stopped. This clears the current TV task and reopens the selected ReSeq icon. It leaves the process running. After a relaunch or signed upgrade, the helper checks that previously enabled ReSeq TV navigation is still enabled and running. It leaves accessibility permissions unchanged.

## TV notifications

The launcher bell needs Android notification access for **ReSeq Now Playing**. ReSeq offers a shortcut when you set Home. You can also open **Settings → Launcher → Notification access**. The drawer shows current TV notifications across ReSeq profiles. Press Back to close it. Notification text stays on the TV.

On the owner profile, the TV and mobile ADB setup buttons also request this permission when setting up Home or when launcher mode is already on. If the TV blocks the grant, open the bell and finish in Android settings. Turning off launcher mode hides the bell. Revoke notification access separately if you no longer use Now Playing.

## Turn on TV navigation

1. In ReSeq open **Settings → Launcher** and open the navigation setup. Choose **Open Accessibility**.
2. Select **ReSeq TV navigation** and confirm. Return to ReSeq to check the connection.
3. Leave Home override off to keep the normal Home button. Phone navigation and Home override are separate choices. ReSeq can send navigation actions and can filter keys when Home override is enabled. It cannot retrieve the contents of the screen.

If the switch immediately turns off, open ReSeq’s App info in the TV’s system settings. If offered, choose **More → Allow restricted settings** for a release you trust, then retry Accessibility. See [Android’s guidance about restricted settings](https://support.google.com/android/answer/12623953). Ask the administrator for help on a managed device.

## Set up navigation on the TV

Open **ReSeq → Settings → Launcher → ReSeq TV navigation**. Use **Open About** if you need to unlock Developer options, then use **Open Developer options** to turn on Network debugging or ADB debugging. If your TV only offers Wireless debugging with a pairing code, choose **My TV uses a pairing code** and enter the two ports and code it shows.

1. Select **Step 1 · Approve ADB**. If the debugging prompt appears, select **Always allow from this computer** and **Allow** so ReSeq can reconnect for Step 2.
2. Select **Step 2 · Enable ReSeq navigation**. This allows restricted settings where required and enables ReSeq TV navigation in Accessibility. Turn off debugging when setup finishes.

Each installation of ReSeq Mobile and ReSeq TV keeps its own encrypted ADB identity on that device, outside backup and sync. Approve each installation once after upgrading from a version that used temporary keys. If the TV already remembers the installation, enter only the current connection port for Wireless debugging and leave the pairing fields blank. Clearing app data, reinstalling, or losing the TV’s approval requires a new approval.

If Home opens Google TV after an update, open ReSeq with the owner profile and wait ten seconds on Home. If navigation still hasn’t connected, repeat setup on the TV or from ReSeq Mobile. Both check the live connection and restart ReSeq TV navigation once if it stays enabled but disconnected. You can also use **Open Accessibility** to turn the service off and back on.

If the TV blocks its own ADB connection, use the ReSeq Mobile Android app. Some TVs drop their pairing code when you leave settings. ReSeq Mobile lets you keep those settings open while pairing from the phone.

## Set up TV Home from ReSeq Mobile

Keep your Android phone and TV on the same local network. On Fire TV, turn on **ADB Debugging** under **My Fire TV → Developer Options**. On Android TV, turn on Network debugging or use Wireless debugging with a pairing code.

Open the owner profile on the TV, then connect to it by name through **ReSeq Connect** on your phone. Open **Settings → Set up TV Home**. ReSeq shows the connected TV’s name and uses its current local IPv4 address. If ReSeq Connect is unavailable, enter the address manually. On Fire TV, find it under **My Fire TV → About → Network**.

Tap **Enable ReSeq navigation** and approve the TV’s debugging request if it appears. ReSeq applies the restricted-settings permission where applicable and enables ReSeq’s Accessibility service. **More options** includes pairing and port settings. To configure the TV’s Home button in the same action, use **Also set up ReSeq as TV Home**. This option requires a TV build that supports phone-based Home setup. Turn off debugging when you finish.

To repair an existing Home override, run **Enable ReSeq navigation** again. Leave **Also set up ReSeq as TV Home** off if the override is already set. Keep debugging on until the phone confirms the connection, then press Home on the remote. If the phone cannot verify the connection, check **ReSeq TV navigation** in the TV’s Accessibility settings.

## Set up from a computer

The included helper needs Python 3.9 or later, Android SDK Platform Tools, and an ADB connection you authorised on your own TV. Keep the helper beside the trusted TV release’s SHA256SUMS.txt file. Confirm the serial with \`adb devices\`. Replace SERIAL below with the entry for your TV.

\`\`\`text
python tv_accessibility.py --serial SERIAL
\`\`\`

This check reads the current Android user, verifies the installed ReSeq package against the matching TV release checksums, and reports the restriction. If the status is deny or ignore and you trust the app, run the following once.

\`\`\`text
python tv_accessibility.py --serial SERIAL --allow
\`\`\`

The helper allows restricted settings for ReSeq for the current Android user only. It stops if the APK differs or it cannot confirm that the device is unmanaged. Android may still restrict some services. Confirm **ReSeq TV navigation** yourself on the TV. The helper never turns on a service or changes the default launcher. Disconnect ADB and turn off debugging when finished.

## Turn it off

To undo Home setup, turn off **Use ReSeq as TV launcher** in **ReSeq → Settings → Launcher**. If the TV opens its Home settings, select your previous launcher.

In Android Accessibility, turn off **ReSeq TV navigation**. Use the TV remote’s settings button for the dashboard. Keep a working stock Home app installed. Changing Nuvio profiles does not change Android’s per-user Accessibility permission.
