# Nuvio ReSeq Mobile 2.7.1 for Android phones and tablets

## Before you update

**ReSeq Cloud starts automatically when you’re signed in to Nuvio**, including on devices already signed in when you update. It syncs supported API keys, Usenet and Tvheadend credentials, playlists, guides, source order and playback settings across matching profiles.

Your Nuvio server and anyone with access to your synced settings can read these credentials. To stop syncing on this device, open **Settings → Backup & Sync → Turn off ReSeq Cloud** on the primary profile. The cloud copy stays in Nuvio. Google Drive backup remains separate.

## Playback and TV setup

- Direct Cloud files no longer trigger the 15-second source timeout. For streams with multiple sources, ReSeq cancels a pending startup search as soon as the first frame appears.
- If the TV Home button stops opening ReSeq, run **Enable ReSeq navigation** again from your phone. Setup now checks whether the TV service is connected and retries once if it is enabled but stalled.
- Tap **Restart ReSeq** in **About** to reopen the app and keep your accounts and saved settings. Save any edits first.

## Live AI catalogs

From **In your own words**, choose **Save results → Create catalog → Live catalog**. ReSeq can repeat your prompt daily, weekly or every 30 days while the app is open. Refreshes use your AI quota. Signed-in profiles sync the prompt, schedule and results with Nuvio.

If a refresh fails, your titles stay in place. ReSeq retries temporary errors automatically. Open **Library → Custom catalogs** to check the next retry, refresh now or pause the schedule.

New AI catalogs appear in **Shows** or **Movies** on TV even if you turn off **Show on Home**.

## Search Usenet

Tap **Search Usenet** beside the search field. Search all enabled indexers or choose individual ones. Tap a result to play it, or long-press and choose **Download**.

## Copyright and content sources

Nuvio ReSeq is an independent media player and IPTV integration app. It does not host, supply or distribute movies, series, live broadcasts, IPTV subscriptions or playlists, or bundle third-party addons that supply those playback streams. Users configure playback sources and are responsible for compliance with applicable copyright laws, licensing requirements and provider terms. Default Cinemeta metadata and OpenSubtitles v3 subtitle endpoints, plus metadata/trailer/sports services, are separate from those playback sources. The project does not endorse or encourage infringement. Third-party names identify compatibility and attribution. They do not imply affiliation or endorsement. [Details and rights concerns](https://github.com/abbaskip/Nuvio-ReSeq#copyright-content-sources-and-independence).

## Credits and source

An independent fork of [Nuvio by Tapframe and contributors](https://github.com/NuvioMedia/NuvioTV), incorporating substantial work from [Nuvio + IPTV by homelessbrian and contributors](https://github.com/homelessbrian/NuvioPlusIPTV). Neither upstream project endorses ReSeq. Stalker interoperability includes MIT-licensed adaptations from [IPTVnator](https://github.com/4gray/iptvnator). Source is available at this release's tag under GPLv3, with existing copyright and third-party notices retained. See LICENSE, NOTICE-IPTV.md and NOTICE-IPTVNATOR.md at that tag. This content-source notice adds no licence restrictions.

Mobile adaptations also incorporate work from NuvioPlusIPTV-Mobile. See NOTICE-MOBILE.md for attribution.
