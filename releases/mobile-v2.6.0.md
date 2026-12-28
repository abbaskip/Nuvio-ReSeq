# Nuvio ReSeq Mobile 2.6.0 for Android phones and tablets

## Calendar and Sports Hub

- A-League match cards now show the club colours and badges supplied with mapped fixtures, including games outside today’s scoreboard.
- Choose competitions or individual teams under **Calendar filters → Sports on Calendar → Custom**. Each profile gets its own selection, independent of My Sports.
- Multi-day cricket Tests now link to the channels carrying that match on each day, even when two Tests run at the same time. Big Bash and snooker guide matching also improved, and Japan Rugby League One is classified as rugby union.

## IPTV and casting

- Channel and IPTV library searches keep your typing and spaces while results load. “No matches” appears only after the search finishes.
- Chromecast can keep reading the live playlist while ReSeq writes the next update, fixing an intermittent failure when starting or refreshing a live IPTV cast.

## Playback and sources

- TV Home setup from the phone remembers this installation’s debugging identity for subsequent connections.
- ReSeq remembers the order of add-ons, IPTV and Usenet sources through refreshes and can recover each device’s order from Google Drive.
- Switching the tracking source keeps local progress and reloads the library. Nuvio Sync retains its selection, and saved progress bars restore correctly.
- Playback handles video files served at playlist URLs, keeps the selected audio track when rebuilding the player, and retries failed skip-time lookups. Sparse subtitles align more accurately with their cue starts.
- Recent searches no longer crash on selection. Failed catalogue pages stop retrying continuously, and an add-on’s malformed behavior hints no longer prevent the rest of its manifest from loading.

## Copyright and content sources

Nuvio ReSeq is an independent media player and IPTV integration app. It does not host, supply or distribute movies, series, live broadcasts, IPTV subscriptions or playlists, or bundle third-party addons that supply those playback streams. Users configure playback sources and are responsible for compliance with applicable copyright laws, licensing requirements and provider terms. Default Cinemeta metadata and OpenSubtitles v3 subtitle endpoints, plus metadata/trailer/sports services, are separate from those playback sources. The project does not endorse or encourage infringement. Third-party names identify compatibility and attribution; they do not imply affiliation or endorsement. [Details and rights concerns](https://github.com/abbaskip/Nuvio-ReSeq#copyright-content-sources-and-independence).

## Credits and source

An independent fork of [Nuvio by Tapframe and contributors](https://github.com/NuvioMedia/NuvioTV), incorporating substantial work from [Nuvio + IPTV by homelessbrian and contributors](https://github.com/homelessbrian/NuvioPlusIPTV). Neither upstream project endorses ReSeq. Stalker interoperability includes MIT-licensed adaptations from [IPTVnator](https://github.com/4gray/iptvnator). Source is available at this release's tag under GPLv3, with existing copyright and third-party notices retained. See LICENSE, NOTICE-IPTV.md and NOTICE-IPTVNATOR.md at that tag. This content-source notice adds no licence restrictions.

Mobile adaptations also incorporate work from NuvioPlusIPTV-Mobile. See NOTICE-MOBILE.md for attribution.
