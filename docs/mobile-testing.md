# Mobile builds and test coverage

For installation and features, see the [ReSeq Mobile guide](reseq-mobile.md).

Select the **mobileDebug** build variant in Android Studio or run `./gradlew :app:assembleMobileDebug`. The phone and tablet launcher installs as `io.github.abbaskip.nuvioreseq.mobile`. The existing TV targets are `fullDebug` and `fullRelease`. The two installs have independent Android storage. Drive backup uses the same ReSeq backup format.

## Shared engine and touch layouts

Both apps compile the same Kotlin engine, Hilt graph, ViewModels, repositories, Media3 and MPV players, Usenet and extension runtime. The `mobile` source set supplies the phone and tablet launcher, touch navigation, gesture controls and adaptive screen layouts. Mobile preserves the selected TVDB episode identity through details, source selection, playback, downloads and tracking.

When adding a shared feature, expose its actions from the existing ViewModel and add the touch entry point under `app/src/mobile`. Record the destination below. CI checks the inventory, separate package and launcher contracts, TV unit suite and mobile emulator journeys. To exercise an assembled mobile debug build on a disposable emulator, use `python scripts/mobile_smoke.py --extended --serial emulator-5554`.

## Navigation inventory

Each row groups TV routes that share a touch workflow or a test plan. **Verify** means the touch entry point exists and the group remains on the regression checklist. The notes describe what has been exercised and which checks require particular devices, accounts or providers. **Available** closes a group’s outstanding checks. **Pending** is reserved for routes without a touch entry point. **TV only** covers TV launcher and remote setup screens.

Run `python scripts/mobile_parity.py --missing-screens` to find missing touch entry points. Use `--gaps` to include the verification checklist. CI fails if a TV destination is unclassified. After assembling both debug variants, pass `--merged --tv` to check their packaged launchers.

| TV destinations | Test coverage | Touch controls and verification notes |
| --- | --- | --- |
| `LiveTv` | Verify | Touch timeline, search, programme sheets, channel and group editing, PINs, catch-up, reminders and recordings. Live tuning and channel switching have emulator coverage. Timed reminders and provider replays need qualification. |
| `LiveTvPlayer` | Verify | Tap controls, swipe channels, browse the channel panel or mini-guide, change audio and captions, seek replays, reconnect, view live sports scores and start or stop recording. Device playback qualification continues. |
| `LiveTvSettings`, `Settings` | Verify | M3U, Xtream, Stalker, XMLTV, Drive, guide retention, recording storage and timing, parental controls, category visibility, playlist or EPG logos and confirmed guide resets. The touch tests import M3U, XMLTV, Xtream and Stalker fixtures. A user confirmed restoring IPTV, TV Mix and Shuffle from TV to a phone through Google Drive. Transfer of the separate provider API-key file still needs a real-account check between compatible builds. |
| `Calendar`, `CalendarGame` | Verify | Day, week and month, filters, sport shortcuts, fixture channels, linked movie and series details and team management. Cross-screen verification is in progress. |
| `Sports` | Verify | My Sports, All Events, On TV Now, teams, standings, alerts, fixture statistics, replay, recording, manual channel matches and optional Gemini lookup. The touch test covers alerts settings. Score delivery and real broadcaster matching need device verification. |
| `AdvancedDiscover`, `TmdbSettings` | Verify | Includes and excludes, text matching, language, certification, date, runtime, votes, sorting, saved-search updates, random matches and TMDB metadata preferences. Device verification is in progress. |
| `TV_MIX_ROUTE` | Verify | Create and manage mixes, change unwatched-only selection, choose episodes, continue or automatically advance through the shared session. The signed Alpha 12 emulator test played two distinct episodes through Continue mix. |
| `LicensesAttributions` | Verify | A touch attribution browser displays source links, GPL attribution and the shared playback, data and UI notices. Device verification is in progress. |
| `Home`, `Detail`, `Stream`, `Player` | Verify | Home highlights, Continue Watching, folders, downloads, manual sources, configurable badges, cloud transfers, autoplay cancellation, engine switching, error recovery, audio processing, stream information, subtitle styling and cue sync, seek previews, TVDB identity, personal ratings, cast, related titles and collections. External playback was confirmed on a phone by selecting VLC. Emulator tests played both a stream and a download through Just Player. Recommendations and live tracker rating submissions still need device verification. |
| `Library`, `Search`, `Discover`, `PlaybackSettings` | Verify | Library filters, search history and suggestions, direct NZBIndex and paged IPTV search, watched indicators, library and list shortcuts, Discover, cloud files, media server sign-in and shelves. Playback settings include audio, subtitles, codecs, caching, P2P consent and torrent cache management, source fallback, next episode and post-play. External server integration needs provider qualification. |
| `FlickPick` | Verify | Home and Search open the mobile picker for library and discovery recommendations. Both filter modes and the pinned play action have emulator coverage on phone and tablet. Signed-in list recommendations need provider verification. |
| `CalendarTeams`, `Multiview` | Verify | Teams are reachable from Calendar and Sports. Multiview has touch panes, focus, fullscreen, manual backup and channel selection. Multi-decoder hardware qualification remains. |
| `Downloads` | Verify | Library → Downloads and the Downloads heading on Home show transfers and saved files. Cancel running transfers, dismiss failed transfers, or play and delete saved files. |
| `Recordings`, `SettingsRecordings` | Verify | On mobile, open Library and select Recordings to play saved IPTV videos. On TV, the side menu and the IPTV Playback settings shortcut open the recordings library. |
| `OnDemand`, `OnDemandSearch` | Verify | Search → Search IPTV opens paged results by playlist with movie and series filters. Library opens provider movies and series with categories, parental PINs, search, season and version selection. The provider test checks Stalker film import, Xtream film details and playback of a selected Xtream episode. Category and version-selection checks remain. |
| `AddonManager` | Verify | Install, sync, enable, disable, reorder and remove sources using the shared manager. Protected profile and device verification is in progress. |
| `Plugins` | Verify | Settings → Extensions opens repositories, source languages, grouping, DNS, per-extension settings and test diagnostics. External extension integration needs device verification. |
| `CatalogOrder`, `CatalogSeeAll` | Verify | Home → Reorder opens the list editor. Moving a catalogue row and reopening the editor retained its order on the signed Alpha 12 APK. Highlights, Continue watching and Downloads have fixed positions. See all pagination still needs device verification. |
| `Collections`, `CollectionEditor`, `FolderDetail`, `CastDetail`, `TmdbEntityBrowse` | Verify | Collection management, import and export, filters, cast filmographies and company or network catalogs. The touch test creates a collection and folder, adds a catalogue, saves it and opens a real metadata result. Trakt and TMDB builders need provider verification. |
| `Account`, `ManageProfiles`, `ProfileSelection`, `AuthSignIn`, `AuthQrSignIn`, `SyncCodeGenerate`, `SyncCodeClaim`, `Tracking` | Verify | The emulator verifies Nuvio browser approval, interrupted polling, activity recreation and automatic catalogue sync against a local account fixture. Tracking exposes Trakt, Simkl and MDBList sign-in, library selection and ratings. Multi-account device verification remains. |
| `WatchParty` | Verify | Join or host, manage members, open the shared title and play a shared source. Two-device playback and reconnection verification remain. |
| `ThemeSettings` | Verify | Profile palettes, AMOLED and a touch solid or gradient editor. Device verification is in progress. |
| `About`, `SupportersContributors` | Verify | Version, source and issues, supporters, sponsors, contributors and licenses. Device verification is in progress. |
| `LayoutSettings` | Verify | Settings → Home and title details includes custom poster URLs and screen selection, Home cover size and corners, title and episode rating visibility, trailer delay, inline autoplay and pause on scroll. Real artwork services and trailer providers still need device qualification. |
| `Shows`, `Movies`, `Apps` | TV only | TV launcher destinations for separate show and movie home rows and the installed-app dashboard. |
| `LayoutSelection`, `ExperienceModeSelection` | TV only | TV shell and remote layout choices. |
