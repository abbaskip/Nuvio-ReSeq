# Private build validation · ReSeq 2.0 Beta 1

Test date 15 December 2026. These APKs are private local test artifacts. No public release, GitHub prerelease, tag or Latest change was made. No physical TV was modified.

## Build provenance

| Package | 1.3.1 code | Beta 1 code | Signed source revision |
| --- | ---: | ---: | --- |
| io.github.abbaskip.nuvioreseq | 10085 | 10100 | 13a6d2ca2353c2e561ae420a1fffdc1f56278826 |
| io.github.abbaskip.nuvioreseq.mobile | 37 | 50 | d573e4802245d96ba068b4c23b19083509a0cbf6 |

The private feature branch starts at dev revision 06cb16728. The original working copy’s 41 edited tracked files and two additional source files were reconciled with the newer dev changes. The outstanding cached guide and sports work was included in 4fc576963. The working copy with the owner’s edits was left intact. The phone build precedes the TV-specific icon, launcher, focus and recommendation changes. The last TV revision also improves the focused label and adds a Modern preview for shortcuts. The mobile updater test correction changed test code only.

The builds use the repository release input script, the protected signing configuration and matching 1.3.1 reference APKs. The SHA-256 fingerprint of the signing certificate is `3e4b06eb03be89c12f50b21a809b857a3f3c90f8687664f5efc5ee0b910fc7fe`. See SHA256SUMS.txt in each package directory for file hashes. Each directory contains universal, armeabi-v7a, arm64-v8a, x86 and x86_64 variants. Install one APK per device.

## Automated evidence

| Run | Outcome | Scope |
| --- | --- | --- |
| TV release tests | 771 passed and one skipped | Updater and channels, tracking, queue and Connect, settings, TVDB, tracking add-ons, stream autoplay, guide and sports. The optional live TVDB test requires its own temporary credential. |
| Further TV JVM tests | 707 passed | 85 additional suites from the first release test compilation. Includes backup payloads, watch history, Continue Watching, rewatch and progress policies, provider adapters, personal ratings, discovery, IPTV stream sources and search. |
| Mobile release tests | 164 passed on rerun | The first run passed 162 and failed one outdated expectation. The test now opts into Beta for prerelease selection and explicitly checks Stable and release candidates. All 29 suites ran again with JUnit against the same compiled mobile release classes. |
| Release tools | 59 passed | 38 release checks and 21 packaging and mobile/download checks. |

The tracker tests use simulated providers and media sessions. They exercise individual and simultaneous destinations, a failed provider, account exclusion, independent read selection, mixed import/report/off modes, wrong or missing episode IDs, adverts, trailers, seeks, pauses, gaps and threshold crossings. They do not prove delivery, rollback or deduplication on a live account. Channel tests use synthetic release lists. No test release was published.

## Emulator evidence

Two isolated Android 14 TV x86 emulators were used. The first included a local test app exposing two TV launch targets, a media session and a preview feed. Both devices had no personal account credentials.

- An initial release-signed TV candidate upgraded 1.3.1 without clearing data. First install time stayed 12:36:18. The Essential settings, Modern layout and catalogue rows remained. Google Home remained the resolved launcher and ReSeq was off.
- On this image assigning the Home role did not change the actual Home resolver. The Google launcher retained priority. The role was restored to Google. Calling ReSeq’s Home entry directly returned to the same task. The first candidate’s key filter alone did not intercept injected Home.
- Grid showed both test targets. Long press on Fixture Music offered Favourite, Hide and App info. Favouriting it preserved focus. Selecting the favourite opened the fixture and Back returned to that tile. In Classic the D-pad moved between Apps and the catalogue in both directions.
- Android notification access exposed the test song, playback position, pause, seek and next controls. Revoking it removed the strip.
- The companion installed over 1.3.1 on the emulator, keeping its first install time of 13:03:08. This checks installation only. The mobile manifest has no Home registration.

The penultimate signed TV revision (4aa0e5bd9) added stock Home activity detection, Modern row fixes and icon options.

- Home from the fixture reached the actual ReSeq activity via Accessibility although Android still resolved Google Home. A screenshot showed the Apps row with the saved favourite. Revoking the Accessibility grant restored Google Home and changed the panel to Setup needed. Turning the launcher off left Google as the resolved Home and retained Apps and YouTube settings.
- With TV listings granted by the emulator shell, ReSeq discovered YouTube’s Recommended for you, Trending and Free movies channels. Preview showed the recommended video title. Enabling Recommended for you and positioning it above Continue Watching while keeping Apps below showed the correct relative order in Modern on a profile with no active Continue Watching cards. D-pad up and down reached both rows. Selecting a recommendation opened the YouTube TV activity. Repeated Back stayed inside that app. Explicit ReSeq Home returned to the recommendation. Playback and YouTube account behaviour were not established.
- The Launcher panel immediately reflected a radius change from 9 to 16 dp, then hid the rounding control when Circles was selected. That revision’s low contrast focus label and blank Modern hero prompted the last TV rebuild.

## Delivered TV APK

- On the second emulator, 1.3.1 was configured without an account, with Advanced settings, Grid and the Arctic Blue app icon. The signed universal APK installed directly over it, keeping first install time 13:30:10. The version rose from 10085 to 10100. The active TV launcher alias remained AppIconArcticBlue and opened Grid with the same content. The system Home button still opened Google.
- On the first emulator, the final universal build preserved the circle preference, favourite and YouTube row while launcher mode was off. Modern showed the focused shortcut title, description and visible focus ring. Removing a favourite exposed the default installed shortcuts. Switching back to rectangles restored 16 dp rounding. The channel list included a YouTube Music feed. Removing the fixture package removed its shortcuts while preserving focus on All apps.
- The screenshots in the delivery folder show both settings on that emulator. Modern can retain the preceding recommendation’s backdrop when focusing an app with no artwork. Long labels truncate on the circular row. These are visual limitations of this beta.

## Outstanding physical and account tests

No Onn 4K Pro, Chromecast with Google TV or paired phone was available. Test physical Home, repeated presses, sleep and wake during playback, cold starts, firmware restrictions and recovery before relying on launcher mode. Keep the stock Home enabled. Verify custom icons, locked profiles, saved credentials, backups and player state using a test profile on the target device.

YouTube Music, Netflix’s own metadata, provider sign-in, entitlements, regional links, alternate episode orders, network reconnection and background phone control remain unverified. Test the Netflix journey from both launch paths. Confirm progress and one card, finish and retry with individual and mixed trackers, check exclusions, then verify ratings, undo, a genuine rewatch and sync on separate test accounts. The setup guide lists known implementation limits and the app and tracker compatibility matrices.
