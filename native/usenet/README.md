# Android Usenet playback engine

The TV and mobile players launch the upstream Go engine from the APK. The four ABI inputs under `prebuilt/` are tracked in Git and checked against `prebuilt/manifest.json` before packaging. A clean build can use them offline.

For an engine update, start from the exact revision in `engine-source.json`. Apply `reseq-compatibility.patch` with `git apply`. The patch preserves ReSeq add-on filename filters and first BODY-response measurements. Copy `tests/retained_readers_test.go` into the engine’s `internal/engine` test directory. Run the engine and provider-pool suites with race detection against their loopback fixtures.

Use the pinned Go and Android NDK versions in the manifest. From the patched engine checkout, build with its `scripts/build_android.py` and verify with `scripts/check_prebuilts.py`. The upstream build applies the Android time32 compatibility fix for older ARM32 devices. Copy all four verified PIE files and their source and binary hashes into this project. Set the manifest storage to `git` and record the patch SHA-256. The app’s `native/usenet/scripts/check_prebuilts.py` verifies the inputs independently.

Source and licensing details are in `engine-source.json` and `licenses/`. The Android integration is adapted from NuvioMedia/NuvioTV at `0398a480f`.

The integration was carried over from `haaihond/NuvioTV:full-nntp` at
`671f1b1d76d6d19333892ed339dad3c9f0a66320`, onto official `dev`.
Original contributors include Mika Philipsen, kernexshadow and Ramon; the
original development and review history remains in PR #4426.
