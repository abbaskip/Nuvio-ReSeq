# ReSeq Mobile

ReSeq Mobile is a standalone media player for **Android phones and tablets**. Watch from your own media servers, add-ons and IPTV playlists. Download episodes for offline viewing, follow two games in Multiview or send a film to the living room with Google Cast or ReSeq Connect.

[Download ReSeq Mobile](../README.md#reseq-mobile) · [Mobile releases](https://github.com/abbaskip/Nuvio-ReSeq/releases?q=ReSeq+Mobile) · [TV and Mobile features](../README.md#features-on-tv-and-mobile)

## Mobile features

- [Offline downloads](#offline-downloads) · [Chromecast, ReSeq Connect and Watch Party](#casting-and-tv-control)
- [Live TV, Sports Hub, recording and Multiview](#live-tv-and-sports) · [Media servers and add-ons](#get-started)
- [TV Mix, Advanced Discover, Flick Pick and AI suggestions](#find-something-to-watch) · [TheTVDB and tracking](#episode-order-and-tracking)
- [Seek previews and subtitle sync](#player-and-home) · [Cloud and Usenet](#cloud-and-usenet-sources) · [Google Drive](#backup-and-sync)

## Get started

1. Install the **Mobile** APK for Android 7 or later. Choose **ARM64** for a recent 64-bit ARM device or **universal** if unsure. Install updates over the existing Mobile app to keep your settings and downloads.
2. Open **Settings → Content sources**. Choose **Media servers** for Plex, Jellyfin, Emby or Silo, **Catalog sources** for compatible add-ons, or **IPTV sources** for your own playlist. ReSeq supplies catalogue information and subtitles. You supply the playback sources you have permission to use.
3. For a server, select the libraries you want, then open **Library → Server libraries**. For an add-on, find a title in **Search**. For channels, open **Live TV**.

Already use ReSeq TV? [Restore your setup](#backup-and-sync) or [pair your phone](#casting-and-tv-control). You can use Mobile on its own.

## Offline downloads

1. Long-press a Home poster, a title on Details or an episode and choose **Download**. To save a particular version, open **Play manually**, choose the source and download that file.
2. Check **Library → Downloads** or tap the Downloads heading on Home. Wait for the transfer to finish before going offline.
3. Tap the episode as usual. **Play** and **Next Episode** check for a completed copy of that exact movie or episode first. **Play manually** lists it first and lets you choose another version.
4. Finish an episode offline and ReSeq queues the completed watch for your connected trackers. It retries when you reconnect.

Downloads belong to the active profile on this device. Offline, use the info icon beside a download to see saved details and artwork. Home can also show saved Continue Watching cards. Other catalogue rows may need a connection.

Use **Downloads** to cancel a transfer, dismiss a failure, check storage or delete a file. ReSeq stores the original video container in the app’s Movies/ReSeq folder. Progressive files and resolved HTTP video links can be saved. Adaptive playlists and raw torrents need a downloadable file alternative.

## Casting and TV control

| Where you want to watch | What to choose |
| --- | --- |
| A Chromecast or Google Cast receiver | Tap **Cast** in the player or **Play manually** and select the receiver. Open the Cast bar to seek, change tracks or switch sources. Keep the phone on the local network when it serves a download or Usenet video. |
| A TV running ReSeq | Sign in to the same Nuvio account and profile on the same network. Tap **Connect**, select the TV and approve **Allow phone** on the TV. Use **Play next**, **Add to queue** or **Open TV remote**. The TV uses its own sources. [ReSeq Connect setup](../README.md#reseq-connect) |
| Friends’ devices | When available, sign in and start a **Watch Party** from the player. Friends can join under **Library → Watch Party** with the invite code and play a matching edition. This feature is experimental. Keep private playback links to yourself. |

**Chromecast playback.** Movie and episode tracking follows the receiver clock and your selected episode order. Live channels, replay and IPTV on demand skip catalogue tracking. You can seek in on-demand video and catch-up. The receiver determines supported codecs, audio and subtitles.

If the receiver rejects a format, ReSeq can prepare a seekable MP4 on the phone. It copies compatible tracks, converts audio if needed and re-encodes video as a last resort. This takes time and free space. Choose **Try compatibility mode** if offered.

## Live TV and sports

- **Live TV guide** supports M3U with XMLTV, Xtream and compatible Stalker / Ministra portals. Search the timeline, edit groups, set reminders and open catch-up where your provider offers it. Swipe to change channels or open the mini-guide during playback.
- **Sports Hub** matches fixtures to channels in your playlists. Follow teams in **My Sports**, check scores and standings, and open a fixture in **Calendar** to see channel options. Coverage depends on available data.
- In **Calendar**, open **Calendar filters → Sports on Calendar → Custom**. Find a competition and choose individual teams or add every event. Use **Remove** under **On Calendar** to take an entry off the list. An empty list hides sports from Calendar. Your **My Sports** follows stay the same.
- **Multiview** lets you watch games side by side. Tap an empty pane to add a channel, long-press to change it and double-tap to expand or return. Your device’s decoders and provider’s simultaneous connections limit how many feeds can play.
- **Recording** is available from live playback. Start or stop a recording in the controls and find it in **Library → Recordings**.
- **IPTV on demand** is under **Library → IPTV library**. Use **Search → Search IPTV** to look for a movie or series across playlists.

## Find something to watch

- In **Advanced Discover**, tap **Save results** and choose **Create catalog**, **Add to existing catalog** or, for shows, **Save as TV Mix**. Tap a title to exclude it. Saved catalogs appear directly on Home unless you turn that off. Use **Library → Custom catalogs** to rename, hide or delete them. Sign in with the same Nuvio profile on TV to sync the new catalogs and Discover mixes.
- **TV Mix** builds a playlist across series. Open a series, tap **Add to TV Mix** and name the mix. Add another show, then use **Library → TV Mix** to pick an episode, limit picks to unwatched episodes or continue the mix.
- New AI catalogs saved on mobile sync to **Shows** or **Movies** on TV when both devices use the same Nuvio profile. **Show on Home** controls the Home row independently.
- For AI results, tap **Save results → Create catalog → Live catalog** to repeat the original prompt daily, weekly or every 30 days. Weekly is the default. Refreshes use your AI quota when ReSeq is open. Signed-in profiles sync the prompt and results with Nuvio. In **Library → Custom catalogs**, tap the catalog to refresh now, change frequency, or pause. If a refresh finds nothing or fails, the current titles stay on Home. Temporary errors like Gemini 503 retry after 5 seconds, then 10 minutes, 30 minutes, an hour and every 6 hours. Longer provider limits take precedence. Check **Custom catalogs** for the next retry.
- **Search → Advanced Discover** filters by genre, language, release date, runtime and more. Save a search to use it again.
- **Search → Flick Pick** chooses a film from a list or from Discover. Try **Pick for my mood** or use **In your own words** in Advanced Discover. For example, try “a light mystery under 100 minutes set in a seaside town”.

In **Settings → Metadata and extras**, add a **TMDB** key for catalogue discovery. Optional AI suggestions use your own key for Gemini, Claude, OpenAI GPT or Grok under **AI provider and key**. Catalogue prompts need both keys. Ranking an existing list by mood only needs the AI key.

## Episode order and tracking

Open **Settings → Tracking and TVDB** to connect Trakt, Simkl or MDBList and choose your Continue Watching, library and personal ratings sources. To change numbering, add your [TheTVDB v4 key](https://thetvdb.com/api-information), tap **Test connection**, then open a series and tap **Episode order**.

Choose aired, DVD, absolute or an alternate order where available. If a DVD lists an episode as **S05E03** and the aired order lists it as **S05E02**, ReSeq can search for **S05E03** and track **S05E02** when it verifies the match. Check the returned edition before you play or download it.

Tap an episode to play or resume. Long-press for its synopsis, playback choices, downloads and watch history. **Remove last watch** shows the date of the viewing. **Remove partial watch** clears the resume point. **Mark as watched** accepts a date, a date and time or the current time. Season and previous-episode actions follow the selected order.

## Player and Home

- **Seek previews** show thumbnails as you scrub through supported videos. Turn on **Show seek previews** in **Settings → Playback and source selection**. ReSeq can generate frames locally or use Seekr when configured. There’s a separate switch for 4K generation.
- **Subtitle sync** lets you match a line to the dialogue. Tap **Capture now** as you hear a line, then choose the corresponding subtitle. You can also adjust subtitle styling, audio and the playback engine.
- **Play manually** opens on **All**. Tap an add-on tab to filter results. You can switch sources in the player too.
- **Home → Reorder** changes catalogue row order. In **Settings → Home and title details**, adjust poster size and artwork or turn off **Allow trailers on mobile data** to limit trailers to Wi-Fi and Ethernet. Switching to cellular then stops an active trailer.

## Cloud and Usenet sources

**Save to cloud.** Connect TorBox or Premiumize in **Settings → Content sources → Debrid providers**. Choose provider priority, filters, ranking and formatting. Saving an eligible torrent sends the entire pack to the selected account. Open **Library → Cloud files** to browse it.

**Usenet.** Open **Settings → Content sources → Usenet** to add and test NNTP providers and Newznab indexers, set their priorities, and adjust search filters, sorting rules, playback and diagnostics. Turn on **Search built-in indexers** to show Direct Usenet results on a title’s source screen. **Settings → Catalog sources** controls its position relative to other sources. **Settings → Playback and source selection → Autoplay source priorities** controls its use in the first result, approved source and fallback stages. Mobile also plays Usenet results from configured add-ons and can download resolved files. Archive formats and limitations are shared with TV. [Supported Usenet formats](usenet-playback.md)

**Search Usenet.** In Usenet settings, enable NZBIndex or your built-in Newznab indexers and configure an NNTP provider. Tap **Search Usenet** beside the main search field. With multiple sources, choose **All indexers** or select individual names before searching. Tap a result to play it or long-press and choose **Download** to save the video. [Search options](../BUILT_IN_USENET.md#search-usenet)

## Backup and sync

Open **Settings → Nuvio account**, approve the sign-in in your browser and return to ReSeq. If necessary, tap **Check approval**. ReSeq automatically syncs provider credentials, playlists, mixed source order and setup through Nuvio after your profiles load. Manage this on the primary profile in **Settings → Backup & Sync**. Anyone with sync access and the server operator can read those credentials.

For Google Drive backup and restore, connect the same Google account on both devices. Update both apps and back up the device with your preferred settings first. Google Drive works independently of ReSeq Cloud.

ReSeq restores compatible settings for matching profile IDs and names. These include playlists, guide and Sports preferences, episode orders, mixes, Home, Stash, Private Home and Direct Usenet settings. For a different profile, select **Restore TV Mix and Shuffle**, check the counts and confirm the destination. Reconnect OAuth trackers on each device.

**Keep backups private.** Anyone with access to the files can read saved credentials, including provider logins and supported API keys. If only an older encrypted Usenet backup remains, import it with its original passphrase. [Backup details](../README.md#google-drive-backup-and-sync) · [Privacy](../PRIVACY.md)

## Project links

[Build and test Mobile](mobile-testing.md) · [Mobile attribution](../NOTICE-MOBILE.md) · [Report an issue](https://github.com/abbaskip/Nuvio-ReSeq/issues)
