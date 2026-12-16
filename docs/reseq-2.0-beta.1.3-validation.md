# Private ReSeq TV Beta 1.3 validation

The TV update uses package io.github.abbaskip.nuvioreseq, version code 10103 and revision 0699bf83a0b05502078565399ebc97a44fc9ac71. It includes the original working copy edits described in the [Beta 1 report](reseq-2.0-beta.1-validation.md) and the [Beta 1.2 changes](reseq-2.0-beta.1.2-validation.md).

## Test setup

An Android 14 TV emulator had a local fixture with 22 launcher aliases and 65 preview programs. The fixture was only installed on the emulator. Tests of the new app controls used the preliminary 1.3 build at d8178f02c. The remote reached row 21 of All apps in the Options column and returned to row 1. Removing and restoring a Home shortcut changed the count from 31 to 30 and back. Hiding Sample App 12 exposed Hidden apps and Unhide. Restoring it returned the count to 31. A 10-title limit displayed 10 of 65. With All available selected, the remote reached Sample Movie 65.

The preliminary build reproduced the focus error. At 75% with circles, Down from the leading poster landed on Play Games, the second shortcut. Two sample programs were then used to check the routes for a movie ID and a title without an ID.

## Provider limitations

Public WatchHub requests for sample IMDb IDs returned offers for both films and episodes, including an Australian Prime Video link, Netflix, Disney+ and search-only links. Tests did not sign into a provider, select a paid offer, stream a title, submit tracker events or exercise a subscription entitlement. No provider account profile was passed to the recommendation feed. See the [TV guide](reseq-2.0-beta.1.md) for app and tracker compatibility.

## Final build

All 214 targeted unit tests across 30 release suites passed. All five TV packages passed source revision, service registration, native library, certificate and package checks. The signed x86 build landed on All apps when arriving from either adjacent row with 75% circles. The 100% recommendation width matched the default wide tile.

Holding Select on the emulator’s The Matrix card with IMDb ID tt0133093 and choosing Play in Nuvio opened the manual picker. A single WatchHub group returned four offers. For the title-only Inception card, Search displayed multiple results. Selecting the 2010 movie opened the regular picker and showed WatchHub offers. After enabling Play in Nuvio for the sample row only, pressing Select once on The Matrix opened the same picker. The neighbouring YouTube row kept its original behaviour.

## Onn update

The Onn was idle before installation. The armeabi-v7a package updated Beta 1.2 in place and retained its first installation timestamp. The installed SHA-256 matched the signed package. Android reported ReSeq TV navigation enabled and bound and Google TV as the default Home resolver. The focused app was 189 pixels wide, matching 75% of the 252-pixel Continue Watching height. Moving down to Continue Watching and back up selected the same leading app at x=212.

All apps displayed 19 apps on Home, two hidden apps and one 7plus entry. Twelve Down presses moved from the first app to the thirteenth. Twelve Up presses returned to the first app. Neither hidden app was changed. The TV was returned to its leading Home shortcut. Per-row default playback and paid provider offers were tested up to the picker on the emulator only.
