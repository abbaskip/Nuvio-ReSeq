<p align="center">
  <img src="branding/Nuvio-ReSeq-logo.png" alt="Nuvio ReSeq" width="640">
</p>

# Nuvio ReSeq

Nuvio ReSeq is an open-source media player for **Android TV, Google TV, Android phones and tablets**. Watch your media library, follow live sport and choose the episode order that matches your files. When TheTVDB matches a DVD episode to its aired version, ReSeq can search by the DVD number and track the aired episode.

**Bring your own sources.** ReSeq includes catalogue information and subtitles. To play a title or channel, connect a service, server or playlist you have permission to use.

## Downloads

### ReSeq TV

[Download for Android TV and Google TV](https://github.com/abbaskip/Nuvio-ReSeq/releases/latest) · [TV setup](#install-and-update) · [All releases and betas](https://github.com/abbaskip/Nuvio-ReSeq/releases)

Use the remote to switch between apps, server libraries and Live TV. Try the Apps row first, then make ReSeq your [Home launcher](#launcher) if you want it to open when you press **Home**.

### ReSeq Mobile

Watch directly on an **Android phone or tablet**, even without a TV. Download an episode for the train, cast it to a Chromecast or use [ReSeq Connect](#reseq-connect) to queue the next one on your TV.

<!-- mobile-downloads:start -->
[ReSeq Mobile 2.7.3 release notes and checksums](https://github.com/abbaskip/Nuvio-ReSeq/releases/tag/mobile-v2.7.3) · [All mobile releases](https://github.com/abbaskip/Nuvio-ReSeq/releases?q=ReSeq+Mobile)

Install the [universal APK](https://github.com/abbaskip/Nuvio-ReSeq/releases/download/mobile-v2.7.3/Nuvio-ReSeq-Mobile-v2.7.3-universal.apk) if you’re unsure which to choose. For ARM64 phones and tablets, the [ARM64 APK](https://github.com/abbaskip/Nuvio-ReSeq/releases/download/mobile-v2.7.3/Nuvio-ReSeq-Mobile-v2.7.3-arm64-v8a.apk) is a smaller download. Either APK updates an existing signed ReSeq Mobile installation and can be installed alongside ReSeq TV. [Mobile setup and features](docs/reseq-mobile.md)
<!-- mobile-downloads:end -->

[Report an issue](https://github.com/abbaskip/Nuvio-ReSeq/issues) · [Project website](https://abbaskip.github.io/Nuvio-ReSeq/) · [Privacy Policy](https://abbaskip.github.io/Nuvio-ReSeq/privacy.html) · [Terms of Service](https://abbaskip.github.io/Nuvio-ReSeq/terms.html)

## Features on TV and Mobile

Use the [Mobile guide](docs/reseq-mobile.md) for touch controls or the [TV guide](#contents) for remote controls and launcher setup.

| What you want to do | How ReSeq helps |
| --- | --- |
| Follow a series in DVD, aired or absolute order | [TheTVDB episode orders](#thetvdb-episode-order) let you search by one numbering scheme and [track](#tracking-and-ratings) the matched episode with Trakt, Simkl or MDBList. |
| Pick something for tonight | Filter by genre, runtime and more in [Advanced Discover](#advanced-discover), let [Flick Pick](#flickpick) choose from a list or describe a mood in your own words with [optional AI suggestions](#tmdb-and-ai-keys). |
| Mix favourite shows | Save a [TV Mix](#tv-mix) and let ReSeq choose episodes across series. Limit the mix to unwatched episodes when you want something new. |
| Find a game and its channel | [Sports Hub](#sports-hub) matches fixtures to your own [Live TV guide](#live-tv-guide). Watch simultaneous games in [Multiview](#multiview) or use [recording and catch-up](#recording-and-catch-up) where supported. |
| Browse your sources together | Connect [Plex, Jellyfin, Emby or Silo](#media-servers), [Stremio-compatible add-ons](#add-ons-and-plugins), [IPTV on demand](#on-demand) and [Direct Usenet](#direct-usenet). |
| Watch offline or save to cloud | [Download a video](#save-a-source-on-tv) to your device or send an eligible torrent to TorBox or Premiumize. [Mobile downloads](docs/reseq-mobile.md#offline-downloads) play from the episode itself and queue completed watches for sync. |
| Find a scene or fix subtitle timing | Scrub through [seek previews](#player-settings) generated locally or supplied by Seekr. Use subtitle sync to match a line to the dialogue. |
| Watch with friends | Host or join a [Watch Party](#watch-party) with an invite code and play the same edition together. This experimental feature requires a supported account. |
| Bring your setup to another device | [Google Drive backup and sync](#google-drive-backup-and-sync) carries compatible settings, playlists, mixes and episode orders across matching profiles. |

## Contents

| I want to… | Go to |
| --- | --- |
| Set up a phone or tablet | [Mobile setup](docs/reseq-mobile.md#get-started) · [Offline downloads](docs/reseq-mobile.md#offline-downloads) · [Google Cast and TV control](docs/reseq-mobile.md#casting-and-tv-control) |
| Set up a TV | [Install and update](#install-and-update) · [First run and profiles](#first-run-and-profiles) · [Move to a new TV](#google-drive-backup-and-sync) |
| Use ReSeq as Home | [Launcher](#launcher) · [Accessibility](#accessibility) · [Amazon Fire TV](#amazon-fire-tv) · [Restore the previous launcher](#restore-the-previous-launcher) · [Apps and recommendations](#apps-and-recommendations) |
| Connect a source | [Add-ons and plugins](#add-ons-and-plugins) · [Media servers](#media-servers) · [Stash](#stash) · [Private Home](#private-home) · [Direct Usenet](#direct-usenet) · [IPTV](#iptv-setup) |
| Decide what plays first | [Reorder sources](#reorder-sources) · [Streaming app filters](#streaming-app-filters) · [Three autoplay priorities](#three-autoplay-priorities) |
| Find something to watch | [Search and Library](#search-and-library) · [TMDB and AI keys](#tmdb-and-ai-keys) · [Advanced Discover](#advanced-discover) · [FlickPick](#flickpick) · [TV Mix](#tv-mix) |
| Keep my place | [TheTVDB episode order](#thetvdb-episode-order) · [Tracking and ratings](#tracking-and-ratings) · [External apps](#tracking-external-apps) · [Continue Watching](#continue-watching) |
| Watch live | [Guide and remote](#live-tv-guide) · [On Demand](#on-demand) · [Recording and catch-up](#recording-and-catch-up) · [Multiview](#multiview) · [Sports Hub](#sports-hub) · [Calendar](#calendar) |
| Control playback | [Player settings](#player-settings) · [Playback queue](#playback-queue) · [ReSeq Connect](#reseq-connect) · [Watch party](#watch-party) |
| Customise and maintain | [Home rows and collections](#home-rows-and-collections) · [Appearance and layout](#appearance-and-layout) · [Backup and sync](#google-drive-backup-and-sync) · [Settings index](#settings-index) · [Troubleshooting](#troubleshooting) |
| Learn about the project | [Content and privacy](#content-and-privacy) · [Build from source](#build-from-source) · [Credits and licence](#credits-and-licence) |

## Install and update

1. Open the [latest stable TV release](https://github.com/abbaskip/Nuvio-ReSeq/releases/latest). Choose the **universal APK** if unsure. A smaller architecture-specific APK must match the TV's Android operating system. Some 64-bit boxes run 32-bit Android.
2. Transfer the APK to your TV (Android 7 or later). Open it with a file manager or installer. If Android asks, allow that app to **Install unknown apps**, install ReSeq and remove the permission when done. You can compare the download with the release's **SHA256SUMS.txt**.
3. To update, install the signed TV APK **over the existing app**. Uninstalling or clearing storage removes local settings and sign-ins. ReSeq TV uses `io.github.abbaskip.nuvioreseq` and can coexist with Nuvio and ReSeq Mobile.

In **Settings → About**, use **Check for updates** or set the check frequency. **Update channel → Stable** waits for a newer final release. **Beta** also includes betas and release candidates. Changing channels won't downgrade the TV.

For automatic updates, choose a check frequency other than **Never**, then enable the download or install option offered on your device. Grant **Allow ReSeq to install updates** if prompted and choose whether to receive a notification. Android may still ask you to confirm. If you use ReSeq as Home and a download is waiting, return to **About → Install**.

## First run and profiles

1. Sign in with the on-screen Nuvio code for account sync and phone pairing, or continue locally. Choose your profile. **Restoring a TV?** [ReSeq Cloud](#reseq-cloud-sync) starts automatically. [Google Drive](#google-drive-backup-and-sync) is optional.
2. Choose **Essential** for simplified controls or **Advanced** for the full player settings. You can change this later in **Settings → Advanced → Switch to Advanced** or **Switch to Essential**. This guide uses the Advanced labels.
3. Pick one starting point. For a home library, [connect a media server](#media-servers). For channels, [add a playlist](#iptv-setup). For installed apps, [show the Apps row](#apps-and-recommendations). For a compatible catalogue or playback service, [install its add-on](#add-ons-and-plugins).
4. Try a title in **Search → Details** or open **Live TV**. To inspect the results before anything plays, set **Settings → Playback → Stream Selection → Auto Stream Selection → Manual**. You can add [discovery keys](#tmdb-and-ai-keys) later.

**Remote basics.** Move with the directional pad. Press **OK** (Select) to open the highlighted item. Hold **OK** on posters, episodes, app shortcuts and channels for extra actions. **Back** closes the current panel or returns to the previous screen. The physical **Home** button follows Android's launcher setting.

If you run your own Nuvio account server, open **Server options → Connect to custom server** on the sign-in screen. Enter the server address, check the details and sign in with that server's account. Changing account servers signs you out and restarts ReSeq. **Use official server** switches back. For a personal video library, use [Media servers](#media-servers) instead.

On the **primary profile**, open **Settings → Profiles → Manage Profiles** to create or edit a profile, choose a name, avatar and background, and set or change a four-digit PIN. Start fresh or copy settings from another profile. Check the **API Keys** choice before copying. Sharing the primary profile's add-ons or plugins keeps those sources in common. For separate lists leave sharing off. **Account**, **Profiles** and **Backup & Sync** appear on the primary profile.

## Launcher

**Try it first.** In **Settings → Launcher**, enable **Apps**. Return to Home and launch an app. Keep the original working Home app installed and enabled throughout setup.

1. From the primary profile, open **Settings → Launcher** and turn on **Use ReSeq as TV launcher**. If Android offers a Home app picker, select **ReSeq**, then **Always** if asked. You can also open the picker with **Choose default Home**.
2. Press the remote’s physical **Home** button from another app to check where it lands. ReSeq also has a **Test Home button** shortcut under **Launcher**.
3. If Home opens the built-in launcher, choose **Use Home override** or turn on **Override Home button using Accessibility**. Enable [ReSeq TV navigation](#accessibility) and check that it says **Connected**. Turn off any competing launcher’s Home override, then test the remote again. On Fire TV, you can [set this up from another device](#amazon-fire-tv).

**Open ReSeq on startup** is available on TVs that permit an app to start at boot. **Return to ReSeq on wake** requires ReSeq TV navigation and skips active audio playback. Test waking the TV separately from pressing Home.

**TV notifications.** In launcher mode, select the bell beside Settings in the top menu. With sidebar navigation, the bell appears at the top right of Home. A dot means there are active notifications. Use Up and Down to browse, Left to open a notification, Right to clear it, and Back to close the drawer. Select **Clear all** at the top to dismiss all clearable notifications. Anyone using the TV can see them. To grant or revoke access, open **Settings → Launcher → Notification access** and select **ReSeq Now Playing**. This is the same access used for media controls.

### Accessibility

Open **Settings → Launcher → ReSeq TV navigation → Open Accessibility**. Select **ReSeq TV navigation**, confirm it, then return to ReSeq and check for **Connected**. If the switch turns itself off, open ReSeq’s App info in the TV’s system settings and use **More → Allow restricted settings** if available, then try Accessibility again. [Android’s guide to restricted settings](https://support.google.com/android/answer/12623953)

The same ReSeq dialog has a setup wizard for TVs that allow a local ADB connection.

1. If Developer options is hidden, choose **Open About** and press OK on **Android TV OS build** seven times. Then choose **Open Developer options** and turn on **Network debugging** or **ADB Debugging**. If the TV offers **Wireless debugging** with a pairing code, choose **My TV uses a pairing code** and enter the connection port, pairing port, and code shown on the TV.
2. Select **Step 1 · Approve ADB**. If the TV asks, choose **Always allow from this computer** and then **Allow** so ReSeq can reconnect for Step 2.
3. Select **Step 2 · Enable ReSeq navigation**. ReSeq allows restricted settings where Android requires it and enables its Accessibility service. With launcher mode enabled on the owner profile, this step also enables notification access. Once **ReSeq TV navigation** says **Connected**, you can turn debugging off.

**Override Home button using Accessibility** redirects Home by filtering keys or detecting when the built-in launcher opens. **Phone navigation via Accessibility** is a separate option for [ReSeq Connect](#reseq-connect). The service cannot retrieve screen contents. [Full TV navigation guide](docs/tv-accessibility.md)

### Amazon Fire TV

[ReSeq Mobile](#reseq-mobile) can help you set up ReSeq as your launcher on an Android-based Fire TV from an Android phone or tablet. Recent Fire OS updates block apps on the Fire Stick from connecting to its own ADB service. A phone or computer on the same local network can connect to the Stick. [Amazon’s Fire TV ADB guide](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device) · [Fire OS local ADB restriction](https://www.aftvnews.com/amazon-blocks-long-running-fire-tv-capability-breaking-popular-apps-with-no-warning-and-giving-developers-the-runaround/)

#### Set up from ReSeq Mobile

1. On the Fire Stick, turn on **Settings → My Fire TV → Developer Options → ADB Debugging**. If **Developer Options** is hidden, open **My Fire TV → About**, highlight the device name, press OK seven times, then go back. [Amazon’s setup steps](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device)
2. Open ReSeq on the TV in the primary profile. On your Android phone or tablet, open **ReSeq Mobile → Settings → Set up TV Home**. The dialog uses the name and address of your connected ReSeq TV. If you’re using the manual IP field, find the address under **My Fire TV → About → Network**.
3. To set up Home in the same action, turn on **More options → Also set up ReSeq as TV Home**, then tap **Enable navigation and Home**. Approve the debugging request on the Fire Stick if it appears. If Fire OS keeps its default launcher, ReSeq sets up the Accessibility Home redirect. Home setup also turns on notification access. **Enable ReSeq navigation** includes notification access if the owner has already enabled launcher mode on the TV. If the TV blocks access, select the bell to finish manually.
4. Press **Home** from another app to test the result. You can turn off **ADB Debugging** once setup is complete.

For Windows, macOS or iOS, follow the manual setup below.

#### Manual setup with ADB

On Windows or macOS, use `adb` from [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools). On iPhone or iPad, [Marmot ADB](https://apps.apple.com/us/app/marmot-adb/id6809703148) supports local-network ADB and shell commands. Keep the Fire Stick and the device running ADB on the same local network.

1. Enable **ADB Debugging** on the Fire Stick.
2. Find the Fire Stick’s IP address under **My Fire TV → About → Network**.
3. On a computer, replace `YOUR_TV_IP` with that address and connect. In an iOS ADB client, enter the Fire Stick’s IP and port `5555` in its connection screen. Approve the prompt on the TV. Fire TV may label it **Allow USB debugging?** even over the network. [Amazon’s network connection guide](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device)

   ```sh
   adb connect YOUR_TV_IP:5555
   ```

4. Open a shell on that device. On a computer run `adb -s YOUR_TV_IP:5555 shell`. On iOS open the connected device’s **Shell**. Inside the shell, find the ReSeq navigation service.

   ```sh
   cmd package query-services --components -a android.accessibilityservice.AccessibilityService -p io.github.abbaskip.nuvioreseq
   ```

   The official TV build should list `io.github.abbaskip.nuvioreseq/com.nuvio.tv.launcher.TvKeys`.

5. Read the current Accessibility service list.

   ```sh
   settings get secure enabled_accessibility_services
   ```

6. If the list is empty or says `null`, use the ReSeq component from step 4. If there are existing entries, keep the complete list and append `:` followed by the ReSeq component, with no spaces. If ReSeq is already listed, use the list as-is. Replace `SERVICE_LIST` below with that complete value. The final two commands let you check the saved list and confirm that Accessibility returns `1`.

   ```sh
   settings put secure enabled_accessibility_services 'SERVICE_LIST'
   settings put secure accessibility_enabled 1
   settings get secure enabled_accessibility_services
   settings get secure accessibility_enabled
   ```

7. On the TV, open **ReSeq → Settings → Launcher**. Turn on **Use ReSeq as TV launcher** and **Override Home button using Accessibility**. Check that **ReSeq TV navigation** says **Connected**, then press the remote’s Home button from another app. Turn off **ADB Debugging** when you’re finished.

I haven’t physically tested this on a Fire Stick. If you give it a go, I’d appreciate hearing which model and Fire OS version you used and how it went. [Share feedback](https://github.com/abbaskip/Nuvio-ReSeq/issues)

### Restore the previous launcher

Choose **Settings → Launcher → Restore previous launcher** or turn launcher mode off. Select a working Home app in Android, then return to Launcher so ReSeq can verify the change. If you cannot reach ReSeq, use the remote's settings button and look under **Apps → Default apps → Home**. Disable **ReSeq TV navigation** in Android Accessibility and revoke **ReSeq Now Playing** notification access separately if no longer needed.

### Apps and recommendations

- **Shortcuts.** Under **Launcher → Choose visible apps**, pick the apps to show on Home. Hold **OK** on a shortcut to change its position, favourite it, change the icon, hide it or open app info. Use **All apps** to browse the rest and **Hidden apps** to bring one back. Phone favourites are separate.
- **Appearance.** Choose rectangular banners or circular icons, corner rounding, an icon pack and **App tile size**. **Change icon** can also use Android's picture picker. Set **Recommendation tile size** independently. Where available, **Google Home** opens the TV dashboard for smart-home controls.
- **Recommendations.** Open **Settings → Launcher → App recommendations** and allow TV listings if requested. Each row has separate **Show on Home** and **Show on Apps page** switches. Turn both off to hide it everywhere. The editor at the bottom of the Apps page shares the Apps page switch and lets you reorder those rows. You can also [move rows on Home](#home-rows-and-collections). Apps supply the titles, so different ReSeq profiles can see the same suggestions.
- **Open a recommendation.** Select the tile to open the publishing app. Hold **OK → Play in Nuvio** to use ReSeq, or make that the row default. An identified title opens its details. Otherwise, choose the right search match. To see app offers alongside other playback sources, set up [Streaming apps](#streaming-app-filters).
- **Check your YouTube profile before playing.** On a YouTube video recommendation on Home, hold **OK** and choose **Check YouTube profile first → Open YouTube**. Check the avatar at the top left and switch profiles there if needed. Return to ReSeq and choose **Play in YouTube** or **Cancel**. ReSeq keeps the selected link in memory while Home stays open. YouTube controls which account is active.

[Back to contents](#contents)

## Add-ons and plugins

Open **Settings → Content & Discovery → Addons**. A catalogue gives you rows of titles, metadata fills in their details, a stream source supplies playback choices and a subtitle source supplies text tracks. An add-on may do just one of these jobs. Seeing posters does not mean you have a playable copy.

1. Choose **Install addon**. Enter the manifest URL supplied by your service and choose **Install**. Alternatively, choose **Manage from phone**, scan the QR code on the same trusted network, edit the list, then review and confirm the proposed changes on TV.
2. Under **Sources**, check that the expected entry appears. Use **Refresh Addons** to pull changes for this profile. If a tracking add-on requests permissions, review the player and library events it will receive before approving.
3. Search for a title you know the source supports. Check **Sources** on that title. If the row is missing on Home, check [Home visibility](#home-rows-and-collections) separately.

**Plugins** have their own page under **Content & Discovery** where supported. Choose **Add repository**, enter a trusted URL or short code, enable the provider and the global plugin switch, then use **Test**. You can group providers by repository, limit source languages and refresh or remove a repository. Review the permissions and origin of any code you install.

**Connected Services** under **Settings → Integrations** connects supported cloud or debrid accounts by browser approval or API key. Enable **Resolve playable links** and use **Cloud library** for your own files. **Prepare links** controls how many are resolved in advance. Under **Filters & Sorting**, prefer, require or exclude formats, languages and audio, set size and per-quality limits, and preview the name and description in the formatting editor. Strict requirements can leave an empty list.

With TorBox and Premiumize connected, open **Resolve with** to choose either account alone or both in priority order. Your current single account stays selected until you choose a pair. **TorBox → Premiumize** checks both caches in parallel and shows one result per matching file within each add-on. TorBox wins when both have it. If only Premiumize has it or TorBox fails to return a link, ReSeq tries Premiumize. This setting belongs to the current profile and leaves P2P streaming and cloud library access unchanged.

### Save a source on TV

Open **Sources** for a movie or episode and hold **OK** on a result. Release **OK**, highlight an action and press **OK** again to select it. A short press on the original result still plays it.

To use ReSeq’s own TorBox or Premiumize connection with AIOStreams, use a separate AIOStreams configuration with no torrent debrid services or Service Wrap. Require P2P results under Stream Types so the add-on sends torrent IDs. Leave **P2P Streaming** off in ReSeq. Saving a torrent to a connected service does not require peer-to-peer playback on your device. With **Resolve playable links** on, ReSeq hides torrents the service reports as uncached.

In the **Formatter** tab, choose **Add-on Details** and **Save Settings** to show the service, video and audio on separate lines above the original add-on description. This preset shows **⚡ Instant** for confirmed cache hits. It leaves your filter and sort preferences alone.

Both templates accept line breaks. Lines that render empty disappear. Use `{stream.originalName}`, `{stream.originalDescription}` or `{stream.originalTitle}` to include the add-on’s text. The description falls back to the title when missing. Keep the original description for details like runtime, flags and bitrate that may only be present in the formatted text. When AIOStreams supplies the underlying source, `{addon.name}` shows it and `{addon.installedName}` keeps the installed add-on label.

- **Save to cloud** sends the torrent’s info hash to the Premiumize or TorBox account you choose in the next step. Connect an account in ReSeq under **Settings → Integrations → Connected Services**, even if you already use it in AIOStreams. ReSeq can read the torrent ID from some AIOStreams playback links. If a link only refers to a record on the add-on server, ReSeq cannot identify the torrent. The provider receives the whole torrent, which may include an entire season. Check your provider’s transfers on your PC and download the files there when ready.
- **Download to TV** saves a video file for the current profile. **Downloads** appears in the TV menu once this profile has a saved video. Open it to play or delete files and manage further transfers. Before travelling, wait for **Play** to appear and test playback with Wi-Fi off. A streaming playlist or external player link cannot be saved as a single video. If a transfer is interrupted, start it again from Sources.

## Media servers

Open **Settings → Content & Discovery → Media servers**. Under **Add server**, choose your server type.

| Server | How to connect |
| --- | --- |
| Jellyfin or Emby | Enter the full server address including scheme and port, then the server username and password. |
| Plex | Use the displayed code at [plex.tv/link](https://plex.tv/link), choose a reachable server and select the Plex Home user if asked. |
| Silo | Enter the address you use in a browser. Approve the code from a signed-in device or use password sign-in if offered. Choose the server profile. |

Open the connection, turn on **Enabled** and choose **Libraries**. Selected movie and series libraries appear in Home, Search and stream results. Use **Refresh libraries** after changing server access. If a title buffers, check whether the server reports direct play, direct stream or transcoding.

- **Use addon metadata** opens the matched catalogue details and lets you save the title to the regular library. If numbering or IDs disagree, turn it off and open the server's own entry.
- **Import watch progress** brings watched marks and in-progress titles into Continue Watching. Server playback can resume from the server even with import off.

### Stash

1. On the same local network as the server, choose **Settings → Content & Discovery → Media servers → Stash (LAN)**. Enter the LAN hostname or local IP with scheme and port, for example `https://media.home.arpa:9999`. Use your server's actual address and prefer HTTPS.
2. Select **Username and password**, **API key** (from Stash's **Settings → Security**) or **No sign-in** if your server permits it. Choose **Connect**. ReSeq keeps the connection on this device for the current profile.
3. Choose **Open Stash library**. Browse **Scenes**, **Performers**, **Studios** or **Tags**. Search within a section and use **Next** or **Previous** to page through it. On a scene, press **OK** for the summary, credits and playback options, or **hold OK** to play directly.
4. Press **OK** to pause or resume, **Left/Right** to seek ten seconds when supported and **Up/Down** to show controls. You can also control playback from a [paired phone](#reseq-connect). The phone sees a session labelled **Stash**. Scenes stay out of the playback queue. Use **Connection** to edit or remove the saved login. Removing it leaves the server files intact.

### Private Home

In **Content & Discovery → Addons → Private Home**, set and confirm a four-digit PIN. Choose **Add privately** for a new manifest. **Make private** on an existing source removes it from the regular list, **including profiles sharing that list**. Earlier history and tracker entries remain.

Browse and play direct streams inside Private Home. Private playback skips ReSeq history, Continue Watching and tracker updates. External players and torrents are disabled here. Providers still receive requests. If Direct Usenet is ready, opening a title can send a search to your indexers. Choose **Usenet · Manual** before opening titles to stop automatic searches for this session. See [private searches](docs/private-home-usenet.md).

Use **Lock and exit** when finished. **Make public** returns the add-on to regular discovery and sync. A Private Home PIN is separate from the profile PIN and IPTV parental controls.

## Direct Usenet

Use **Settings → Integrations → Usenet**. An **indexer** searches for listings. An **NNTP provider** supplies the data for playback. To search directly you need both. An add-on can also return a Usenet listing without a built-in indexer search.

1. Select **Add NNTP provider**. Enter the host, port, TLS setting, username, password and connection allowance from your account. Choose **Test provider**, then **Save**. For a local server, enable **Allow self-hosted servers**.
2. Choose **Add Newznab indexer**. Enter its URL, API path and API key. **Test indexer**, save and enable it. **Set up from phone** lets you enter both sets of credentials using a QR code. Use a trusted LAN because this page uses local HTTP. Saves apply immediately. Close the QR screen when finished.
3. Turn on **Search built-in indexers** and review the notice. Searches use your accounts and quotas. Try a known title and look for **Direct Usenet** in Sources.
4. For multiple entries, set **Priority** from 1 (highest) to 5. **Move up/down** reorders entries within a priority. Providers at the same level share work. Lower levels can supply missing data. For indexers, enable **Search lower priorities only as fallback** to save requests.
5. Under **Search results**, choose a sorting profile, set preferred language, resolution, age, size, bitrate and result limits, then preview **Edit sorting rules**. Try relaxing filters before increasing the fetch limit. **Automatic** search tries identifiers first, **Forced Query** uses text and **Both** combines them.
6. Use **Tune connections** within the account allowance. **Playback and engine** controls the overall connection cap, prefetch, cache and retries. **Diagnostics** separates indexer searches and quota errors from provider speed and missing data. **AVAILABLE** and **UNAVAILABLE** reflect previous playback attempts. **Show available releases first** promotes known working results.

For a title or filename search, open **Search → Search Usenet**. Choose all enabled indexers or select individual ones, including NZBIndex if enabled. Hold OK on a result to download the video. [Search and download instructions](BUILT_IN_USENET.md#search-usenet)

For display changes, open **IPTV and Usenet stream format**, edit the name and description templates and check the preview. Use **Restore Default** to undo the formatting. The indexers appear together in one **Direct Usenet** group. [Move that group](#reorder-sources), [opt into each autoplay stage](#three-autoplay-priorities) and [sync its credentials with Google Drive](#google-drive-backup-and-sync).

## Reorder sources

**Settings → Content & Discovery → Addons → Sources** controls the order you see when you open a movie or episode. This works in both Essential and Advanced.

1. Find the entry and select its **reorder icon**.
2. Press **Up** or **Down** to move it. Press **OK** to save the position. Repeat for each add-on, individual IPTV movie/series playlist, **Direct Usenet** and **Streaming apps**.
3. Open a title with results from several sources to check the order. A group needs a matching result to appear. Switching off an IPTV source here leaves its live guide and standalone On Demand browser in place.

ReSeq saves this order on the device. Add-on refreshes keep your positions, including temporarily unavailable entries. With **ReSeq Cloud** enabled, each profile that manages its own add-ons also shares its saved order across devices. ReSeq matches add-ons by address fingerprint, playlists by ID and built-in sources by stable identifiers. Restoring positions never installs an add-on or changes which sources are enabled. While Google Drive is connected, ReSeq also saves the order separately for this installation and profile, even with automatic setup sync off. After an in-place update, ReSeq checks that copy at startup. Changes made offline take priority when the device reconnects. Clearing app storage or reinstalling creates a new device ID.

| If you want to change… | Use |
| --- | --- |
| Where a source appears in the manual picker | **Addons → Sources** |
| Which source can start automatically | **Playback → Stream Selection** |
| The order of individual app shortcuts | Hold **OK** on an app on Home and move it |
| The position of the whole Apps row or an add-on catalogue | **Addons → Reorder Home rows** |
| The order of Usenet results inside their group | **Integrations → Usenet → Search results** |
| Which type of search result appears first | **IPTV → Integration → Search Results Order** |

### Streaming app filters

Enable **Settings → Launcher → Streaming apps**. The built-in availability lookup sends the IMDb ID and, for TV, episode numbers to WatchHub. Its results depend on region and provider coverage. Use the country and service choices to narrow offers. A country filter cannot change what your account can play.

Open **Streaming app filters** from Launcher or the Streaming apps card in Addons.

- **Hide rentals and purchases** also hides pay-per-view, unknown prices and mixed listings. **Include mixed offers** brings back entries with a free or subscription option alongside a charge.
- **Only my subscriptions** uses your selections in place of the general service switches. Select each subscription and channel separately. An empty selection shows no subscription offers.
- Choose an offer manually. ReSeq cannot check your plan. Confirm the price and episode in the provider's app, especially if it opens the series page. An app you installed separately as an add-on has its own controls.

## Three autoplay priorities

Open **Settings → Playback → Stream Selection → Auto Stream Selection**. Choose **Auto-play first source** or **Auto-play regex match**. For regex, choose a preset or enter a pattern such as `1080p|2160p` to match either label. **Manual** opens the picker for your selection.

| Priority | What to set | When it plays |
| --- | --- | --- |
| **1. Immediate** | Turn on **Immediate autoplay** and choose **Immediate Add-ons**. Set **IPTV On Demand** and **Direct Usenet** separately if wanted. | After a selected source returns a playable result, ReSeq allows half a second for its results to settle. This stage bypasses the timed stage's restrictions and regex. |
| **2. Timed autoplay** | Set **Approved-source wait**. Enable add-ons (includes media servers), plugins, IPTV On Demand or Direct Usenet. Narrow **Allowed Add-ons** and **Allowed Plugins** as needed. | ReSeq picks an eligible match when the search finishes or the wait expires. **Instant** takes the first eligible response. The regex applies here. |
| **3. Fallback** | Enable **Any-source fallback** and set **Fallback after** to a later time. Check the separate IPTV and Direct Usenet switches here too. | If the earlier stages fail, you can choose manually during the countdown. At expiry, any playable add-on, plugin or server result can qualify, even outside the timed list or regex. |

**Example.** You want a favourite source immediately, approved 1080p results after 10 seconds, then a wider choice at 30 seconds. Select the favourite in Immediate, use the 1080p regex preset and a 10-second approved wait, then set fallback to 30 seconds. **Both timers start with the search**, so the picker has 20 seconds left at the 10-second mark.

For strict matching, turn off Immediate and Fallback. **Unlimited** disables timed fallback. **Cancel autoplay** keeps results open for manual selection. Selecting a source or leaving also cancels the countdown. Streaming app offers always require a manual choice.

**Reuse Last Link** can reopen a saved link before a new search. Set its cache duration or turn it off while testing. **Fallback to next matching source on failure** covers a different situation, when a chosen stream fails to start. Set how many sources to try and how long to give each one. See [Up Next](#player-settings) for episode continuation.

[Back to contents](#contents)

## Search and Library

Use **Search** for a title you know. Try voice input if your remote supports it. Browse the separate result rows for catalogues, servers, apps, channels and On Demand. **Discover** lets you browse a catalogue by type and genre. If it's missing, check **Settings → Layout → Sidebar & Navigation** for its visibility and location in the side panel or Search.

Open **Details** to see a synopsis, trailers, cast, seasons and available actions. Save a title to **Library**, then filter or sort there. For a series, select a season and episode. Hold **OK** for episode actions. If a server title cannot be saved to your regular library, check **Use addon metadata** in [Media servers](#media-servers). For lists from another service, check [Library Source](#tracking-and-ratings).

## TMDB and AI keys

| What you want to do | What the active profile needs |
| --- | --- |
| Browse installed catalogues, shuffle a series or make a saved TV Mix | No personal AI or TMDB key required |
| Use Advanced Discover filters or FlickPick's Discover catalogue | TMDB API key |
| Describe a mood across the catalogue or use **In your own words** | TMDB key and one AI provider key |
| Rank an existing FlickPick list by mood, refine a catalogue TV Mix or ask for sports assistance | One AI provider key |
| Change episode numbering to a TVDB order | [TheTVDB v4 key](#thetvdb-episode-order) |

**Set up TMDB.** Sign in to TMDB in a desktop browser and request a key under [account settings → API](https://www.themoviedb.org/settings/api). See [TMDB's registration guide](https://developer.themoviedb.org/docs/getting-started). Copy the **32-character API key**. The longer **API Read Access Token** won't work here.

1. On the profile that will use it, open **Settings → Integrations → TMDB → TMDB API key**. Enter the key, save and look for **Configured**.
2. Optionally enable **TMDB Enrichment** and choose a language. Decide which details to replace or add, such as artwork, credits, networks, episodes, season posters, collections and similar titles. Modern Home and Continue Watching have separate enrichment switches.
3. Open **Discover → Advanced Discover**, select Movies and a genre, then **Show results**. This checks the key without an AI request.

**Set up AI.** Create an API key with one provider using [Google AI Studio for Gemini](https://aistudio.google.com/apikey), [Claude Console](https://platform.claude.com/docs/en/get-started), [OpenAI](https://platform.openai.com/api-keys) or [Grok](https://docs.x.ai/developers/quickstart). Check API access, credits and spending limits separately from any chat subscription.

Open **Settings → Content & Discovery → AI provider and key**. Choose the matching provider, enter its key and select **Use**. The profile can keep a key for each provider. Switch here to change which one receives requests. Never paste your key into a search prompt or issue report.

The selected provider receives your prompt and the information needed for that task, such as eligible movie names and years, a shortlist of shows or fixture and programme text. Sports verification can use paid web search. Browsing the returned recommendations doesn't make another AI request.

### Advanced Discover

1. Open **Discover → Advanced Discover** and choose movies or TV. For example, to find a short mystery film, include Mystery, exclude Horror, set a maximum runtime of 100 minutes and sort by rating. Add a vote minimum to avoid ranking a single review too highly.
2. **Title terms** search names. **TMDB keywords** search tags. Separate terms with commas and choose **OR** for any or **AND** for every term. Quotes match a whole word or phrase in a title, or a complete keyword tag. Included genres have their own any/all choice.
3. Narrow by release or first-air dates, original language, votes, rating and runtime. TV uses episode runtime and has a series status filter. Movie certification uses a country and **exact** age rating. It isn't a parental lock. **Hide watched** uses the profile's available history and hides fully watched series.
4. Choose **Show results** after changing filters. **Load another page** can reveal more matches. Use **Save discovery** to name the filters and sort order. Reopen them from **Saved discoveries**, update the saved search or save a new one.

**For a recommendation in plain language**, select **In your own words** and type or dictate something like *A gentle mystery set in a seaside town, with very little violence*. ReSeq checks the suggested titles and years against TMDB and shows the reasons. Use explicit filters for hard limits, then **Show results** to narrow those suggestions. Saved discoveries retain the recommendations and reasons. **Reset** returns to regular discovery.

Choose **Save results** to keep the titles currently loaded after filtering. All start selected. Deselect any you want to leave out, then edit the suggested name if needed.

- **Create catalog** gives the selection its own poster row on Home. Turn off **Show on Home** to hide that row from Home. Use **Add to existing catalog** to extend a movie or series catalog without repeating titles. Manage it under **Library → Custom catalogs** or change its position in **Reorder Home Catalogs**.
- New AI catalogs appear automatically in **Shows** for series or **Movies** for films on TV, whether you save a fixed list or a live one. Turning off **Show on Home** leaves the matching section intact. Use the TV layout settings for Shows or Movies to hide or reorder the list there.
- For results from **In your own words**, choose **Create catalog** and turn on **Live catalog**. Choose **Daily**, **Weekly** (the default), or **Every 30 days**. A live catalog repeats your original prompt with the profile’s current AI provider and reapplies the discovery filters. Scheduled refreshes use AI quota. ReSeq checks while open and catches up when you return.
- Use **Library → Custom catalogs** to see the prompt and last update, change the interval, pause or resume updates, or **Refresh now**. New results replace earlier suggestions in the same Home row. Titles you deselect or remove stay excluded, and titles you add manually stay in the catalog. If a refresh fails or finds no eligible matches, ReSeq keeps the old list.
- For temporary errors such as Gemini HTTP 503, **Custom catalogs** shows the next retry. ReSeq waits 5 seconds, then 10 minutes, 30 minutes, an hour and finally 6 hours between attempts. It respects longer provider delays and skips the quick retry for quota or access errors. The retry schedule syncs with the catalog. A successful update returns to your chosen interval.
- Live catalogs sync the prompt and schedule with your Nuvio profile. A signed-in device needs cloud sync, AI and TMDB access to run a refresh. Other devices can show the synced results without those API keys. Guest refreshes run on the device that saved the catalog.
- **Save as TV Mix** is available for series. Choose a mix mode, then **Save** or **Save & play** to open the episode preview. **Play as TV Mix** still starts a temporary session on TV.
- **Save discovery** keeps the search and filters. Turn on **Sync new search and prompt with Nuvio** to share a new saved search with your other ReSeq devices.

Sign in with the same Nuvio account and profile on both devices to sync custom catalogs and new Advanced Discover mixes. Both devices need a ReSeq build with this feature. Changes are cached offline and retried when the app is open. Guest catalogs stay on that device. Existing mixes and local saved searches keep their previous storage.

Send movie results to **FlickPick** for one choice.

### FlickPick

Open **FlickPick** in the side menu when you want one movie.

- **Discover** starts with unwatched movies. Press a genre repeatedly to cycle through any, required, excluded and clear. Set an era or custom dates, keywords and a maximum age rating if desired. **Play** draws a movie, starting with higher-rated, well-reviewed titles and relaxing those minimums if needed.
- **From a list** lets you choose saved movies or an available movie list. Try this when the choice should come from your own shortlist.
- **Pick for my mood** ranks films from the catalogue or selected list. For a list, the provider receives eligible names and years in one request. Choose a smaller list if prompted. Better matches have a higher chance of being drawn. Enable **Include watched movies** for favourites.

Open **Details** before playing, or **Back to list** to see the ranked mood results. **Reset** clears filters and mood results. If nothing qualifies, check watched status, certification and excluded genres.

### TV Mix

**For one show**, use **Shuffle** on its details page. Pick all or unwatched episodes, preview the choice and select **Play episode** or **Shuffle again**. **Stop shuffle** restores normal sequencing. If the option is missing, enable **Settings → Layout → Detail Page → Shuffle**.

**For a saved mix of shows**

1. Hold **OK** on a series in Home, Search, discovery or Library. Choose **Add to mix**, create a named mix or select an existing one. Repeat with more shows.
2. Find the **TV Mix** row on Home. Open the mix to preview an episode. **Remix** redraws it without playing. **Play** uses your usual source and player choices.
3. In **Manage mix**, change **Mix default** or select a show's own mode. For example, shuffle all episodes of a familiar comedy and set a new drama to **In order**. The mix randomly chooses a show first. In order follows that show's sequence, while **Shuffle (unwatched only)** skips watched episodes.
4. Use the same menu to rename the mix, remove a show or delete the mix. Saved mixes belong to the profile and can travel via [Google Drive](#google-drive-backup-and-sync).

**For a one-off mix**, hold **OK** on a series poster in a catalogue, **See All**, collection or Advanced Discover results. Choose **Play as TV Mix → Start mix**. Load more titles first to widen the pool. **Refine with AI** can narrow up to 24 candidates. Change **Mix mode** on the preview. This session ends when you leave or switch profiles and creates no saved row.

When an episode finishes naturally, the mix continues with autoplay or asks **Continue mix?** Choose **Yes**, **No** or **Remix**. **Back** ends playback. If a show has no playable results at the fallback deadline, the mix can try another show without marking the skipped episode watched. An external player must report completion for continuation to work.

[Back to contents](#contents)

## TheTVDB episode order

Use this when your files follow a different season or episode sequence from the default catalogue.

1. Obtain a [TheTVDB API v4 key](https://thetvdb.com/api-information) with the appropriate access. A subscription or licence may be required.
2. On the intended profile, open **Settings → Integrations → TheTVDB**. Enter the key, save and select **Test connection**.
3. Open the series and choose **Episode order**. **Default / Metadata Provider** works without a key. **TVDB Standard / Aired**, DVD, absolute and alternate orders depend on the series. Choose the order whose episode names match your source.

If the selected order puts an episode at **S05E03** and the aired order puts it at **S05E02**, a normal add-on search requests **S05E03**. Check the returned edition. IPTV matching can use the episode identity to find a differently numbered copy. Tracking uses verified underlying identities where available.

For split or combined episodes ReSeq uses known runtimes or estimates proportional boundaries. Local resume keeps the video position. A different cut or another device can resume at a slightly different point. Ambiguous mappings can limit tracking. Select **Default / Metadata Provider** to revert that show.

Metadata provided by [TheTVDB](https://thetvdb.com). Please consider contributing missing information or subscribing.

## Tracking and ratings

1. Go to **Settings → Tracking → Accounts**. Choose Trakt, Simkl or MDBList, follow the displayed authorisation instructions and return to verify the account name. Repeat on each intended profile.
2. In **Sources**, set **Library Source** for saved lists and **Watch Progress** for watched indicators and Continue Watching. These can differ. Choose **Nuvio Library** or **Nuvio Sync** where offered to use the corresponding Nuvio data. Set **Continue Watching Window** for how far back to look.
3. Select a **More Like This** source. Where offered, set Trakt comments, anime ID preference, Simkl watched threshold and rewatch tracking, or choose which MDBList library lists appear.
4. Under **Ratings**, choose a compatible service, **All connected trackers** or **Off**. Use **Rate** on Details and check the destination shown. Choose MDBList for **Rate episode**. Removing a rating and removing a watch are separate actions. Simkl may add a newly rated title to a list. Enable **Prompt to rate after watching** in Playback for completed movies.

For *public scores* on posters and the hero, use **Settings → Integrations → MDBList Ratings**. Use a connected account or API key, enable ratings, select sources and reorder them.

### Tracking external apps

In **Settings → Tracking → External apps**, select a supported installed app for this profile. Enable **Ask who is watching** on shared TVs. Grant **ReSeq Now Playing** notification access for media session information. Review allowed tracking add-ons and choose a mode for each connected tracker.

| Mode | What happens |
| --- | --- |
| **Track on this TV** | Send verified progress and confirmed watches to that tracker. |
| **Already synced elsewhere** | Refresh history when another service already sends the watch. This helps avoid duplicates. |
| **Off** | Skip this tracker for the external app. Regular ReSeq playback settings stay unchanged. |

**Use all eligible trackers** resets per-tracker overrides. Starting an app alone never counts as a watch. Some apps provide controls without identifying the episode. Return to Sources or Home, check the title and episode, correct them if needed and choose **Mark watched** or **Discard**. Review pending failures under External apps before retrying. The provider controls the exact resume position.

### Continue Watching

Go to **Settings → Layout → Continue Watching** to show the row, choose poster or episode art, blur unwatched previews, change sorting and set what **OK** opens. You can separate upcoming titles and include unaired episodes. **Up Next From Furthest Episode** follows the furthest watched episode. Switch it off for a rewatch based on your most recent episode.

Hold **OK** on a card or episode for available progress and watched actions. For a half-finished episode, choose **Remove partial watch** to clear the resume point. If sync is pending, wait for it to finish before checking another device. Check which profile and service a removal affects before confirming. Clearing a partial position, hiding an item and removing a recorded watch have different effects. Use **Undo** straight away if offered. If an unexpected title returns, check **Watch Progress** and any server importing progress.

[Back to contents](#contents)

## IPTV setup

Open **Settings → IPTV → Setup → Playlists & Guides**. Use the details issued for your account. You only need one of the following.

| Choose | Enter | Guide and video options |
| --- | --- | --- |
| **Add M3U Playlist** | Name, playlist URL and optional user agent | Use a linked guide if supplied, or add XMLTV below. After saving, **Edit playlist** to opt into movies and series. |
| **Add Xtream Codes Login** | Name, server URL including port, username and password | Select **Include TV channels** and/or **Include movies & series (On Demand)**. Load the built-in guide where available. |
| **Add Stalker / Ministra Portal** | Portal URL and provider-authorised MAC address | Enter login, serial and device IDs only if your provider requires them. Select channels and/or On Demand. Guide and archive support vary by portal. |
| **Add channels from an add-on** | Choose a compatible live channel list from an enabled add-on | **Add all channels** follows the whole list, including new channels. **Select individual channels** lets you search by name or group, tick channels and save. |

Under **Add-on channels**, each installed add-on appears as one playlist in the guide. Each imported catalogue is a group within that playlist. To change a group later, open its catalogue and select **Choose channels**. ReSeq remembers your selection across updates. On TV, press Right from a channel to reach **Save**.

You can also hold **OK** on a channel in a compatible Home row or its full catalogue and choose **Add to Live TV**. On mobile, long-press the channel. Open **Live TV → My Channels** to see picks from different add-ons together. The playlist is shared across profiles, while the group belongs to the active profile. Removing a channel from the group leaves the playlist intact. Keep the add-on enabled for playback and guide updates. Event-only lists are unsupported.

1. For a separate programme guide, open **TV Guides (EPG) → Add EPG Source** and enter the XMLTV URL. A playlist supplies the channels. The electronic programme guide supplies their schedules.
2. Choose **Update Everything Now**, then open **Live TV**. Large lists can take several minutes. Set separate refresh intervals for playlists and guides. **Update Playlists When Nuvio Opens** also checks on return.
3. If a channel plays but has the wrong listings, hold **OK** on it, choose **Assign EPG** and select the right guide channel. Left returns to the channel list. Highlight another channel and press Right to enter the panel again. Press Back to apply your changes. Choose **Automatic** to undo a manual match. If every listing is early or late, check the TV time zone and **EPG time shift**.
4. Under **Setup**, use **Channel Name Cleanup** for repeated prefixes or suffixes. For parental controls set a 4–8 digit PIN, then hold **OK** on a group and choose **Lock with PIN**. Check the locked groups yourself. Automatic locking depends on names.

### Live TV guide

| Action | Remote or setting |
| --- | --- |
| Browse | Move left to the group list. Choose a playlist, group, favourites or Search. Move across the programme grid for earlier and later shows. Press **OK** to select. |
| Edit a channel | Hold **OK** for favourites, groups, guide assignment, visibility, **Manage channel order** or a move to the top or bottom. For custom ordering, switch away from alphabetical sorting if prompted. |
| Edit a group | Hold **OK** to rename, reorder, hide or create a group. **Sports Hub only** keeps channels available for games while hiding them in the guide. **Hide from guide and Sports Hub** excludes them from both. Restore entries under **Setup → Hidden Channels / Hidden Groups**. |
| Inspect a programme | Hold **OK** for **Program info**, **Find & stream** in ReSeq or **Remind me** for an upcoming show. Return to the same menu to cancel. |
| Return to the last channel | At the live point in full screen, tap **Right** to highlight the recent channel, then **OK** to tune. Hold **Right** to switch directly. During catch-up or while rewound, Right skips forward. |

**Settings → IPTV** separates the rest of the controls by task.

- **Setup** also controls built-in groups, grouping by playlist, counts and numbering within each group.
- **Guide** controls preview, info panel, posters, channel names and numbers, row size, time format, programme details, highlights and quality badges. Adjust the days kept, manage reminders and reduce storage by dropping descriptions.
- **Playback** controls opening on the last group or in full screen, channel surfing, the overlay, keeping the channel list open, up/down behaviour, info banner and clock. Set captions, audio passthrough, frame-rate switching, automatic reconnection and backup-channel switching here. Check the guide update setting if refreshes pause during viewing.
- **Integration** controls the start page, side menu, search categories and their order. Enable **Live TV Row on the Home Screen**, choose a group and return to Home. Press **Up** above the top row to reveal it. Choose whether **OK** opens the guide, and whether cards show the next programme.

### On Demand

Enable **Include movies & series (On Demand)** on the playlist. In **IPTV → On Demand**, enable the provider and choose **Update Movies & Series Now**. Under **Import and storage options**, select movies, series and categories, or use the reduced storage option if you only need source matching. Check **IPTV storage and cleanup** before importing a large catalogue.

- Select **Open IPTV On Demand library** in **IPTV → On Demand** to browse the provider directly. **Merge Duplicates** groups copies so you can choose a version at playback. **Show Hidden Categories** restores hidden categories.
- **Play from regular Details** by enabling **IPTV → Integration → On Demand in Streams**. Check the individual playlist switch and its [position in Sources](#reorder-sources). For automatic selection, enable IPTV in each desired [autoplay stage](#three-autoplay-priorities).
- If a title appears only in the provider browser, check its year, title and episode identity. ReSeq skips ambiguous matches and conflicting IDs. You can still play the provider copy directly.

### Recording and catch-up

1. In **IPTV → Playback → Recordings**, choose **Save Recordings To** and check free space on the TV or mounted USB drive. Set **Start Recording Early** and **Keep Recording After** to allow for schedule changes. Review any old-recording cleanup option before enabling it.
2. Hold **OK** on a current or future programme and choose **Record** or **Record series** where available. For a channel without reliable listings, choose **Schedule a recording…** and set the times. Check the schedule in **Open Recordings**. Use the programme menu to cancel or stop. Leave the TV box powered, online and connected to the drive.
3. Open **Recordings** to play or delete saved programmes. The side-menu shortcut depends on the display setting and available recordings. A recording and a second live channel may use two provider connections.

**Pause and Rewind Live TV** uses temporary local storage. **Rewind Anytime** keeps a rolling buffer on the recording drive. Changing channel or leaving Live TV discards it. **Catch-up** uses the provider's archive. Select an eligible past programme to play it, or choose **Save to Recordings** if offered. Adjust catch-up time shift or HLS preference if supported. Keeping more past guide days does not extend the provider's archive.

### Multiview

Choose **Multiview** beside the guide gear or hold **OK** on a channel and open it in Multiview. Choose a layout, select a pane and use **Channels** to fill it. Select a playing pane for sound. Hold **OK** to zoom it while the others play silently. **Stop playback** clears the panes. **Back** returns to the guide.

The layout picker shows the device limit, up to four panes. Each feed needs bandwidth, a video decoder and an available connection. If a pane fails, try fewer channels or lower-resolution feeds and check the provider's simultaneous connection allowance.

## Sports Hub

1. Open **Sports → Choose Sports** to see **Sports filters & settings**. Set **Region** and enable the sports, categories and competitions you want. Check parent categories if a league disappears.
2. Choose **Follow Teams & Leagues** for **My Sports**. Visibility filters alone do not follow teams. Use the date strip, **All Events**, **TV Now**, **Locals** where available or a followed team to find a fixture. Choose **Tables** for standings. Where covered, open match details for scores, statistics and tables.
3. Open a fixture to compare matching channels, regions and qualities or results from enabled sports add-ons. Hold **OK** on a game to try playback quickly. Select the preview to expand it. If the suggested channel is wrong, open **Fix Channel** and choose the correct one. Finished games may have catch-up, replays or highlights.
4. For optional help, [configure AI](#tmdb-and-ai-keys). **AI guide matching** looks for channels for known fixtures. **Verify missing guide events** checks public schedules for events found only in listings. Use **Ask AI** for an individual coverage check. Requests are limited and suggestions can be wrong.

**LIVE** means the underlying fixture is confirmed live. **ON AIR** means a listing is airing now. **REPLAY** identifies a repeat. A channel match alone cannot verify a live event. If a game is missing, check filters, region, guide times and group visibility before refreshing. The [public sports feed](https://abbaskip.github.io/Nuvio-ReSeq/sports-base.json) supplies fixture data. Matching to your own guide happens on the device. Coverage and live scores vary by competition.

### Calendar

Open **Calendar** and switch between **Day**, **Week** and **Month**. Choose **Today** to return, or filter **All**, **Shows**, **Movies** and **Sports**. Check the displayed time zone. Saved and in-progress series can show first airings. Saved movies can show separate cinema, digital and disc dates. A release date does not guarantee a playable source.

Hold **OK** on **Sports** to choose **My Sports**, **Custom** or **All enabled events**. Select **Custom** to browse the catalogue and build a separate list for this profile. Pick individual teams without selecting their league, or select a whole sport or competition for all its events. Press **OK** on an entry in the top bar to remove it. Leave the list empty to hide sports from Calendar.

Changes save automatically and leave **My Sports** alone. Select **Custom** again to edit your list, even after switching to another mode. Sports filters in Sports Hub still apply.

**Channel TBC** means the fixture has no confirmed channel yet. Use **Refresh** after playback if schedule checks paused.

[Back to contents](#contents)

## Player settings

During playback, press **OK** for controls. Use the timeline to seek, the audio and subtitle menus to switch tracks or adjust delay, and the available buttons for speed, aspect ratio, chapters, episodes, stream details, a different source or player engine. Controls depend on the file and player. An external player uses its own controls and may return less progress information.

In **Settings → Playback**, use Advanced mode for the full set. Start with defaults and change one setting at a time on a known title.

| Section | What to set and when |
| --- | --- |
| **Player** | Choose **Internal**, **External** or **Ask every time**. Internal offers automatic choice, ExoPlayer and libmpv. If a file fails at startup, try engine switching. Release the decoder in the background if other apps struggle. For an external player, choose the app and whether to forward subtitles and skip timestamps. |
| **Stream Selection** | Choose [manual or automatic sources](#three-autoplay-priorities), link reuse, preload and startup failure handling. Preloading can contact sources before the episode ends. |
| **Up Next** | Enable **Auto-play Next Episode** to continue a series. Prefer the same binge group to keep a consistent set of releases, then choose whether to fall back if it fails. Set the percentage or minutes before the end when outro timing is missing. Adjust post-play recommendations and movie timing separately. |
| **Skip Segments** | Turn on the skip button or automatic skipping for the intro, recap, outro or end credits. Timestamps must be available. For supported anime, open **Integrations → Anime-Skip**, enter a client ID and enable it. |
| **Seek Thumbnails** | Choose when previews are made, whether to include 4K/HDR and how much storage to use. On slower TVs choose **Only When Paused or Seeking** or clear saved previews. For **Seekr only**, configure the service key. Previews also work on supported recordings, catch-up and buffered live TV. Torrent, DASH and protected streams lack previews. |
| **Player Interface** | Adjust loading and pause overlays, the clock, content warnings and chapter titles. For stream badges, use **Layout → Streams**. |
| **Audio** | Set primary and secondary languages, original-language preference, delay, silence skipping and Night Mode. To downmix to fewer speakers, choose **Prefer app decoders (FFmpeg)** and enable downmix. Passthrough audio bypasses app mixing. Check receiver support before using tunnelling or AC-3 transcoding. |
| **Subtitles** | Set preferred and secondary languages, forced tracks, SDH cleanup and preferred-only filtering. Style text, outline and background in **Subtitle Appearance**. HDR brightness and style can differ. For styled ASS/SSA subtitles, try libass and adjust render mode or resolution. |
| **Video** | Set frame-rate and resolution matching. A brief blank screen during a mode change can be normal. Start with automatic Dolby Vision handling. For incompatible displays try the HDR10 base layer when available. Conversion, HDR10+ metadata, black bars and MPV hardware decoding are device-specific. |
| **Buffer & Network** | Adjust initial, minimum, maximum, rebuffer and back buffer durations, memory budget and VOD disk cache. Test parallel connections and chunk size against a single connection. Larger buffers and more connections use resources and can slow startup. |
| **P2P Streaming** | Off by default. Only Playback settings can enable local torrent playback. Turning it off stops active local torrents, including streams being cast. Peers may see your network address during P2P playback. Use only for authorised material. Select a profile, memory-only or disk cache, and stats visibility. Stop playback before clearing inactive data. |

**Subtitle timing.** For a constant offset, adjust subtitle delay in the player. For an add-on subtitle track, try **Auto Sync Subtitles**, tune tolerance or use a thorough search. **Sync subtitles to audio** can use speech detection if matching fails. The optional English speech model matches English dialogue and external English subtitles. Reduce audio sampling or delete the model if playback struggles.

### Playback queue

From a supported title, episode or source, choose **Play next** to put it first or **Add to queue** to append it. Open **Library → Playback queue** or use the queue icon in the player’s bottom bar. Choose **Start queue**, move items with **Up** and **Down**, **Remove** one or **Clear queue**. The queue belongs to the active profile.

A queued movie can interrupt a series or mix and leave it available to continue afterwards. Tuning live TV can pause the queue. Choose **Resume queue** when ready. For a failed entry, try **Retry playback**, **Choose another source**, **Skip entry** or **Resume previous item**. The destination device needs a working source.

### ReSeq Connect

1. Install a compatible [ReSeq Mobile](docs/reseq-mobile.md) build. Put phone and TV on the same local network. Ethernet on the TV is fine. Sign into the same Nuvio account and unlock the matching profile on both devices.
2. On the TV, open **Settings → Launcher** and scroll to **ReSeq Connect**. On the phone, tap the **Connect** (Cast) icon and pick the TV under **Select a device**. If the TV is missing, choose **Enter TV address**, copy the full **TV address** including the port and tap **Connect to address**. Verify the pairing prompt on the TV and choose **Allow phone**.
3. On mobile choose **Play on** the TV, **Play next**, **Add to queue** or **Play locally**. Use **Open TV remote** for navigation. Choose Google Cast separately for a Cast receiver. ReSeq Connect uses the TV's own sources and queue.
4. For other apps, go to **ReSeq Connect · Control other apps** in **Settings → Launcher** on the TV. Choose **Allow cross-app control** only for the intended paired device. This enables a local receiver with a notification. Use the same control to revoke access, or choose **Forget paired devices** to remove pairings.

If automatic discovery stalls, Mobile can still show a paired TV marked **Saved**. Tap it to try its last address. If the TV moved to a new address and discovery is still unavailable, use **Enter TV address** again. **Disconnect** ends the current session and keeps the saved TV for later.

If a TV asks for approval again, select it on your phone and approve the request on the TV. To remove just one pairing, tap the bin beside that TV in **Connect**, check its name and saved address, then choose **Forget TV**. This also works when a saved TV appears nearby without a **Saved** label. Other TVs and profiles stay paired.

| Optional permission | What it enables |
| --- | --- |
| **Phone navigation via Accessibility** | Follow [Accessibility setup](#accessibility) for navigation outside ReSeq. D-pad and OK require Android 13 or later and TV support. You can leave the Home override off. |
| **Now Playing → Grant notification access → ReSeq Now Playing** | Access to Android media sessions. A paired phone can receive the app name, title, playback state, timing, supported controls and public artwork URL. Only the TV launcher displays notification text. ReSeq Connect does not send it to the phone. Apps can restrict available actions. |

Keep these permissions off on shared TVs if those details should stay private. Revoke them from Android Settings. Switching ReSeq profiles does not revoke Android permissions.

### Watch party

When available, sign in and start a video. Choose **Watch together → Start watch party** in the player. Invite friends with the QR code or six-character code. Guests open **Settings → Watch party → Join a watch party** and choose their own playable source. Use matching editions to keep the timeline aligned.

The host can limit playback controls, remove a guest or **End for everyone**. Guests can pause locally, **Catch up** or **Leave party**. This feature is experimental. Keep **Share my stream** off for private links. A shared URL can contain account credentials.

[Back to contents](#contents)

## Home rows and collections

1. Open **Settings → Content & Discovery → Addons → Reorder Home rows**. Show or hide rows, select the one to move, use **Up/Down** and confirm with **OK**. With **Follow addons order** on, move whole add-on blocks. Turn it off to interleave individual catalogues.
2. Use **Apps & recommendations** to choose feeds, then move those rows in the same list. The **TV Mix** row appears after you save a mix. The Live TV strip has its own [Integration controls](#live-tv-guide).
3. In Advanced mode open **Addons → Collections → New Collection**. Name it, add folders and choose sources such as installed catalogues, a TMDB selection or a Trakt list. Save and place the collection on Home. Use the phone editor for longer entries. **Export File** and **Import** transfer collection definitions. Install the referenced add-ons on the destination too.

### Appearance and layout

- **Settings → Appearance** sets the colour theme, custom colours, AMOLED and pure black surfaces, settings style, font, language and ReSeq's own app icon and banner. In **Ambient Mode → Screensaver**, choose catalogue artwork, your own photos, a photo folder or the TV screensaver. For ReSeq slideshows, set **Start After** and use **Preview screensaver**. The TV screensaver uses the device’s own timer. Photo and folder pickers vary by device.
- New profiles start on **Shows** with the top menu. Turn off **Settings → Layout → Top navigation** to use the sidebar. Use **Customize navigation** to show **Home**, reorder sections or choose a **Home button destination** when Home is hidden. Settings stays accessible.
- **Customize navigation → Section rows** lets you choose Home rows, recently watched channels and app recommendations. In **Shows rows** or **Movies rows**, choose a featured collection or catalogue, rotation interval and whether to show only unwatched titles.
- **Settings → Layout → Wallpaper** sets the background for apps, app recommendations and titles without a backdrop. Featured shows and movies keep their own artwork. Choose local artwork, a gallery, a folder, Wikimedia Commons or a public subreddit. Commons includes a preview with photo credits.
- **Layout → Home Layout / Home Content** switches between Modern, Classic and Grid. Choose the large featured area (hero), its catalogues and backdrop, poster labels, ratings, descriptions and whether to hide unreleased titles. **Sidebar & Navigation** controls sidebar style, collapse behaviour and Discover placement.
- **Focused Poster**, **Poster Card** and **Card Depth Effect** control expansion delay, trailer location and sound, size, shape, landscape artwork, glow and badges. **Custom Poster Source** lets you choose where alternate artwork applies. For a quieter Home, turn off trailer autoplay or mute previews.
- **Detail Page** controls episode options, season posters, spoiler blur, ratings, metadata preference, trailers and their delay, subtitles and background playback. **Streams** controls provider labels, badge packs, positioning and separate player badges. Preview imported badge URLs before enabling them.

## ReSeq Cloud sync

Sign in to the same Nuvio account on your TVs and phones. ReSeq Cloud starts automatically, including on devices already signed in after an update. ReSeq loads your Nuvio profiles before syncing their settings. No Google login or extra passphrase is required. On the primary profile, open **Settings → Backup & Sync** to check the status, sync immediately or turn it off. ReSeq remembers that choice on this device for this account.

ReSeq checks for changes while open and syncs TVDB, TMDB and AI keys, Usenet servers and indexers, Tvheadend, playlists (including Xtream), guide sources, mixed source order, Usenet playback, autoplay and debrid preferences. If changes conflict, choose which device or cloud copy to keep. These choices replace the entire synced setup. If you switch accounts, ReSeq pauses before sending playlists or guides left by another account. **Turn off ReSeq Cloud** stops this device and keeps the saved copy. Google Drive backup and sync remain independent. When both are enabled, restored settings can carry over to the other service.

**Your Nuvio server and anyone with access to the account's synced settings can read these credentials.** ReSeq uses a separate settings area on the server. This depends on the server continuing to support it. Keep a separate backup.

## Google Drive backup and sync

**Want a separate Google Drive backup?** After your Nuvio profiles load, connect the same Google account on each device in **Settings → Backup & Sync**. Nuvio restores supported profiles, add-ons, settings, library and progress. Google Drive restores the additional ReSeq settings below. Sign in to OAuth trackers on each device.

Update both devices to a version that supports debrid settings in Drive. Choose **Back Up Now** on the configured device before moving. On the new device, ReSeq checks Drive first, merges compatible settings for matching profile names and IDs, then enables automatic sync. If changes conflict, review the devices before choosing **Restore** to use the saved copy. **Disconnect** stops sync on that device and leaves the files in Drive.

If your only Usenet copy is an older encrypted backup, use **Import older encrypted Usenet backup** with the original passphrase. The next standard sync includes the imported settings.

| Data | How it moves |
| --- | --- |
| Playlists and logins, guide mappings, channel edits, sports preferences and seek preview settings | Standard Drive backup |
| Traditional TV Mixes created from individual shows, per-series Shuffle and TVDB order choices, disabled playlist or built-in choices | Standard Drive backup for matching profiles. |
| Add-ons, IPTV and built-in source order | Separate Drive file per installation, saved automatically while connected. Restoring positions never installs an add-on. |
| Debrid provider priority, Resolve playable links, Cloud library, link preparation limit, name and description templates, media server formatting, filters, result limits and sort order | Standard Drive backup for matching profiles. Older backups without debrid settings leave these choices unchanged. P2P permission stays on each device. |
| TVDB, TMDB, Gemini, connected cloud service, MDBList and Anime-Skip credentials | Supported keys travel in separate private files as part of standard Drive backup. Protect the Google account and file access. Anyone who can read these files can read the keys. |
| Direct Usenet providers and logins, indexer keys, filters, ranking, order, autoplay and playback tuning | Standard Drive backup |
| Tvheadend login, Claude, OpenAI and Grok keys, AI provider choice, Home layout, Private Home URLs and PINs, Stash login | Standard Drive sync for matching profiles |
| OAuth tracker sessions, phone pairing, Android Home and permissions | Set up on each device |

The standard backup uses no backup passphrase. Keep playlist URLs, credential files, pairing codes and backups private. Recordings and playback caches do not move with the settings.

[Back to contents](#contents)

## Settings index

Use this as a map of the TV settings menu. On a secondary profile, return to the primary profile for account and backup controls.

| Settings entry | Where to look |
| --- | --- |
| **Android Settings** | Opens the TV's own settings, including [Accessibility](#accessibility), apps and permissions |
| **Account** · **Profiles** | [Sign-in, sharing, copying settings and PINs](#first-run-and-profiles) |
| **Backup & Sync** | [Google Drive backup and sync](#google-drive-backup-and-sync) |
| **Watch party** | [Join or manage a party](#watch-party) when available |
| **Appearance** · **Layout** | [Theme, artwork, Ambient Mode, posters and trailers](#appearance-and-layout) · [Continue Watching](#continue-watching) |
| **Launcher** | [Home and startup](#launcher) · [App tiles](#apps-and-recommendations) · [Offer filters](#streaming-app-filters) |
| **Content & Discovery** | [Addons and Plugins](#add-ons-and-plugins) · [Row order](#home-rows-and-collections) · [Media servers](#media-servers) · [Stash](#stash) · [AI](#tmdb-and-ai-keys) |
| **Playback** | [Autoplay](#three-autoplay-priorities) · [Engine, tracks, video, buffering and P2P](#player-settings) |
| **IPTV** | [Playlists and EPG](#iptv-setup) · [Guide and integration](#live-tv-guide) · [On Demand](#on-demand) · [Recording](#recording-and-catch-up) |
| **Integrations** | [Connected Services](#add-ons-and-plugins) · [Usenet](#direct-usenet) · [TMDB](#tmdb-and-ai-keys) · [MDBList Ratings](#tracking-and-ratings) · [TheTVDB](#thetvdb-episode-order) · [Anime-Skip](#player-settings) |
| **Tracking** | [Accounts, lists, progress and ratings](#tracking-and-ratings) · [External apps](#tracking-external-apps) |
| **Advanced** | [Experience mode](#first-run-and-profiles), navigation and focus scrolling, image decoding, startup splash, last profile, full exit, crash reporting, playback stats, network tests and cache |
| **About** | [Version and updates](#install-and-update), [problem reports](#troubleshooting), privacy, licences and attribution |

## Troubleshooting

ReSeq can reuse artwork, title details, ratings and episode mappings after a restart. The metadata cache uses up to 48 MiB of app cache space, separate from artwork. Android can reclaim these files, so the next visit may need a fresh download. **Clear cache** leaves local watch history and pending sync changes intact. **Clear storage** removes local app data, including unsynced history.

**Settings → Advanced** has a few useful controls for diagnosing a slow TV.

- Under **Performance & navigation**, try **Fast Horizontal Navigation** for quicker remote repeats or change **Nuvio ReSeq Focus Scrolling** if rows are hard to follow. **RGB565 image decoding** saves memory on some images and restarts the app. **Hardware image decoding** can reduce RAM use but may stutter on slower graphics hardware.
- Under **Startup & exit**, choose the startup splash, **Remember Last Profile** and whether to exit fully on close. On shared TVs, check the profile selected at startup.
- Under **Diagnostics**, **Playback stats overlay** adds a button in stream info for CPU, memory, buffer, bitrate and temperature readings. **Playback issue reports** controls the report buttons. Review **Sentry crash reports** separately for automatic crash reporting.

| Symptom | Try this first |
| --- | --- |
| Missing setting or read-only source list | Check the active profile, whether it shares sources, and **Settings → Advanced** for Essential mode. Some features require a compatible build, account or device. |
| Posters but no Play options | Check for a playback source in [Addons](#add-ons-and-plugins), a selected server library or a completed IPTV catalogue import. Try Manual selection and relax filters. |
| A different copy starts automatically | Check **Reuse Last Link**, the Immediate list, binge group and Fallback. A timed regex alone cannot restrict all three stages. |
| No discovery matches | Check the [TMDB key](#tmdb-and-ai-keys), clear watched and age filters, then load another page. For mood searches check the selected AI account's quota. |
| Empty guide or missing sports channels | Run **Update Everything Now**, verify [EPG assignments](#iptv-setup), region and hidden groups. Wait for the first scan to finish. |
| Buffering, black picture or silent playback | Try another source, internal engine or audio track. Disable frame-rate matching temporarily. Compare **Advanced → Run Speed Test** with **Run Last Played Stream Speed Test** before changing buffers. |
| Old progress persists | Check the tracker and active profile. **Advanced → Clear Continue Watching Cache** refreshes cached data. Review history at the source before deleting a watch. |
| Home button or phone controls stopped working | Recheck [TV navigation](#accessibility), competing Home overrides, the active profile, pairing and [Now Playing access](#reseq-connect). |

For a reproducible problem, use **Settings → About → Send a report to the developer** or **Report a problem with this video** in the player. Review the [report contents](docs/PROBLEM_REPORTS.md) and remove any private details before sharing. The QR link works on the local network while the report is open. Include the device, Android and ReSeq versions, steps and expected result in a [GitHub issue](https://github.com/abbaskip/Nuvio-ReSeq/issues).

[Back to contents](#contents)

<a id="copyright-content-sources-and-independence"></a>

## Content and privacy

Nuvio ReSeq is an independent media player and IPTV integration application. It does not host, supply or distribute movies, series, live broadcasts, IPTV subscriptions or playlists, or bundle third-party addons that supply those playback streams. Users configure their own playback sources.

ReSeq includes predefined Cinemeta metadata (`v3-cinemeta.strem.io`) and OpenSubtitles v3 subtitle (`opensubtitles-v3.strem.io`) addon endpoints. It also uses predefined metadata, trailer and sports-data services, including the project's public sports metadata feed. These are distinct from movie, series and live-channel playback sources. ReSeq is not supplied with an IPTV subscription or playlist. See [privacy and data handling](PRIVACY.md) for external-service disclosures.

Users are responsible for ensuring their use of content sources complies with applicable copyright laws, licensing requirements and provider terms. The project does not endorse or encourage copyright infringement. Sports fixtures, EPG matches and stream results do not establish permission to view or redistribute content.

Stremio-compatible addons and TiviMate-style IPTV functionality describe compatibility and the guide/player experience. ReSeq is not affiliated with, sponsored by or endorsed by Stremio, TiviMate, Trakt, Simkl, MDBList, TheTVDB or other third-party services. Third-party trademarks and service names belong to their respective owners and are used to identify compatibility, integrations and attribution.

[Report a rights concern](docs/RIGHTS.md) about code, assets or other material distributed by this project. These disclosures do not change the [GPLv3 licence](LICENSE) or determine legal liability.

Live TV and Sports incorporate work from [Nuvio + IPTV](https://github.com/homelessbrian/NuvioPlusIPTV). The Stalker protocol implementation incorporates adaptations from [IPTVnator](https://github.com/4gray/iptvnator). See the [MIT notice](NOTICE-IPTVNATOR.md). ESPN, TheSportsDB and sporting-events.org supply public sports metadata. No personal playback subscriptions or AI, TMDB or TVDB keys are included.

## Build from source

<details>
<summary>Developer setup and signing</summary>

Use Android Studio, JDK 21 and the Android SDK. Copy `local.example.properties` to the ignored `local.properties` and supply your own application configuration. Credentials are not included in this repository. For the bundled FFmpeg decoder, a debug build uses the following command.

```sh
./gradlew :app:assembleFullDebug -PuseLocalFfmpegDecoder=false
```

Debug builds have a separate package ID. Signed releases require a private keystore and the `NUVIO_RELEASE_STORE_FILE`, `NUVIO_RELEASE_KEY_ALIAS`, `NUVIO_RELEASE_STORE_PASSWORD` and `NUVIO_RELEASE_KEY_PASSWORD` environment variables (or ignored local properties). Public ReSeq APKs use a permanent release certificate. Build configuration embedded in an APK is extractable. Never supply personal account tokens or confidential backend credentials.

For optional Google Drive support, enable the Drive API and create a **TVs and Limited Input devices** OAuth client. Supply `GOOGLE_DRIVE_CLIENT_ID` and `GOOGLE_DRIVE_CLIENT_SECRET` through ignored local properties or environment variables. This device flow does not use an Android package/signature OAuth registration. Users connect their own Google account. No individual API registration is required. ReSeq uses the limited `drive.file` permission. Google branding verification is pending, so Google may display an unverified-app notice or apply access limits. See [Google's device-flow documentation](https://developers.google.com/identity/protocols/oauth2/limited-input-device). Keep downloaded client configuration outside Git. Installed-app configuration is extractable from an APK.

[Privacy and data handling](PRIVACY.md). Some service authorisation pages may identify the existing Nuvio integration.

</details>

## Credits and licence

Nuvio ReSeq is maintained by [abbaskip](https://github.com/abbaskip). It is based on [Nuvio by Tapframe and contributors](https://github.com/NuvioMedia/NuvioTV), whose work makes this fork possible. Substantial Live TV, EPG, playback, Sports Hub and related code is incorporated and adapted from [Nuvio + IPTV by homelessbrian and contributors](https://github.com/homelessbrian/NuvioPlusIPTV). See [the incorporation and modification notice](NOTICE-IPTV.md). Personal-rating API behaviour was also adapted from [Nuvio Mobile Enhanced](https://github.com/luqmanfadlli/NuvioMobile-Enhanced), using ReSeq’s existing authenticated tracker clients. ReSeq is not an official release of, or endorsed by, these projects.

Source code is distributed under the [GNU General Public License v3.0](LICENSE). Existing third-party notices and in-app licences are retained. TheTVDB, TMDB, Trakt, Simkl, MDBList and other services retain their respective names, data rights and terms. Their use does not imply endorsement.

Nuvio ReSeq uses Trakt but is not endorsed or certified by Trakt.
