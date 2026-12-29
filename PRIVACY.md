# Nuvio ReSeq privacy

**ReSeq Cloud** runs by default when signed in, including after an update. You can turn it off in **Settings → Backup & Sync**. ReSeq uses your Nuvio server to sync the setup for matching profiles. It includes personal TVDB, TMDB and AI keys, Usenet provider and indexer credentials, Tvheadend, playlist logins (including Xtream), guide URLs, mixed source order (add-on address fingerprints, playlist IDs and built-in source identifiers), playback, autoplay and debrid settings. ReSeq sends these over HTTPS without separate end-to-end encryption. The server operator and people with sync access may read them. Turning sync off or signing out stops this device and leaves the server copy in place. Google Drive is separate. When both are enabled, changes restored by one can sync through the other.

The current public [Privacy Policy](https://abbaskip.github.io/Nuvio-ReSeq/privacy.html)
includes Google Drive backup contents, credential storage, permission differences
between builds, third-party services, and instructions for disconnecting and deleting
data. Please read that policy for the complete disclosures. The original summary
below is retained as repository background.

Nuvio ReSeq runs on your Android TV device. The maintainer does not operate a separate ReSeq account service or tracking backend. This release has no ReSeq telemetry endpoint.

The app includes default Cinemeta metadata and OpenSubtitles v3 subtitle addon endpoints and predefined metadata, trailer and sports-data services. It also contacts the playback sources, addons and integrations you configure. These requests can include titles, catalogue IDs, search terms and episode numbers. Connected tracking services can receive playback progress and watched activity through Nuvio’s existing integration settings. Your chosen read sources control watched indicators, resume and Continue Watching; playback can scrobble to each connected service.

Signing into a Nuvio account uses Nuvio’s authentication and cloud-sync services. Supported profiles, addons, settings, library and progress data can be stored there. [Nuvio’s privacy policy](https://nuvio.tv/privacy-policy) applies to those services. Trakt, Simkl, MDBList, TheTVDB and your other providers have their own policies and account controls.

Profiles, settings, caches, local progress and saved stream references are stored in the app’s private device storage. Personal TVDB keys and supported protected credentials use Android Keystore encryption. Public application client IDs identify the integration; your personal account tokens are separate and are not included in distributed APKs. Some authorisation pages may display the existing Nuvio integration name.

With notification access, the launcher bell can display current Android notifications to anyone using the TV. ReSeq does not save notification text or send it to paired phones. The same access enables Now Playing media controls. When ReSeq is your launcher, it keeps local counts of active and quiet periods by weekday and hour to schedule guide refreshes and optional sports scans. Screensaver photo and folder selections stay on that device. Layout backups can include wallpaper settings and file references. ReSeq does not upload the selected images to the backup. Choosing Wikimedia Commons or Reddit wallpapers sends requests to the selected service and image hosts.

Local data remains until the app removes or replaces it through its normal controls, a profile is deleted, or Android app data is cleared. Uninstalling or clearing app data removes local settings and resume information. Disconnecting an integration stops its authenticated access; it does not delete history already held by that provider. Manage or delete cloud account data through the relevant service.

Do not include API keys, account tokens, private addon URLs or exported app data in public issues. For ReSeq questions, use [this repository](https://github.com/abbaskip/Nuvio-ReSeq/issues) and redact personal information.

For signed-in profiles, ReSeq syncs custom catalogs and TV Mixes created in Advanced Discover with the configured Nuvio account server. These include names, selected title IDs, poster references, release information, recommendation reasons where available, and mix preferences. Choosing **Sync new search and prompt with Nuvio** also stores the search filters, original prompt and recommendations for that saved discovery. Existing local searches are left alone. Devices retain a local cache. To keep deletions from being undone by offline devices, sync retains deletion markers.

Optional Google Drive backup stores configuration, including playlist URLs, logins and profile-specific preferences, in files created by ReSeq in your Google Drive. ReSeq requests access to its app-created files. Google account access and file sharing determine who can read those files, including saved TVDB and provider keys. ReSeq adds no separate encryption on Drive. The refresh token on the TV uses Android Keystore protection. Disconnecting removes the sign-in on this TV and retains the backup in Drive.

Connecting Google Drive checks for saved settings and starts automatic sync after a successful read. Standard backup and sync include Usenet provider logins, indexer URLs and API keys, search and playback settings, autoplay preferences, Tvheadend connection details, and AI provider choices and keys in `Nuvio ReSeq backup.json`. Anyone with file access can read these values. OAuth tracker sessions stay on the device. Importing an older passphrase-encrypted Usenet backup makes those settings part of subsequent standard syncs.

While Google Drive is connected, ReSeq automatically saves the source order for each profile in a separate file for this installation, even when automatic setup sync is off. The file contains a random installation ID, profile numbers and hashed profile names, hashed add-on addresses, playlist IDs and built-in source identifiers. ReSeq checks it at startup to recover the order after updates. Disconnecting stops these saves and leaves the file in Drive.

Drive stores debrid provider priority, link resolution and preparation settings, cloud library preferences, formatter templates, filters and sort order in `Nuvio ReSeq backup.json`. Debrid API keys travel separately in `Nuvio ReSeq provider credentials.json`. Anyone with access to that file can read the keys.

Current builds also include Home row positions, Private Home add-on URLs and PINs, and Stash server addresses and login details for matching profiles in `Nuvio ReSeq Home and Stash.json`. The file is used by manual backup and restore and by automatic sync. ReSeq encrypts the Private Home and Stash credentials in local device storage. Anyone who can read the Drive file can read the backed-up credentials. Disconnecting retains the file in Drive.

Personal ratings are read from and written to the eligible trackers connected to your current profile only when you open rating controls or submit a rating. No separate ReSeq ratings database is created. Tracker-specific effects still apply: for example, Simkl can add newly rated titles to its watchlist automatically.

To revoke ReSeq’s Drive permission on all devices, remove it in your Google Account permissions.
