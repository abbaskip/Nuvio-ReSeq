# ReSeq TV navigation

Use the **Android Settings** shortcut at the top of the Settings menu to open the TV’s own settings. This shortcut works without Accessibility.

For Google TV smart-home controls, choose **Google Home** in Apps or under **Settings → Launcher**. Choose the Google Home tile in the dashboard that opens. The panel depends on the TV, Google account and connected home. See [Google’s Home panel setup](https://support.google.com/chromecast/answer/15158065).

## Set up Home

In **Settings → Launcher**, turn on **Use ReSeq as TV launcher**. Approve the Android Home request if offered. ReSeq checks where the TV actually sends Home. If the TV still opens its built-in launcher, choose **Use Home override** to set up ReSeq TV navigation. The built-in launcher stays installed.

If Android later turns the service off, the owner profile offers to restore it on the next visit to ReSeq Home. Closing that prompt leaves the service off. To try again, open **Settings → Launcher → ReSeq TV navigation**. Android requires you to confirm the service yourself.

## Turn on TV navigation

1. In ReSeq open **Settings → Launcher** and open the navigation setup. Choose **Open Accessibility**.
2. Select **ReSeq TV navigation** and confirm. Return to ReSeq to check the connection.
3. Leave Home override off to keep the normal Home button. Phone navigation and Home override are separate choices. ReSeq can send navigation actions and can filter keys when Home override is enabled. It cannot retrieve the contents of the screen.

If the switch immediately turns off, open **ReSeq app info**. If offered, choose **More → Allow restricted settings** only for a release you trust. Retry step 2. See [Android’s guidance about restricted settings](https://support.google.com/android/answer/12623953). Ask the administrator for help on a managed device.

## Allow from this TV

If App info has no **Allow restricted settings** entry, open **ReSeq → Settings → Launcher → ReSeq TV navigation → Allow from this TV**. On supported TVs this works with just the remote and the ReSeq app.

1. Go to **Settings → System → About** and press OK on **Android TV OS build** seven times to enable Developer options.
2. In **Developer options**, enable **Network debugging** or **ADB debugging**. Return to ReSeq, choose **Enable ReSeq navigation**, and approve Android’s debugging prompt if it appears. If your TV only offers **Wireless debugging** with pairing, choose the pairing-code option in ReSeq and follow its instructions for the two ports and pairing code.
3. ReSeq confirms when navigation connects. If Android asks you to finish in Accessibility, use the shortcut to turn on **ReSeq TV navigation**. You can turn debugging off afterwards.

Some TVs stop pairing when you leave Wireless debugging. If this happens, try Network debugging, or use the computer setup when your TV has no usable on-device connection.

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

In Android Accessibility, turn off **ReSeq TV navigation**. Use the TV remote’s settings button for the dashboard. Keep a working stock Home app installed. Changing Nuvio profiles does not change Android’s per-user Accessibility permission.
