# Private ReSeq TV Beta 1.2 validation

## Build history

| Signed TV release | Code | Source revision |
| --- | --- | --- |
| Beta 1 | 10100 | 13a6d2ca2353c2e561ae420a1fffdc1f56278826 |
| Beta 1.1 | 10101 | b5e9a25ad4875b7440425815d8469d28c0c0f23e |
| Beta 1.2 | 10102 | 72971f8470ae264f34327dd332493c65426b0df0 |

The TV package is \`io.github.abbaskip.nuvioreseq\`. The private build used the established signing key and the installed release as the reference input. The original working tree edits recorded in the Beta 1 report are included. Mobile remains at Beta 1, code 50. No release was published.

## Onn 4K Pro

The device runs a 32-bit Android TV userspace. ReSeq used the armeabi-v7a build. Android reported that restricted settings were denied for ReSeq. After the owner authorised the permission, the checksum-verified helper allowed restricted settings and the ReSeq TV navigation service was enabled. Android reported a bound service. Google TV remained the default Home resolver. Home override in ReSeq is a separate preference.

On Beta 1.1 the Google Home shortcut opened the Google TV dashboard. The dashboard contained a Google Home control. No connected device was operated. ReSeq displayed selectable artwork from the installed Projectivy Icon Pack. No icon was assigned on the Onn. Android provided two 7plus activity entries with the same label. The Apps row displayed a single 7plus shortcut. On this profile the default rectangular card measured 445 × 252 pixels, matching Continue Watching. The Live TV indicator appeared in the top corner.

## Emulator and local checks

An Android 14 TV x86 emulator upgraded from Beta 1. The focused recommendation title moved from y=315 to y=64 at 1920 × 1080. Recommendation artwork filled the hero to the top edge and thumbnails filled the card. The long-press dialog moved a shortcut and the new order persisted when leaving Settings. The tile width changed from 419 to 461 pixels at 110%. The top Settings entry opened Android TV Settings.

A test theme included compiled appfilter XML, an asset drawable list, two drawable resources and one missing image. The picker showed only the two valid drawables. A manual override updated the tile and hero. The profile pack automatically matched a test app installed after pack selection. Six helper tests covered diagnostics, package checks, managed devices, per-user scope, previously allowed status and rejected grants.

## Final update

All five TV APKs passed the release package, source revision, native library, embedded service and certificate checks. The 25 targeted release suites passed all 150 tests, including the Apps, catalogue order and Settings cases. The six Python setup tests passed separately.

On the Essential-mode emulator, **Reorder Home rows** appeared in Addons. The remote moved Apps from above Popular - Movie to between Popular - Movie and Popular - Series. The saved position persisted after leaving and reopening the editor. Home showed the same order. The earlier 110% scale persisted across the signed update.

Beta 1.2 updated the Onn in place. Its installation date remained 29 October 2026. The SHA-256 hash of the installed APK matched the verified release file. The service remained bound and the Home resolver still pointed to Google TV. ReSeq opened with Apps, Google Home, a single 7plus and Continue Watching. The title and the focused tile aligned at x=212, the tile measured 445 pixels wide and the hero title started at y=66. The earlier dashboard and Projectivy checks were carried out on Beta 1.1.

## Limits

This pass did not change the Onn's default Home, reboot it, control smart-home devices, import personal files, start recordings or send playback events to live tracker accounts. Compatibility depends on TV firmware, app metadata and the pack format. See the [earlier test record](reseq-2.0-beta.1-validation.md) and [compatibility tables](reseq-2.0-beta.1.md) for the original scope and outstanding hardware and provider checks.
