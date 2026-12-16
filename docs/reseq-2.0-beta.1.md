# ReSeq 2.0 Beta 1 test guide

## Install and recover

1. Keep the stock Home app installed and enabled. Install the universal TV APK over ReSeq 1.3.1, or use a matching ABI. Use only the Mobile APK on the phone. A 64-bit processor can run a 32-bit TV OS.
2. From the primary profile open **Settings → Launcher**. Try **Apps** with launcher mode off first. Hold Select on a shortcut for favourites, position, icon, hide or app info. Use **All apps** for the remaining visible targets. In TV Beta 1.3 use **Choose visible apps** for Home shortcuts and **Hidden apps** to unhide an app. Connect favourites are managed separately. Select **App icon shape** for rectangles or circles. With rectangles selected, **App corner rounding** cycles through square, 4, 9, 16, 24 and 32 dp. The TV remembers a separate choice for each profile. Circles use icons and rectangles prefer TV banners. In TV Beta 1.3, **App tile size** and **Recommendation tile size** scale independently. Each feed has a separate item limit.
3. Turn on **Use ReSeq as TV launcher**. Choose **Choose default Home**, select ReSeq and press Home twice. Use the TV’s Home key to test the real button. Android can start its default Home at boot even with the fallback turned off.
4. If the TV blocks default selection, first switch off Projectivy’s Home override in Android Accessibility. Turn on **Override Home button using Accessibility** and enable **ReSeq TV navigation**. The service requests Home key filtering and watches for the selected Home activity opening. It cannot retrieve window content. Some TVs reserve Home or allow only one key filter. Wake handling also requires this service and skips active audio.
5. To roll back, choose **Restore previous launcher** or turn launcher mode off. Choose the previous working Home in Android Settings. Return to Launcher so ReSeq can verify it and disable its own entry. If the chooser is unavailable, use the TV settings button and look under Apps → Default apps → Home. Revoke the navigation service and notification access separately when no longer needed. Never remove the only working launcher.
6. If a Home installation becomes unusable, open Android Settings from the remote. Use the stock launcher and disable the ReSeq Accessibility service there. Do not clear ReSeq storage or uninstall to change update channels.

## Set up apps and playback

- Open **App recommendations** in Launcher or **Apps & recommendations** in the catalogue order editor. Android may deny TV listings access or expose only the app’s own rows. Grant the request if available. Preview a non-empty feed before enabling it. Positions are local to each TV profile. Above Live TV is a fixed top strip. Other positions follow the order of visible sections. In TV Beta 1.2, move Apps and recommendation rows directly under **Settings → Content & Discovery → Addons → Reorder Home rows** in Essential or Advanced mode. For TV controls see [TV navigation](tv-accessibility.md).
- Search checks enabled app shortcuts and feeds. A supported recommendation with an explicit IMDb ID can lead to ReSeq Details. On Home, hold Select for **Play in Nuvio** or make it the default for a row in Launcher. ReSeq uses an explicit movie or series IMDb ID when supplied. For other cards, it searches for the title and lets you choose a match. Only the publishing package receives the original recommendation link.
- From TV Beta 1.4 and mobile Beta 1.2, turn **Streaming apps** on or off in **Settings → Launcher** on TV or **Settings → Playback** on mobile. This built-in lookup sends the IMDb ID and episode coordinates to [WatchHub](https://watchhub.strem.io/manifest.json), which can infer a region from your network. ReSeq keeps previous opt-outs. If you installed WatchHub yourself, manage that copy in Addons. TV also has country and provider filters. A country filter cannot force a different catalogue.
- In **Settings → Content & Discovery → Addons → Sources**, select the reorder icon, move with Up or Down and press Select to save. From TV Beta 1.5, this works in Essential and Advanced modes. Move the built-in **Streaming apps** row above, below or between add-ons, IPTV playlists and Direct Usenet. This changes the manual source picker. App offers are excluded from autoplay. Google Drive **Backup & Sync** saves the order and disabled built-in and playlist choices per profile. Restore to matching profiles. Add-on URLs are represented by hashes, so the same add-ons must already be configured.
- TV Beta 1.6 and mobile Beta 1.3 add **Streaming app filters**. On TV open **Settings → Launcher** or the **Streaming apps** card in **Addons**. On mobile open **Settings → Playback and source selection**. Both filters start off. **Hide rentals and purchases** also removes pay-per-view, unpriced and mixed listings. **Include mixed offers** keeps listings with a free or subscription option alongside a separate charge. Check the provider’s price before playing.
- **Only my subscriptions** shows offers marked as subscriptions from services you select. Select each Amazon Channel separately. While this filter is on, your selections replace the general service switches. No selection means no subscription offers. Additional services can appear as the built-in catalogue returns them. These choices are saved for each profile on this device. ReSeq cannot inspect provider accounts or verify your plan.
- **Streaming apps** in Sources lists free and subscription offers first, then mixed offers, unknown terms and finally pay-per-view, rental and purchase offers. Check the price in the app. ReSeq cannot see your subscriptions. For episodes, ReSeq prefers a matching link from the app’s TV listings when authorised. If only a series link is available, check the season and episode shown in Sources and select it inside the app.
- With external tracking enabled for the TV app and profile, return to Sources or Home to review an unverified viewing. Check the episode, correct it if necessary, then choose **Mark watched** or **Discard**. The request stays in memory for up to four hours. A provider can omit playback details. Opening it by itself never records a watch.
- A successful direct launch with a reusable HTTPS URL adds a provider choice to matching in-progress cards. URLs with query strings or fragments are not persisted. No service is asked to honour an exact timestamp.

### Icons and recordings

Hold Select on a shortcut and choose **Change icon**. Select a picture through Android’s picker if available, or choose a drawable from a compatible installed icon pack. **Settings → Launcher** also supports a profile-wide pack. Projectivy packs that expose supported Android icon resources can work. The TV does not grant ReSeq access to the entire filesystem. Recordings use ReSeq’s own folders on the device or mounted USB storage.

## Connect and privacy

Pair normally while signed into the same account and on an unlocked profile. Open **ReSeq Connect → Control other apps** on the TV and allow the intended paired key. Use the same control to revoke it. The foreground service listens on the local network and shows a notification. The phone discovers only the approved profile’s favourites. Older clients use their previous ReSeq controls.

**Phone navigation via Accessibility** is independent of the Home override. D-pad and OK require Android 13 or later and device support. Grant notification access to **ReSeq Now Playing** to expose media sessions. ReSeq ignores notification contents. The phone may receive the app label, current title, playback state, duration, supported actions and a public artwork URL. Disable access in Android Settings to stop session monitoring. Keep access off on shared TVs if this information should stay private.

## External viewing

Use **Settings → Tracking → External apps**. Select a supported installed app on the intended profile. Check the approved add-on list and each connected tracker. **Use all eligible trackers** resets the app’s per-tracker overrides. Select a tracker to cycle its mode.

| Mode | Action |
| --- | --- |
| Track on this TV | Send verified playback and confirmed history to the connected account when its identity can be checked. |
| Already synced elsewhere | Request a provider refresh. Do not send a viewing to that destination. |
| Off | Skip that provider for this app. Normal in-app settings stay unchanged. |

Watch Progress and Library remain separate read choices. Local history, enabled Nuvio Sync and permitted add-on events remain independent of those tracker modes. On shared TVs enable **Ask who is watching**. Confirm only your own viewing. Discard mistakes and switch profiles before playing again. If the episode is wrong, check the season and episode or open Details before marking it watched.

The automatic classifier accepts a matching IMDb movie ID from an intended launch, a directly identified movie with the movie prefix, or an IMDb series ID with explicit season and episode. It requires a meaningful label, position and duration of at least five minutes. A launch hint expires after two minutes. Unknown video IDs, known ads, teaser labels, music and YouTube are excluded. Returning Home and losing the session do not complete a watch. Completion requires observed playback across the threshold. Progress is sampled from the Android session, which can be stale.

A pending history write can be checked in External apps after a failure. Retry rechecks the current profile, account, permission, mode and available history. Uncertain episode baselines and multi-target retries require manual review. Avoid manually sending the same watch from another client while checking it.

## App compatibility

These are implementation expectations. The [validation record](reseq-2.0-beta.1-validation.md) identifies actual device evidence.

| App | Launch | Recommendations | External links | Phone controls | Resume |
| --- | --- | --- | --- | --- | --- |
| Netflix TV | TV activity | Published preview rows if readable | netflix.com offers to Netflix TV | Exposed media actions | Saved eligible link, Netflix chooses position |
| Disney+ | TV activity | Same Android restriction | disneyplus.com offers | Session dependent | Provider managed |
| Prime Video | TV activity | Same Android restriction | Prime Video and supported Amazon domains | Session dependent | Provider managed |
| Stan | TV activity | Same Android restriction | stan.com.au offers | Session dependent | Provider managed |
| Apple TV | TV activity | Same Android restriction | tv.apple.com offers | Session dependent | Provider managed |
| Paramount+ | TV activity | Same Android restriction | paramountplus.com offers | Session dependent | Provider managed |
| HBO Max | TV activity | If published and readable | max.com and hbomax.com | Session dependent | Provider managed |
| YouTube | TV activity | Only published readable channels | WatchHub may return a search link | Session dependent | App controlled, no playback guarantee |
| YouTube Music | Separate activity if exported | If published and readable | App shortcut | Background playback depends on app and account | App controlled |
| Other installed apps | Exported launch targets | Published readable preview rows | Android handles ordinary web offers | Published session actions | Open session or app |

## Tracker compatibility

| Destination | Progress and scrobbling | Watched history | Ratings | Library | Undo and limits |
| --- | --- | --- | --- | --- | --- |
| Trakt | Registered progress and scrobble adapters | Dated history writer | No shared rating adapter in this revision | Shared library adapter | Dated removal where identified. Automated episode retries are withheld when the previous watch cannot be checked. |
| Simkl | Registered adapters with configured watch threshold | Mapped movie and episode writes | Shared adapter for supported media | Provider list status actions | Conditional episode undo using the prior baseline and account. Anime and split episodes require verified mappings. |
| MDBList | Registered progress and scrobble adapters | Mapped movie and episode writes | Shared adapter for supported media | Shared list adapter | Conditional episode undo against loaded account history. Unresolved mappings are withheld. |
| Approved tracking add-ons | Player permission for supported events | Library permission for watched actions | No generic rating API | Existing approved library events | No generic dated confirmation or rollback. Player events for alternate orders are withheld when unsafe. |
| Local and Nuvio Sync | Profile progress and configured sync | Local completion and normal sync | Existing app settings | Existing local library | Existing device history tools. Sync requires sign-in. |
| Future registered trackers | Advertised capabilities only | Requires authenticated writer and stable account identity | Requires rating adapter | Requires library adapter | Requires safe provider-specific history confirmation and removal. |

## Limits and test priorities

- Test Onn 4K Pro and Chromecast with Google TV separately. Firmware controls Home filtering, cold boot, wake, background activity starts, TV listings and media metadata. No stock-launcher disabling or screen scraping is used.
- No live Netflix entitlement, episode identity, Australian availability or account playback is assumed. A provider can hide metadata, change IDs, reuse a single series URL or omit ad flags. Watch Next is a shortcut feed only. Search groups recommendations with matching IMDb ID and media type into a source picker. Separate add-on result rows retain their original grouping.
- The positions use visible catalogue ordinals, which can shift if a feed disappears. Full focus restoration across every layout and launcher reliability during startup need device testing.
- A sticky receiver restart attempts to recover an approved unpinned profile. PIN-protected profiles require a new unlock after process death. Android may block background launches. Album art embedded only as a bitmap is not forwarded to the phone.
- The device keeps a 30-minute completion guard, which can suppress a rapid genuine rewatch. It does not guarantee exactly-once delivery across independent imports, process death and every provider retry. No automatic external rating prompt or complete provider-specific undo workflow has been verified. Direct sessions without verifiable identity offer controls only.
- Validate profiles and PINs, saved credentials, backups, playback, ratings, undo, add-on permissions, reconnects, correct alternate order and genuine rewatches on test accounts before general use.

## Release management

TV code 10100 and mobile code 50 leave room for interim 1.x maintenance above 10085 and 37 respectively. Keep release codes increasing within each package and ensure the final 2.0 code exceeds all its betas. Use Settings → About → Updates to choose Stable or Beta. Stable ignores semantic prereleases even when published as ordinary releases. The Beta feed includes beta, RC and stable builds. Explicit choices persist. The TV workflow marks prereleases at draft creation and publication and never assigns them Latest. Keep mobile tags separate and use GitHub prerelease status for mobile betas too. Older mobile clients that enumerate every mobile tag cannot be retroactively updated by this selector.

## Platform references

The [Android Accessibility service API](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService) describes global actions. [MediaSessionManager](https://developer.android.com/reference/android/media/session/MediaSessionManager) documents media access through an enabled notification listener. [Stremio stream responses](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md) describe external URLs.
