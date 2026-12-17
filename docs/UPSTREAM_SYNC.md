# Recurring upstream sync

## Calendar decisions (7 December 2026)

TV and mobile share Calendar series membership across Trakt, Simkl, MDBList and Nuvio Sync. Use series in the selected Library plus series with an actual episode watch in the last 60 days. A partial playback, old Continue Watching card or undated history entry cannot qualify a series by itself. Resolve the Library and progress source independently.

Long-press **Remove from Calendar** on an episode to hide its series in that profile's Calendar only. Preserve the Library, Continue Watching, history, rewatches, TVDB order, sports and film listings. Mark series and season premieres of followed shows. In Continue Watching, offer a premiere only if it is the actual next episode in the user's order or the first episode of an unstarted Library series. Use the existing airing feed. The maintainer declined add-on episode schedules and the extra Calendar/premiere toggles.

Keep MPV's Auto safe default. The finished Dolby Vision and DD+ Atmos work added settings preferences. There is no outstanding decoder qualification for this decision. Retain support report IDs for failed interactive account sign-in and signup only. Successful, cancelled, expired and background sessions do not submit reports. Keep per-profile Calendar image preferences aligned with Continue Watching and preserve existing film and sports places when balancing a crowded Calendar.

## Standing rule for upstream decisions (30 November 2026)

Compare every upstream commit absent from ReSeq with the current implementation, including merge resolutions. Apply this rule to all older records on their first review under this policy, including the 17 decisions of 16 November. The previous decisions remain historical evidence. A decision under this policy must identify the ReSeq files reviewed, including implementations with different paths. Keep integrated, equivalent and replaced records settled. Reopen held, declined or awaiting-me records only when their recorded ReSeq paths change. A legacy hold without recorded paths needs a first comparison. Preserve raw replacement holds and the release ancestry checks.

Merge independent improvements. For overlapping features, compare user experience, reliability, performance, maintenance and the cost of following upstream. Adopt the better implementation, carrying forward every ReSeq capability. When ReSeq is better, borrow upstream improvements. For conflicts, evaluate adaptation to ReSeq's identity, settings, playback engine or UI. Adapt worthwhile changes. Decline only for low benefit or demonstrated incompatibility with a named ReSeq function. Bring uncertain trade-offs to the maintainer with the benefit, conflict and rough engineering size.

Record integrated, replaced, equivalent, declined or awaiting me. Identify adaptations, capabilities carried forward and improvements borrowed, with code evidence and regression tests. An unfinished engineering comparison remains open. Preserve earlier decisions and evidence. Group related commits in the report while recording provenance per commit. Report only new merges, replacements and carryovers, adaptations, borrowed improvements, declines with reasons, and open maintainer choices with benefit and size. Omit settled items.

For a resumed run, use `refresh-inventory --run RUN` to incorporate newer upstream commits under the same lock and release base.

For a production release, supply the permanent signing credentials and run `python scripts/release_build_inputs.py build full --reference-apk <previously-signed-apk>` and the same command with `mobile`. The build recovers each app registration from the signed APK by its approved SHA-256 fingerprint. It supplies the Simkl legacy and V2 registrations independently through the build environment, along with Trakt and MDBList. New Simkl connections and reconnections use V2. The legacy client serves existing PIN tokens. Keep registration values out of tracked files, logs and handoff assets other than the APKs.

Build both flavors from the same commit and stage the signed inputs using `scripts/release_build_inputs.py stage` for each flavor. GitHub runs the TV and mobile regression suites, lint and signed-package checks. Skip duplicate local checks when preparing a release. Dispatch TV once its signed inputs are staged. Start the mobile release branch as soon as its own signed inputs are staged. Mobile can prepare its emulator fixture and verify its signed packages while TV validates. Its regression job requires a passing shared validation job and successful TV workflow for reuse. A direct parent can supply unit results only when every changed path belongs to Android instrumentation tests. Mobile runs its phone acceptance against the current candidate. For a mobile-only release without matching shared results, the existing mobile regression suite runs. Physical testing and profiling require an explicit request.

During upstream engineering, settle dependent merge, documentation, test and compile-only commits together using `review --related SHA` for each related SHA, after checking for distinct behaviour and merge resolutions. Record the feature, shared reason and adapted paths.

For CI runner, SDK or emulator-setup failures, run `ci-failure --run RUN --job-id JOB --reason "failed setup step"` before retrying. The coordinator records the GitHub job link and exits with a hold on the second distinct failed job. Stop after two infrastructure failures for the same job and report the failing step. Do not reset the count by relabelling, redispatching on a different harness branch or submitting a fresh run. Investigate application assertions separately.



The native Codex task runs Monday and Thursday at 02:00 Australia/Sydney on the
Windows development PC. It uses this runbook and `scripts/upstream_sync.py`.
This is an agent-assisted compatibility review, not a blind merge bot. No new CI
service, self-hosted Actions runner, system wake task or personal API credential
is needed. The existing `reseq-release.yml` remains the only publication path.

The maintained checkout is `C:/Users/abbac/StudioProjects/NuvioTV/sync-host`.
Run its coordinator from that directory. Its ignored .upstream-sync junction
points to the sibling project-level .upstream-sync directory containing the
recovered ledger, runs, reports, raw lint reference and recovery manifest.
If rebuilding the checkout, restore that connection before running begin.
The private 9 November recovery snapshot is upstream-sync-recovery-20261109.zip
in the project root. Preserve branches and per-run decisions across catch-ups.
Read the last morning report and reconcile any held integration branch with dev
before replaying work. The coordinator verifies the saved remote branch and starts from that head until dev contains it. Merge a newer development/release base into the isolated candidate before validation. Preserve the review branch before finishing a held run. Never treat a review-branch integration as released.

For hosted emulator validation, preserve the candidate and put its exact SHA in
automation/emulator-candidate.txt and the fetched base SHA in automation/emulator-base.txt on the coordinator branch. Push that branch and
verify the terminal Upstream candidate emulator job and the five fixture suites.
The GitHub-hosted runner uses a fresh virtual device and no application secrets.
Each job uses the Android TV profile and fixture-only backend settings. A changed candidate must be validated again.

## Repository and branch policy

- ReSeq: `abbaskip/Nuvio-ReSeq`, development branch `dev`.
- Canonical upstream: `NuvioMedia/NuvioTV`, branch `dev`.
  `abbaskip/NuvioTV` redirects to ReSeq and must never be used as upstream.
- Releases currently use short-lived `codex/beta*-release` branches. At setup,
  published beta 7.1 was 20 commits ahead of `dev`. Always choose the descendant
  of current remote `dev` and the latest published release tag. Stop if they
  diverge; never start from stale local `dev` or an active feature worktree.
- Prefer a normal merge only when every upstream change is accepted. With held
  changes, use dependency-aware `git cherry-pick -x` of compatible commits and
  retain original SHAs in the ledger. Never merge a held implementation merely
  to advance an upstream watermark. Never squash away upstream provenance.
- `git cherry` detects patch-equivalent commits. It cannot detect semantic
  reimplementations. Inspect source, tests, prior sync reports, commit messages
  and `git log --all --grep=<sha>` before deciding a change is new. Review merge
  commits too: conflict resolutions can contain changes absent from their sides.

## Each run

1. In the dedicated automation checkout, run `python scripts/upstream_sync.py
   begin`. For a rehearsal append `--dry-run`. This obtains a shared exclusive
   lock, checks active releases, fetches both repositories, selects a safe base,
   inventories unmerged commits including merge resolutions and creates a unique branch/worktree.
   The printed JSON names the run, inventory and worktree. Never modify another
   worktree, reset the user's branch or reuse someone else's build outputs.
2. Read the run JSON and `automation/upstream-ledger.json`. Review new commits,
   changed paths, merge resolutions and dependencies. Classify fixes, security,
   performance, new features, dependency/API and architecture changes. Record
   each decision with `review --run ID --commit FULL_SHA --outcome integrated|
   replaced|equivalent|declined|"awaiting me" --reason "specific evidence"`. The tracked ledger
   preserves reviewed decisions across runs. Track pending reviews and reevaluate affected
   commits unless their dependencies, ReSeq implementation or user decision
   changed; surface their existing hold and continue independent work. Retain
   held branches/reports. For a run with no code changes, persist ledger changes
   in a review-only branch (`preserve --run ID` pushes only that run's branch).
   `finish` also saves non-integrated decisions in shared local state; `begin`
   carries them into subsequent worktrees. Never claim review-only work released.
3. Compare functionality, not just textual conflicts. ReSeq TVDB uses selected
   numbering directly in provider searches, then maps canonical tracker identity
   separately, including split/combined/extended/cross-series episodes. Upstream
   addon/TMDB remapping must never remap an already canonical reference twice.
   Compare Trakt/Simkl/MDBList scrobbles, watched/Continue Watching projections and
   default metadata paths. For Live TV compare M3U/Stalker/Xtream, EPG, playlists,
   HLS/MPEG-TS and retained player surfaces; for Sports compare event identity,
   categories and playback; for TV Mix compare random selection, source tiers,
   autoplay deadlines, remix, Continue Mix and tracking. Also compare Drive
   backup schema/conflict rules, encrypted profile-local settings, authentication,
   addon management, update channel, TV remote focus and tablet touch gestures.
4. Integrate compatible independent changes, preserving all released features.
   Resolve clear conflicts and add focused regression tests for adaptations.
   Isolate ambiguous changes. For real design choices, report differences,
   advantages, coexistence risks, options and a recommendation. Do not replace
   ReSeq, duplicate controls or silently omit useful upstream features.
5. Prepare ignored local build properties from approved project configuration
   only. Use `configure --run ID --properties PATH --sdk PATH`; the existing
   `sync-host/local.properties` contains the approved project
   service settings retained by the dedicated bootstrap checkout. This helper
   excludes TMDB and signing properties from both files.
   Never read attachments for credentials or copy a personal TMDB key. Debug
   defaults for login endpoints come from `local.dev.properties`; explicitly
   set approved endpoints there if needed. Never print property values. Missing
   service configuration blocks device installation. CI uses existing secrets.
6. For a publishable integration, bump `versionCode` by one and increment the
   final beta maintenance component (e.g. beta.7.1 -> beta.7.2). Do not change
   the release line or overwrite a version already on GitHub. Use the latest
   release code as well as the selected base when checking version monotonicity.
   Write concise notes from `.github/RELEASE_TEMPLATE.md` under `releases/`.
   Commit source, tests, ledger, notes and version before validation.
7. Run `validate --run ID`. This requires a clean commit and runs the complete
   Full Debug unit suite, debug APK build, Android
   lint, packaged-service verification, Python tooling tests and whitespace checks.
   Lint runs with the explicit report-only init script, then `lint_guard.py`
   enforces the approved released-source budget below. Normal lint behaviour is
   unchanged. Logs stay under ignored `build/upstream-sync/`. Never skip the
   guard, suppress findings globally, widen the budget or mass-clean old debt.
   If findings improve, validation automatically shrinks the tracked budget and
   stops: commit that reduction and repeat validation on the exact new commit.
   Investigate, fix and repeat after every source change.
   Execute affected integration tests as appropriate in addition. Account-live
   tests can mutate remote watched/history data: do not run them blindly.
8. Test affected risks in depth. Use TVDB mapping/identity/progress tests,
   tracking/provider tests, resume/source paging/autoplay tests, Live TV/EPG/
   Sports tests, TV Mix tests, Drive payload/conflict tests and updater tests.
   The full unit suite covers these but is not proof of device behaviour or live
   account compatibility. Add regression tests for newly identified risks.
9. Use host fixtures, CI and network-isolated emulators only. Never discover,
   inspect or access physical Android devices or use live accounts. The coordinator
   rejects the legacy probe command before any external command is run.
10. Verify actual APK project service configuration and signatures. Keep personal
    TMDB credentials out of builds. Never claim emulator or hardware results from
    unit tests. Hold publication for missing required acceptance.
11. Read the tracked beta 9 queue at `docs/NEXT_BETA_FIXES.md`. After upstream work
    select current working NNTP, then recheck it at publication. Validate all five
    required inputs on the exact candidate with the existing release gates.
12. Write a compatibility/test report, then `attest --run ID --report PATH
    --device passed|not-required|held --reason "specific evidence"`. Attestation
    is Codex's evidence-based judgement, not user approval. It must explain all
    functional overlaps, prove preserved features and describe device evidence
    or why no device test is required. Required test gaps mean `held`.
13. `gate --run ID` checks exact tested HEAD, clean tree, review completeness,
    held ancestry, preserved base, device evidence, new version, unchanged remote
    dev/latest release and no active release workflow. `publish --run ID --notes
    releases/VERSION.md` repeats the gate, atomically fast-forward pushes the
    integration branch and remote `dev`, then dispatches `reseq-release.yml`.
    Never force-push, bypass branch protection, alter GitHub permissions or use
    direct `gh release create` as a fallback. If dev/latest release advanced,
    integrate that new base in a fresh run and repeat validation. A failed signed
    workflow can be retried within its owning run when dev still equals that run's
    own pushed commit. The fixed descendant must pass all exact-commit checks,
    the previous attempt must be terminal, and the published release must still match.
14. Hold the lock until the workflow is terminal and publication verified. Use
    `gh run list --repo abbaskip/Nuvio-ReSeq --branch BRANCH` to identify its run;
    inspect failures and fix clear issues. The workflow retains permanent signing,
    package/version/native/service checks, all five APKs and regular-release
    beta labels (ReSeq's single update channel). Verify published tag resolves to
    tested HEAD, latest channel is correct, asset sizes are nonzero, all universal,
    ARM32, ARM64, x86 and x86_64 APKs plus SHA256SUMS/DOWNLOADS exist. Download and
    compare hashes, verify packaged services and upgrade identity. Do not report
    publication success from dispatch alone. If dispatch fails after push, record
    that state and resume the existing commit rather than incrementing again.
15. Save the morning report under the shared `.upstream-sync/reports/` and return
    it in the native task conversation. `finish --run ID --report PATH` saves
    outcome and releases the lock. It does not delete branches or worktrees.
    Push review-only/held branches where useful; never commit secrets/private logs.

## Reliability and recovery

The shared lock is `<main project>/.upstream-sync/lock.json`, independent of the
calling worktree. It is never stolen on a timer. After interruption, read its run
JSON and check associated processes, worktree and GitHub workflows. Resume the
same run when safe. Only after proving it abandoned should an agent finalize a
failure/held report and call `finish`; then start a new run. Don't remove a lock
just because it is old. Existing release workflow concurrency serializes release
jobs; the gate also defers while manual releases are active. Recheck for a newly
published newer version immediately before completing any resumed release.
New runs/publication check all active release jobs. Finalization waits only for
the completed run's own release commit, so an unrelated manual release cannot
strand its cleanup lock. Other jobs are never cancelled to release that lock.
Windows worker-held cache JARs are left in place and recorded for later cleanup;
they never strand a completed run's lock. The next run retries only finished,
unchanged, clean automation worktrees. Shared daemons and reused developer
checkouts are never stopped or cleaned to force those files free.
Runs and validation require at least 6 GiB free, covering the measured debug/
compilation/lint peak with a safety reserve. `finish` archives this task's unit/lint
reports and retains a held ARM32 debug APK before removing only its own generated
`app/build`. It verifies the resolved path belongs to a known automation worktree.
Source, branches, reports and other developers' worktrees are preserved. Do not
automatically clear shared Gradle caches, SDKs or other projects to make room.
During setup only, 5.15 GiB of disposable compiler intermediates were removed from
the clean, idle beta 5.1 and November 3 release worktrees, both already incorporated
in published beta 7.1; their source, APKs and reports were retained. Beta 6 contained
source edits and was explicitly skipped. Future routine cleanup is task-owned only.

Catch up by running the same native task with **Run now**, or asking this chat to
catch up. Inventory is ancestry/ledger based, not a date window, so missed runs
cannot lose commits. No separate catch-up scheduler competes with normal runs.
Read prior reports and review-only branches before reprocessing a held backlog.
The task is enabled after the initial dry run, while publication remains gated
by the shared `publication-enabled.json` marker. Enable only using `enable --run
DRY_RUN_ID --report PATH` after a complete passing dry run. A dry run cannot push
changes to `dev` through the coordinator or dispatch a release. Review branches
can be preserved without publishing.

Local scheduled tasks need the PC on, the desktop app running and project files
available. Windows was on Sydney's DST-aware timezone at setup. Its High
performance plan had AC sleep disabled, DC sleep 10 minutes and hibernation
15 minutes on AC/DC. This is the configured timeout after sleep, not evidence
that an awake PC hibernates after 15 minutes. AC sleep is already disabled; keep
the PC plugged in, awake and Codex running. No power settings were changed. Native scheduling
does not guarantee waking a hibernated computer. Use Run now after a missed run.
See [OpenAI scheduled tasks](https://learn.chatgpt.com/docs/automations) and
[Microsoft's hibernate timeout definition](https://learn.microsoft.com/en-us/windows-hardware/customize/power-settings/sleep-settings-hibernate-idle-timeout).

Scheduled Codex uses default sandbox permissions. At setup, GitHub/ADB and builds
worked only outside the sandbox; managed `.git` is read-only inside it. Existing
GitHub authentication had repo access and the release workflow was operational.
Unattended availability must be demonstrated, not assumed from an interactive
escalation. If the scheduled policy denies network/Git/build/device access,
record Failed with the exact blocked operation and preserve work. Never change
global permissions or bypass sandbox controls to get an unattended release.
Use the exact approved absolute `python <automation-checkout>/scripts/upstream_sync.py`
entry point for scheduled commands. For worktree Git operations use `git --run ID
-- cherry-pick -x SHA` (or add/commit/show/diff) through that coordinator; it pins
operations to the isolated run worktree, forbids forced operations and does not
permit direct pushes. The `publish` action is the guarded push path. Source edits
remain ordinary workspace file edits. Never broaden the command allowance.
The narrow user rule is `~/.codex/rules/nuvio-reseq-upstream.rules`; its matching
behaviour was checked with `codex execpolicy check`. Restart Codex once before
the first scheduled run to load the new rule; do not restart active work for it.
An actual unattended run has not yet been observed. The task must report any
remaining permission failure candidly rather than treating interactive access
as proof that scheduled execution works.

## Approved lint policy (4 November 2026)

The maintainer approved baselining inherited lint debt only. This does not clear
MDBList/TVDB identity, autoplay/source-tier or other functional design holds.
Twenty known overlapping commits/merges carry `requires_decision` in the ledger.
The review helper refuses routine promotion of those records. The publication
gate also detects held ancestry, cherry-pick trailers and patch equivalents;
adapting an implementation still requires functional comparison and attestation.

`automation/lint-baseline.json` was captured from unchanged released tag
`v0.1.0-beta.7.1` (`289a93d49`), using a detached reference worktree. It records
the release commit/tree and raw report SHA256. The complete report is retained
privately in `.upstream-sync/evidence/lint-reference-beta7.1/`. Its released-source
findings include 4,109 errors (the earlier 4,110 count also included a local SDK
properties escaping error, which is not released source).

The immutable seed stores relative paths and hashes, not source snippets or
service values. Active allowances can only shrink. Complete reports are compared
by detector, source context/declaration and message; line-number shifts do not
change identity. New errors, increased counts, higher severity, changed error
details and returns of retired findings fail. Missing-translation language sets
can shrink but never expand or regain a fixed language. New warnings are reported
without gaining an error exemption. The guard compares budget changes against
both Git history and the run's fetched base, preventing intermediate candidate
commits from resurrecting an exemption. Previously resolved findings must stay fixed.

Capture is a one-time operation requiring clean tracked source at the explicit
released tag. Do not recapture from integrated code or overwrite the seed. Keep
the full report: neither the diagnostic init script nor this budget suppresses
lint output. The normal standalone lint task retains its default error behaviour.

On 5 November the maintainer approved verified external version-advisory handling.
Validation and ratcheting pass the retained beta 7.1 raw XML with `--released-report`.
Its SHA256 must match the immutable seed. Only an existing Warning from
`GradleDependency` or `NewerVersionAvailable`, with unchanged artifact and declared
version, may change its recommended available version. Complete warnings remain
visible and the verdict records those advisory changes. Counts, severity, other
details, retired findings and all error budgets retain their existing protections.
Missing or modified reference evidence fails closed; never recapture it to pass.

## Morning report

Report only new merges, replacements and capabilities carried over, adaptations, improvements borrowed, declines with the named reason, and outstanding maintainer decisions with benefit and effort. Omit empty categories and settled items.

Maintenance releases may contain ReSeq runtime or build changes without a new upstream integration. The release gate recognises those changes against the preserved release base. Version-only, ledger-only, notes-only and test-only updates do not create a release. Upstream inventory review, protective holds, exact-commit validation, compatibility attestation and publication checks apply to both release types.


## Recovery on 12 November 2026

The dedicated checkout and original private shared-state directory were missing.
Recovery restored this independent clone from its remote automation branch and
all 186 historical decisions verbatim from current development plus thirteen
preserved branch snapshots. The manifest and raw ledger snapshots are under
.upstream-sync/recovery/20261112. The separate root backup is
upstream-sync-recovery-20261112.zip. Missing historical run manifests and private
validation artifacts remain unavailable. The released lint XML was recovered
from its tracked gzip and verified against the immutable origin hash. Never
treat reconstruction as fresh validation or silently recreate publication
activation. Read the newest report for the current dry-run/activation state.

Development e458f5fb0 contains only eight additional stability workflow commits,
while published beta 9.6.1 c2b4d94f3 contains newer runtime fixes. The isolated
automation/reconciled-20261112 merge preserves both histories and adds only the
development workflow to the published source. For this divergence use begin
--prepared-base automation/reconciled-20261112, including --dry-run until a
complete new rehearsal enables future publication. The coordinator verifies
the supplied commit contains BOTH current dev and latest published release.
If those refs advance, prepare and inspect a fresh merge before selecting it.
Never move dev just to satisfy a base preflight.

Preserve pending-integration.json and its remote branch after a held rehearsal.
A dry-run branch containing integrated upstream work is unpublished. Its ledger
can be recovered from that branch without pretending those changes shipped.
Recovered-source backups and new evidence stay independent of this checkout.


The 12 November recovery rehearsal passed and enabled future publication through
the normal coordinator. Its three independent upstream changes then shipped in
beta 9.6.2 from the separate regular run 20261111T152540Z-5d276f. Published source
and development ancestry are now reconciled. Start future runs with ordinary
begin; use a reviewed prepared base only for a newly verified divergence.
Beta maintenance versions with multiple numeric suffix components are supported
with the same monotonic version/code checks. Original private historical reports
remain unavailable, with recovered GitHub CI evidence kept separately.


## 19 November 2026: authoritative post-release checkpoint

The newest durable report and shared ledger supersede the older queue narrative.
Beta 9.9 and beta 10 are published; the prepared November 16 candidate and approved
adaptations are ancestors of fetched dev/latest beta 10. Do not replay them.
The 30 November standing rule explicitly reopens the 17 decisions of 16 November. Compare each with current ReSeq and preserve its historical decision.
Private historical evidence metadata is newer than the tracked source checkpoint:
reconcile it without downgrading evidence or changing decisions. Conflicting
decisions must fail closed for reconciliation, never be silently overwritten.

Run 20261118T145602Z-197fcf prepares only three new independent fixes: subtitle
cue merge alignment, bounded language lookup/menu-option reuse, and TorBox
alternative-hash cache matching with at most four concurrent fallback probes.
Validation, publication activation and any publication are separate gates. A
missing activation marker is never evidence of permission to bypass a rehearsal.
The old manual 9.9 publication hold records a completed release, not permission
to replay or republish that version. Use the current report for actual test and
publication outcomes; these queue instructions themselves assert no pass.


## 19 November: beta 10.1 delivered

Beta 10.1 is published and verified from 84968db446ff06c665644b17d3dfd12eb1fd21eb
(run 20261118T154101Z-b5f25a, workflow 44341105581). The three new subtitle-menu,
subtitle-cue and TorBox alias-cache integrations are delivered; do not replay them.
All five downloaded signed APKs, tag, latest channel and packaged services passed.
The fresh activation rehearsal is 20261118T153720Z-0cc764. Conditional publication
is enabled through its coordinator marker, with all normal gates still required.
The shared ledger contains 398 records; 17 explicit declines stay closed. Forty-two
new source entries remain queued for compatibility review/adaptation and tests.
Original raw holds and beta 7.7 approval evidence are preserved; the two cache
records additionally pin the exact approved, already-shipped beta 9.9 successors.
Lint task cache inputs include the checkout root to prevent stale absolute report
locations. The immutable seed is unchanged; six allowance records were retired.
The 19 November morning report and recovery ZIP are authoritative current evidence.


## Cross-chat release coordination (19 November 2026)

Before scheduled work starts and again immediately before publication, inspect
other relevant Nuvio ReSeq chats with the app thread-list/read tools and review
recent work and status. A clean checkout, sync lock and current remote dev do
not establish that substantial work in another chat is ready for release.

Hold scheduled publication if major work underway or awaiting integration in
another chat could affect compatibility, release contents or the intended
combined release. Continue safe review, isolated integration, testing and backups.
Resume publication only when the affected work is ready and coordinated; do not
capture uncommitted work, interfere with another chat or publish around its plan.
Exclude the sync chat itself and clearly unrelated/minor work with no release
impact. If visibility or readiness cannot be verified, hold publication and state
the limitation. Record the relevant chat, concrete impact and next condition in
the morning report. Ask only for genuine coordination/product decisions.

The completed beta 10.1 publication remains accepted. Standing automatic release
authorisation continues when no such work is outstanding and all gates pass.


## Publication deferral: 23 November 2026

Do not publish this upstream batch separately: RC3.1 was released too recently.
Continue isolated integration, validation, commits and backups; include the fixes
in a meaningful combined release later in the week after additional work is ready
and coordinated. Honour the durable publication-deferral.json and tracked
automation/publication-hold.json. Do not clear the hold merely because another
scheduled run fires or the date changes. Keep review/testing automation active.
The saved-hero startup and optional-Wi-Fi fixes are pending development changes,
not a published RC. Reassess the version/code only when preparing the combined
release; preserve the latest published source and all intervening work.


## 23 November 2026: validated development batch held

Published/dev base is RC3.1 ba3a28278328c6eef937a78dd3b326c5b54dc39c.
The new candidate f09d75bc55870c5ad3b8a62f99d680144f459c19 is backed up on
`automation/upstream-20261122T150304Z-295620`. It fixes saved hero-source startup
ordering and optional Wi-Fi hardware, with three new startup/cancellation tests.
Full exact-head validation passed: 4,464 JVM tests, two opt-in skips, zero
failures/errors; 120 tooling tests, one Windows skip; debug APK/services,
compiled manifest and strict lint pass. Seed and active budget unchanged.
The ledger has 563 records; fourteen ordinary holds were reconciled with exact
already-shipped RC3.1 patch equivalents and their full prior records retained.
All 17 explicit declines and raw protective holds remain unchanged. Do not
replay shipped beta.3 or Calendar/guide-theme work over current source.

The maintainer explicitly deferred publication because RC3.1 was too recent.
NO release/tag/dev push occurred. Version/code restored to RC3.1; no new release
version assigned. Retain the committed hold and durable publication-deferral.json
until additional work is ready for the coordinated combined release later in the
week. A date/scheduled run alone does not clear it. Future preparation must merge
then-current development, assign the combined version and revalidate all changes.
See the durable 2026-11-23 report and recovery ZIP for evidence; lock released.

## Resuming an interrupted scheduled turn

Each begin saves a run-specific inventory checkpoint in shared reports. An inventory checkpoint is never a finished morning report. Read coordinator status after a restart or context switch and resume the named worktree. Commit each coherent integration and preserve clean checkpoints. Finish with the real report, then run `receipt --run ID`. Its exit code verifies the recorded finish, report, and release of that owner's lock for published, held, failed and no-update outcomes. Treat a missing receipt as unfinished and continue the run.

Before it releases the lock, `finish` checks the morning report for its terminal Status line (Published, Changes held, No relevant updates or Failed). An in-progress checkpoint cannot close a run.

For candidates with release tracker fingerprints, validate using the public client registrations from the approved TV release. Keep the downloaded reference APK in the private shared `release-inputs/tracker-reference.apk` after checking its SHA-256 against the published asset. The coordinator uses the signed-build fingerprint reader before running Gradle, and supplies the values to the build and packaged-service check in memory. Approved registrations already in the build environment also work. When registrations rotate, replace the reference with a digest-verified published APK carrying the newly approved registrations. Never write client IDs into Git or local properties.
