# Incorporated Nuvio + IPTV code

Nuvio ReSeq incorporates and adapts substantial Live TV, EPG, IPTV playback, Sports Hub, layout and supporting code from [homelessbrian/NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV), imported from revision `50e713e33b9ed6fc48bd3bdec5a773e0a552d160`.

Both projects derive from [NuvioMedia/NuvioTV](https://github.com/NuvioMedia/NuvioTV). These contributions are distributed under the GNU General Public License version 3; see LICENSE. Existing copyright and third-party notices remain applicable.

ReSeq modifications (2026) include navigation and theme integration, playlist settings, sports taxonomy and opt-outs, independent shared catalogue generation, channel matching, replay presentation, caching and performance improvements, alongside its TVDB episode-ordering and identity-aware tracking implementation. The complete corresponding source and build scripts accompany each release tag in this repository. Private signing keys and personal credentials are not part of the source distribution.

Nuvio ReSeq is independent and is not endorsed by either project. Nuvio + IPTV is credited as incorporated code, not merely inspiration.

The on-device seek thumbnail reader, cache, settings and preview controls are adapted from Nuvio + IPTV release 1.2.0-beta.3.1. ReSeq adapts extraction scheduling to its playback engines and builds the native reader against its bundled FFmpeg version. The FFmpeg public headers retain their LGPL notices under app/src/main/cpp/seekthumb/ffmpeg.

Sports add-on catalogue matching and its regression tests are adapted from [NuvioPlusIPTV revision 5bee0348](https://github.com/homelessbrian/NuvioPlusIPTV/tree/5bee0348fafd32b00153348ff2c7d5039b1f0ee6).
