"""Safety properties of the unattended publication coordinator."""
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import upstream_sync as sync


class UpstreamSyncSafetyTest(unittest.TestCase):
    def test_tracker_reference_is_required_before_build_and_scoped_to_child_environment(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            env = {"OTHER": "fixture"}
            self.assertIs(env, sync.tracker_build_environment(root, root, env))
            fixtures = {k: "test-" + k for k in ("TRAKT_CLIENT_ID", "SIMKL_CLIENT_ID", "SIMKL_V2_CLIENT_ID", "MDBLIST_CLIENT_ID")}
            sync.save(root / "automation/release-tracker-fingerprints.json",
                      {k: sync.hashlib.sha256(v.encode()).hexdigest() for k, v in fixtures.items()})
            with self.assertRaisesRegex(RuntimeError, "tracker-reference.apk"):
                sync.tracker_build_environment(root, root, env)
            reference = root / "release-inputs/tracker-reference.apk"
            reference.parent.mkdir()
            reference.touch()
            with patch.object(sync.runpy, "run_path", return_value={"approved_registrations": lambda path: fixtures if path == reference else {}}):
                child = sync.tracker_build_environment(root, root, env)
            self.assertEqual({"OTHER": "fixture"}, env)
            self.assertEqual(env | {"RESEQ_" + k: v for k, v in fixtures.items()}, child)
            self.assertIs(child, sync.tracker_build_environment(root, root, child))

    def test_inventory_checkpoint_is_not_a_completion_receipt(self):
        with tempfile.TemporaryDirectory() as folder:
            state = Path(folder)
            owner = "20261206T150457Z-8bc7b2"
            run = dict(id=owner, upstream="up", base="dev", commits=[{}])
            sync.save(state / "runs" / (owner + ".json"), run)
            sync.save(state / "lock.json", {"run": owner})
            sync.write_start_checkpoint(state, run)
            with self.assertRaises(FileExistsError):
                sync.write_start_checkpoint(state, run)
            with self.assertRaisesRegex(RuntimeError, "still owns"):
                sync.completion_receipt(state, owner)
            (state / "lock.json").unlink()
            with self.assertRaisesRegex(RuntimeError, "No completed"):
                sync.completion_receipt(state, owner)
            report = state / "reports" / "morning.md"
            with self.assertRaisesRegex(RuntimeError, "terminal Status"):
                sync.terminal_report_status(state / "reports" / (owner + "-in-progress.md"))
            report.write_text("Status: Changes held\n\nPartial validation complete.")
            self.assertEqual("Changes held", sync.terminal_report_status(report))
            run.update(finished_head="candidate", finished_utc="now", report=str(report))
            sync.save(state / "runs" / (owner + ".json"), run)
            sync.save(state / "lock.json", {"run": "a-later-run"})
            self.assertEqual("candidate", sync.completion_receipt(state, owner)["finished_head"])

    def test_infrastructure_budget_deduplicates_polls_and_survives_redispatch(self):
        run = {}
        job = dict(id=1, run_id=10, status="completed", conclusion="failure", html_url="first", name="android")
        workflow = dict(path="fixture.yml", id=10)
        self.assertEqual(1, sync.record_infrastructure_failure(run, job, workflow, "SDK install"))
        self.assertEqual(1, sync.record_infrastructure_failure(run, job, workflow, "SDK install"))
        job.update(id=2, run_id=20, html_url="second")
        workflow["id"] = 20
        self.assertEqual(2, sync.record_infrastructure_failure(run, job, workflow, "runner boot"))
        with self.assertRaisesRegex(RuntimeError, "completed failed"):
            sync.record_infrastructure_failure(run, dict(job, conclusion="success"), workflow, "runner boot")

    def test_inventory_refresh_rejects_rewritten_upstream_before_modifying_run(self):
        run = {"worktree": ".", "upstream": "old", "commits": []}
        with patch.object(sync, "git", side_effect=["", "", "new"]), patch.object(sync, "ancestor", return_value=False):
            with self.assertRaisesRegex(RuntimeError, "diverged"):
                sync.refresh_inventory(run)
        self.assertEqual(run, {"worktree": ".", "upstream": "old", "commits": []})

    def test_inventory_preserves_settled_implementations_and_reopens_changed_holds(self):
        tree = {"adapter": "new"}
        for settled in ("integrated", "equivalent", "replaced"):
            self.assertTrue(sync.current_review({"outcome": settled}, tree))
            self.assertTrue(sync.current_review({"outcome": settled, "reviewed_files": {"adapter": "old"}}, tree))
        for outcome in ("held", "declined", "awaiting me"):
            record = {"outcome": outcome, "reviewed_files": {"adapter": "new", "missing": None}}
            self.assertTrue(sync.current_review(record, tree))
            for changed in ({}, {"adapter": "old"}, {**tree, "missing": "added"}):
                with self.assertRaisesRegex(RuntimeError, "fixture"):
                    sync.verify_candidate_reviews({"commits": [{"sha": "fixture"}]}, {"fixture": record}, changed)
            self.assertFalse(sync.current_review({"outcome": outcome}, tree))
        self.assertFalse(sync.current_review({}, tree))

    def test_durable_acceptance_metadata_is_not_downgraded(self):
        tracked = {"outcome": "integrated", "reason": "adapted", "integration_status": "source only"}
        durable = dict(tracked, integration_status="historical acceptance", integrated_dev_commit="release")
        current = {"commits": {"sha": tracked}}
        sync.reconcile_review_ledgers({"commits": {"sha": durable}}, current)
        self.assertEqual(current["commits"]["sha"], durable)

    def test_conflicting_review_or_hold_fails_closed(self):
        for key, value in (("outcome", "integrated"), ("reason", "replace"),
                           ("requires_decision", False), ("maintainer_decision", "integrate")):
            original = {"outcome": "held", "reason": "retain", "requires_decision": True,
                        "maintainer_decision": "do-not-integrate"}
            with self.subTest(key=key), self.assertRaisesRegex(RuntimeError, "conflict"):
                sync.reconcile_review_ledgers({"commits": {"sha": original}},
                                             {"commits": {"sha": dict(original, **{key: value})}})

    def test_missing_reviews_keep_held_but_never_invent_integrated_ancestry(self):
        held = {"outcome": "held", "reason": "retain"}
        current = {"commits": {}}
        sync.reconcile_review_ledgers({"commits": {"sha": held}}, current)
        self.assertEqual(current["commits"]["sha"], held)
        with self.assertRaisesRegex(RuntimeError, "integrated historical"):
            sync.reconcile_review_ledgers({"commits": {"sha": {"outcome": "integrated"}}},
                                         {"commits": {}})

    def test_low_disk_blocks_builds_and_clears_stale_validation(self):
        from types import SimpleNamespace
        with tempfile.TemporaryDirectory() as directory:
            run = {"worktree": directory, "base": "base", "validation": {"result": "passed"}}
            with patch.object(sync, "ancestor", return_value=True), patch.object(sync, "git", side_effect=["", "head"]), \
                    patch.object(sync.shutil, "disk_usage", return_value=SimpleNamespace(free=sync.MIN_BUILD_FREE - 1)), \
                    patch.object(sync.subprocess, "run") as execute:
                with self.assertRaisesRegex(RuntimeError, "6 GiB"):
                    sync.validation(run)
                execute.assert_not_called()
                self.assertIsNone(run["validation"])

    def test_prepared_base_cannot_hide_additional_unreviewed_ancestry(self):
        for parents in ("feature", "released feature", "dev released feature"):
            with patch.object(sync, "git", side_effect=["candidate", parents]):
                with self.assertRaisesRegex(RuntimeError, "directly merge"):
                    sync.choose_prepared_base("reviewed", "dev", "released", ".")

    def test_prepared_base_must_contain_development_and_published_source(self):
        with patch.object(sync, "git", side_effect=["merged", "dev released"]), patch.object(sync, "ancestor", side_effect=[True, True]):
            self.assertEqual("merged", sync.choose_prepared_base("reviewed", "dev", "released", "."))
        for ancestry in ([False], [True, False]):
            with patch.object(sync, "git", side_effect=["merged", "dev released"]), patch.object(sync, "ancestor", side_effect=ancestry):
                with self.assertRaisesRegex(RuntimeError, "preserve both"):
                    sync.choose_prepared_base("reviewed", "dev", "released", ".")

    def test_beta_maintenance_components_preserve_numeric_version_order(self):
        self.assertEqual((9, 6, 1), sync.beta_version_parts("0.1.0-beta.9.6.1"))
        self.assertGreater(sync.beta_version_parts("0.1.0-beta.9.6.2"), sync.beta_version_parts("0.1.0-beta.9.6.1"))
        self.assertGreater(sync.beta_version_parts("0.1.0-beta.10"), sync.beta_version_parts("0.1.0-beta.9.6.1"))
        for invalid in ("0.1.0-beta.9..1", "0.1.0-beta.-1", "0.1.0-rc.9.6.1", "0.2.0-beta.9"):
            self.assertIsNone(sync.beta_version_parts(invalid))

    def test_published_rc_maintenance_line_advances_numerically(self):
        sync.require_release_version_advance("1.0.0-rc.3.2", "1.0.0-rc.3.1")
        sync.require_release_version_advance("1.0.0-rc.3.10", "1.0.0-rc.3.9")
        sync.require_release_version_advance("0.1.0-beta.10.2", "0.1.0-beta.10.1")

    def test_published_stable_line_allows_patch_and_minor_updates(self):
        for version in ("1.1.3", "1.2.0", "1.10.0"):
            sync.require_release_version_advance(version, "1.1.2")
        for version in ("1.1.2", "1.0.9", "1.02.0", "2.0.0", "1.2.0-rc.1"):
            with self.subTest(version=version), self.assertRaises(RuntimeError):
                sync.require_release_version_advance(version, "1.1.2")

    def test_schedule_cannot_change_release_family_or_channel(self):
        for current in ("1.0.0-beta.4", "1.1.0-rc.4", "2.0.0-rc.4", "1.0.0"):
            with self.subTest(current=current), self.assertRaises(RuntimeError):
                sync.require_release_version_advance(current, "1.0.0-rc.3.1")

    def test_rc_validation_rejects_reuse_downgrade_and_malformed_numbers(self):
        for current in ("1.0.0-rc.3.1", "1.0.0-rc.3", "1.0.0-rc.2.9", "1.0.0-rc.3..2", "1.0.0-rc.03.2", "1.0.0-rc.-1"):
            with self.subTest(current=current), self.assertRaises(RuntimeError):
                sync.require_release_version_advance(current, "1.0.0-rc.3.1")

    def test_failed_dispatch_retry_only_accepts_own_unpublished_dev_tip(self):
        run = {"publication": {"head": "pushed"}, "branch": "review", "worktree": "."}
        job = {"head_sha": "pushed", "head_branch": "review", "status": "completed", "conclusion": "failure"}
        with patch.object(sync, "ancestor", return_value=True) as ancestor, patch.object(sync, "api") as api:
            api.return_value = {"workflow_runs": [job]}
            self.assertTrue(sync.retrying_failed_publication(run, "pushed", "fixed"))
            self.assertFalse(sync.retrying_failed_publication(run, "other", "fixed"))
            ancestor.return_value = False
            self.assertFalse(sync.retrying_failed_publication(run, "pushed", "diverged"))
            ancestor.return_value = True
            for change in ({"status": "in_progress"}, {"conclusion": "success"}, {"head_branch": "other"}):
                api.return_value = {"workflow_runs": [dict(job, **change)]}
                self.assertFalse(sync.retrying_failed_publication(run, "pushed", "fixed"))
            api.return_value = {"workflow_runs": []}
            self.assertFalse(sync.retrying_failed_publication(run, "pushed", "fixed"))
            api.return_value = {"workflow_runs": [job]}
            run["publication"]["verified"] = True
            self.assertFalse(sync.retrying_failed_publication(run, "pushed", "fixed"))

    def test_reseq_runtime_change_is_releasable_without_upstream(self):
        with patch.object(sync, "git", return_value="app/src/main/java/Feature.kt"):
            self.assertTrue(sync.has_releasable_changes("base", "head", "."))

    def test_bookkeeping_and_test_changes_do_not_create_release(self):
        with patch.object(sync, "git", return_value="releases/notes.md\nautomation/upstream-ledger.json\napp/src/test/Test.kt"):
            self.assertFalse(sync.has_releasable_changes("base", "head", "."))

    def test_version_bump_alone_does_not_create_release(self):
        with patch.object(sync, "git", side_effect=["app/build.gradle.kts",
                'versionCode = 1\nversionName = "old"\ndependency = "same"',
                'versionCode = 2\nversionName = "new"\ndependency = "same"']):
            self.assertFalse(sync.has_releasable_changes("base", "head", "."))

    def test_build_dependency_change_is_releasable(self):
        with patch.object(sync, "git", side_effect=["gradle/libs.versions.toml", 'player = "1"', 'player = "2"']):
            self.assertTrue(sync.has_releasable_changes("base", "head", "."))

    def test_review_retains_raw_hold_and_historical_adaptation_evidence(self):
        from argparse import Namespace
        with tempfile.TemporaryDirectory() as directory:
            entry = {"outcome": "integrated", "raw_upstream": {"outcome": "held"},
                     "accepted_adaptation": {"release_commit": "released"},
                     "historical_review_before_reconciliation": {"outcome": "held"}}
            sync.save(Path(directory) / sync.LEDGER, {"schema": 1, "commits": {"abc": entry}})
            with patch.object(sync, "git", side_effect=["reviewed-head", ""]):
                sync.review({"id": "run", "base": "base", "worktree": directory, "commits": [{"sha": "abc"}]},
                            Namespace(commit="abc", outcome="integrated", reason="Rechecked unchanged adaptation"))
            saved = json.loads((Path(directory) / sync.LEDGER).read_text())["commits"]["abc"]
            for key in ("raw_upstream", "accepted_adaptation", "historical_review_before_reconciliation"):
                self.assertEqual(saved[key], entry[key])


    def test_shipped_adaptation_retains_raw_and_modified_implementation_holds(self):
        sha = "a" * 40
        entry = {"outcome": "integrated", "raw_upstream": {"outcome": "held"},
                 "accepted_adaptation": {"release_commit": "released", "protected_blobs": {"cache.kt": "blob"}}}
        run = {"commits": [{"sha": sha}], "base": "base", "upstream": "up", "worktree": "unused"}
        def ancestry(a, b, **kwargs):
            return a == "released" and b == "base"
        def commands(*args, **kwargs):
            if args[0] == "log": return ""
            if args[0] == "rev-parse": return "blob"
            return "- " + sha
        with patch.object(sync, "ancestor", side_effect=ancestry), patch.object(sync, "git", side_effect=commands):
            sync.enforce_held_changes(run, {sha: entry}, "head")
            entry["requires_decision"] = True
            with self.assertRaises(RuntimeError): sync.enforce_held_changes(run, {sha: entry}, "head")
            entry["requires_decision"] = False
            with patch.object(sync, "git", side_effect=lambda *a, **k: "changed" if a[0] == "rev-parse" else commands(*a, **k)):
                with self.assertRaises(RuntimeError): sync.enforce_held_changes(run, {sha: entry}, "head")
            with patch.object(sync, "git", side_effect=lambda *a, **k: "" if a[0] == "cherry" and a[1] == "base" else commands(*a, **k)):
                with self.assertRaises(RuntimeError): sync.enforce_held_changes(run, {sha: entry}, "head")
            with patch.object(sync, "ancestor", return_value=True):
                with self.assertRaisesRegex(RuntimeError, "ancestry"): sync.enforce_held_changes(run, {sha: entry}, "head")
            with patch.object(sync, "git", side_effect=lambda *a, **k: "(cherry picked from commit " + sha + ")" if a[0] == "log" else commands(*a, **k)):
                with self.assertRaisesRegex(RuntimeError, "cherry-picked"): sync.enforce_held_changes(run, {sha: entry}, "head")


    def test_explicit_shipped_successor_keeps_original_and_raw_holds(self):
        sha = "a" * 40
        entry = {"outcome": "integrated", "raw_upstream": {"outcome": "held"},
                 "accepted_adaptation": {"release_commit": "original", "protected_blobs": {"cache.kt": "old"}},
                 "accepted_adaptation_successors": [
                     {"release_commit": "approved-release", "protected_blobs": {"cache.kt": "new"}}]}
        run = {"commits": [{"sha": sha}], "base": "base", "upstream": "up", "worktree": "unused"}
        def ancestor(a, b, **kwargs): return b == "base" and a in ("original", "approved-release")
        def commands(*args, **kwargs):
            if args[0] == "log": return ""
            if args[0] == "rev-parse": return "new"
            return "- " + sha
        with patch.object(sync, "ancestor", side_effect=ancestor), patch.object(sync, "git", side_effect=commands):
            sync.enforce_held_changes(run, {sha: entry}, "head")
            self.assertEqual(entry["accepted_adaptation"]["protected_blobs"], {"cache.kt": "old"})
            self.assertEqual(entry["raw_upstream"], {"outcome": "held"})
            with patch.object(sync, "git", side_effect=lambda *a, **k: "modified" if a[0] == "rev-parse" and a[1].startswith("head:") else commands(*a, **k)):
                with self.assertRaises(RuntimeError): sync.enforce_held_changes(run, {sha: entry}, "head")
            entry["requires_decision"] = True
            with self.assertRaises(RuntimeError): sync.enforce_held_changes(run, {sha: entry}, "head")

    def test_rc6_accepts_only_reviewed_blobs_and_keeps_raw_hold(self):
        upstream = "2b4b640a85de7d6fd554f9ec0e5187529d88c8dc"
        approved = "1539ec9e25961384657df39021a5238a1eccc3d0"
        paths = {
            "app/src/main/java/com/nuvio/tv/data/local/StreamLinkCacheDataStore.kt": "743f67457a12b143c000f18f83e1a67028514437",
            "app/src/main/java/com/nuvio/tv/ui/screens/player/StreamSourcesSidePanel.kt": "8ccff738b8c45b403393ed8f6c361674b5c404e8",
            "app/src/test/java/com/nuvio/tv/ui/screens/player/CurrentStreamIndexTest.kt": "ced6d70c966041b7a1f20d55453032194596259e",
        }
        record = {"outcome": "integrated", "approved_rc6_revision": approved, "raw_upstream": {"outcome": "held"},
                  "accepted_adaptation": {"protected_blobs": dict.fromkeys(paths, "historical")}}
        run = {"commits": [{"sha": upstream}], "base": "base", "upstream": "up", "worktree": "unused"}
        actual = dict(paths)
        def git(*args, **kwargs):
            if args[0] == "rev-parse":
                return actual[args[1].split(":", 1)[1]]
            return "- " + upstream if args[0] == "cherry" else ""
        with patch.object(sync, "git", side_effect=git), patch.object(sync, "ancestor", side_effect=lambda a,b,**k: a != upstream):
            sync.enforce_held_changes(run, {upstream: record}, "head")
            for path, blob in paths.items():
                actual[path] = "different"
                with self.assertRaises(RuntimeError):
                    sync.enforce_held_changes(run, {upstream: record}, "head")
                actual[path] = blob
            with self.assertRaises(RuntimeError):
                sync.enforce_held_changes(run, {upstream: dict(record, requires_decision=True)}, "head")
        with patch.object(sync, "ancestor", return_value=True):
            with self.assertRaisesRegex(RuntimeError, "held change is included"):
                sync.enforce_held_changes(run, {upstream: record}, "head")

    def test_successor_cannot_drop_protected_files_or_pin_unreleased_source(self):
        sha = "a" * 40
        entry = {"outcome": "integrated", "raw_upstream": {"outcome": "held"},
                 "accepted_adaptation": {"release_commit": "old", "protected_blobs": {"cache.kt": "old", "panel.kt": "old"}},
                 "accepted_adaptation_successors": [{"release_commit": "new", "protected_blobs": {"cache.kt": "blob"}}]}
        run = {"commits": [{"sha": sha}], "base": "base", "upstream": "up", "worktree": "unused"}
        def commands(*a, **k): return "" if a[0] == "log" else "different" if a[0] == "rev-parse" else "- " + sha
        with patch.object(sync, "ancestor", side_effect=lambda a, b, **k: b == "base"), patch.object(sync, "git", side_effect=commands):
            with self.assertRaises(RuntimeError): sync.enforce_held_changes(run, {sha: entry}, "head")
            entry["accepted_adaptation_successors"][0]["protected_blobs"]["panel.kt"] = "blob"
            with self.assertRaises(RuntimeError): sync.enforce_held_changes(run, {sha: entry}, "head")

    def test_incomplete_candidate_cannot_overwrite_integrated_or_held_history(self):
        previous = {"commits": {"a": {"outcome": "integrated"}, "b": {"outcome": "held"}}}
        for sha in previous["commits"]:
            with self.subTest(sha=sha), self.assertRaisesRegex(RuntimeError, "historical review"):
                sync.require_ledger_continuity(previous, {"commits": {sha: previous["commits"][sha]}})
        sync.require_ledger_continuity(previous, previous)

    def test_preserved_candidate_is_reused_until_merged_and_moving_ref_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            pending = {"head": "a" * 40, "branch": "automation/upstream-20261108T221656Z-e8f1f6",
                       "runs": ["20261108T221656Z-e8f1f6"]}
            sync.save(root / "pending-integration.json", pending)
            with patch.object(sync, "git", return_value=pending["head"]), patch.object(sync, "ancestor") as merged:
                merged.return_value = False
                self.assertEqual(sync.pending_candidate(root, root, "dev"), pending)
                merged.return_value = True
                self.assertIsNone(sync.pending_candidate(root, root, "dev"))
            with patch.object(sync, "git", return_value="b" * 40), self.assertRaisesRegex(RuntimeError, "moved"):
                sync.pending_candidate(root, root, "dev")

    def test_legacy_device_probe_fails_without_issuing_a_command(self):
        with patch.object(sync, "command") as command, self.assertRaisesRegex(RuntimeError, "disabled"):
            sync.probe_device({})
        command.assert_not_called()

    def test_explicit_publication_hold_prevents_git_push_and_workflow_dispatch(self):
        from argparse import Namespace
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            sync.save(root / "automation/publication-hold.json", {"schema": 1, "hold": True})
            sync.save(root / "publication-enabled.json", {"dry_run": "previously-passed"})
            with patch.object(sync, "git") as git, patch.object(sync, "command") as command:
                with self.assertRaisesRegex(RuntimeError, "publication hold is active"):
                    sync.publish({"dry_run": False, "worktree": str(root)}, root, Namespace(notes="notes.md"))
                git.assert_not_called()
                command.assert_not_called()

    def test_hold_requires_an_explicit_boolean_and_legacy_absence_is_supported(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            sync.assert_release_allowed(root)
            sync.save(root / "automation/publication-hold.json", {"schema": 1, "hold": "false"})
            with self.assertRaisesRegex(RuntimeError, "Malformed publication hold"):
                sync.assert_release_allowed(root)
            sync.save(root / "automation/publication-hold.json", {"schema": 1, "hold": False})
            sync.assert_release_allowed(root)

    def test_new_publications_still_wait_for_all_active_release_jobs(self):
        jobs={"workflow_runs":[{"id":1,"status":"in_progress","head_sha":"ours"},
                               {"id":2,"status":"queued","head_sha":"other"},
                               {"id":3,"status":"completed","head_sha":"ours"}]}
        with patch.object(sync,"api",return_value=jobs):
            self.assertEqual(sync.active_releases(),[1,2])

    def test_cleanup_waits_only_for_its_own_release_commit(self):
        jobs={"workflow_runs":[{"id":1,"status":"completed","head_sha":"ours"},
                               {"id":2,"status":"in_progress","head_sha":"other"}]}
        with patch.object(sync,"api",return_value=jobs):
            self.assertEqual(sync.active_releases(head="ours"),[])
            self.assertEqual(sync.active_releases(head="other"),[2])

    def test_published_functionality_wins_over_lagging_dev(self):
        with patch.object(sync, "ancestor", side_effect=[True]):
            self.assertEqual(sync.choose_base("old-dev", "released-tv-mix"), "released-tv-mix")

    def test_development_advances_released_baseline(self):
        with patch.object(sync, "ancestor", side_effect=[False, True]):
            self.assertEqual(sync.choose_base("new-dev", "released"), "new-dev")

    def test_diverged_branches_require_review(self):
        with patch.object(sync, "ancestor", return_value=False):
            with self.assertRaisesRegex(RuntimeError, "diverged"):
                sync.choose_base("dev", "release")

    def test_dry_run_never_publishes(self):
        with self.assertRaisesRegex(RuntimeError, "Dry runs"):
            sync.gate({"dry_run": True}, Path("unused"))

    def test_publication_disabled_without_successful_dry_run(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(RuntimeError, "not enabled"):
                sync.gate({"dry_run": False}, Path(directory))

    def test_shared_lock_rejects_other_run(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            sync.save(path / "lock.json", {"run": "20261104T000000Z-123456"})
            with self.assertRaisesRegex(RuntimeError, "own the shared lock"):
                sync.load_run(path, "20261104T000000Z-abcdef")

    def test_path_traversal_is_not_a_run_id(self):
        with self.assertRaisesRegex(RuntimeError, "Invalid run id"):
            sync.load_run(Path("unused"), "../../config")

    def test_review_change_invalidates_test_and_device_evidence(self):
        from argparse import Namespace
        with tempfile.TemporaryDirectory() as directory:
            run = {"worktree": directory, "commits": [{"sha": "abc"}], "id": "run", "base": "base",
                   "validation": {"passed": True}, "compatibility": {"preserved": True}, "device": {"status": "passed"}}
            sync.review(run, Namespace(commit="abc", outcome="held", reason="Episode identity overlap"))
            self.assertIsNone(run["validation"])
            self.assertIsNone(run["compatibility"])
            self.assertIsNone(run["device"])
            self.assertEqual(json.loads((Path(directory) / sync.LEDGER).read_text())["commits"]["abc"]["outcome"], "held")

    def test_failed_validation_retry_clears_persisted_pass(self):
        run = {"id": "20261104T000000Z-abcdef", "validation": {"passed": True},
               "compatibility": {"preserved": True}, "device": {"status": "passed"}}
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            state = root / ".upstream-sync"
            sync.save(state / "lock.json", {"run": run["id"]})
            sync.save(state / "runs" / f"{run['id']}.json", run)
            with patch.object(sync, "root_dir", return_value=root), patch.object(sync, "validation", side_effect=RuntimeError("failed")), \
                 patch("sys.argv", ["upstream_sync.py", "validate", "--run", run["id"]]):
                with self.assertRaisesRegex(RuntimeError, "failed"):
                    sync.main()
            saved = json.loads((state / "runs" / f"{run['id']}.json").read_text())
            self.assertIsNone(saved["validation"])
            self.assertIsNone(saved["compatibility"])
            self.assertIsNone(saved["device"])

    def test_git_facade_cannot_push_or_override_the_worktree(self):
        for argv in (["push", "--force"], ["status", "-C", "elsewhere"], ["add", "-f", "local.properties"]):
            with self.subTest(argv=argv), self.assertRaises(RuntimeError):
                sync.worktree_git({"worktree": "unused"}, argv)

    def test_configuration_excludes_personal_tmdb_and_signing_material(self):
        from argparse import Namespace
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            source = root / "approved.properties"
            source.write_text("NUVIO_SUPABASE_URL=https://project.invalid\nTMDB_API_KEY=personal-test-only\n"
                              "TMDB_READ_ACCESS_TOKEN=personal-test-token\nNUVIO_RELEASE_KEY_PASSWORD=secret-test\n"
                              "sdk.dir=old-sdk\n", encoding="utf-8")
            target = root / "worktree"
            target.mkdir()
            sync.configure({"worktree": str(target)}, Namespace(properties=str(source), sdk=None), root)
            for name in ("local.properties", "local.dev.properties"):
                text = (target / name).read_text()
                self.assertIn("NUVIO_SUPABASE_URL=", text)
                self.assertNotIn("TMDB", text)
                self.assertNotIn("NUVIO_RELEASE_", text)
                self.assertNotIn("sdk.dir", text)

    def test_merge_only_resolution_is_not_lost_from_review_inventory(self):
        import subprocess
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            def git(*args): return sync.git(*args, cwd=root)
            git("init", "--initial-branch=main")
            git("config", "user.name", "Sync safety test")
            git("config", "user.email", "sync-test@example.invalid")
            fixture = root / "identity.txt"
            fixture.write_text("base\n")
            git("add", "identity.txt"); git("commit", "-m", "base")
            base = git("rev-parse", "HEAD")
            git("switch", "-c", "left")
            fixture.write_text("left implementation\n")
            git("commit", "-am", "left")
            git("switch", "-c", "right", base)
            fixture.write_text("right implementation\n")
            git("commit", "-am", "right")
            conflict = subprocess.run(["git", "merge", "left", "--no-commit"], cwd=root, capture_output=True)
            self.assertEqual(conflict.returncode, 1)
            fixture.write_text("new identity decision introduced only by merge\n")
            git("add", "identity.txt"); git("commit", "-m", "resolve identity")
            merge = git("rev-parse", "HEAD")
            inventory = sync.upstream_inventory(base, merge, root, {"commits": {}})
            self.assertEqual(len(inventory), 3)
            resolution = next(c for c in inventory if c["sha"] == merge)
            self.assertTrue(resolution["is_merge"])
            self.assertEqual(resolution["files"], ["identity.txt"])
            self.assertIsNone(resolution["previous_review"])

    def test_lint_approval_cannot_promote_a_protected_functional_hold(self):
        from argparse import Namespace
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / sync.LEDGER
            sync.save(path, {"schema":1, "commits":{"abc":{"outcome":"held", "requires_decision":True}}})
            run = {"worktree":directory, "commits":[{"sha":"abc"}], "id":"run", "base":"base"}
            with self.assertRaisesRegex(RuntimeError, "maintainer's design decision"):
                sync.review(run, Namespace(commit="abc", outcome="integrated", reason="Lint passed"))
            self.assertEqual(json.loads(path.read_text())["commits"]["abc"]["outcome"], "held")

    def test_held_cherry_pick_is_blocked_even_without_upstream_ancestry(self):
        sha = "a" * 40
        run = {"worktree":"unused", "commits":[{"sha":sha}], "base":"base", "upstream":"upstream"}
        ledger = {sha:{"outcome":"held"}}
        with patch.object(sync,"ancestor",return_value=False), \
             patch.object(sync,"git",return_value=f"(cherry picked from commit {sha})"):
            with self.assertRaisesRegex(RuntimeError,"cherry-picked"):
                sync.enforce_held_changes(run,ledger,"candidate")

    def test_patch_equivalent_held_change_is_also_blocked(self):
        sha = "a" * 40
        run = {"worktree":"unused", "commits":[{"sha":sha}], "base":"base", "upstream":"upstream"}
        with patch.object(sync,"ancestor",return_value=False), patch.object(sync,"git",side_effect=["", "- "+sha]):
            with self.assertRaisesRegex(RuntimeError,"patch is present"):
                sync.enforce_held_changes(run,{sha:{"outcome":"held"}},"candidate")

    def test_cleanup_refuses_another_development_worktree(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory).resolve()
            build=root/".worktrees/beta6-release/app/build"
            build.mkdir(parents=True)
            sentinel=build/"active-output"; sentinel.write_text("keep")
            with self.assertRaisesRegex(RuntimeError,"known worktree names"):
                sync.retire_build_outputs({"worktree":str(build.parents[1])},root,root/".upstream-sync")
            self.assertTrue(sentinel.exists())

    def test_completed_run_cleanup_preserves_sources_evidence_and_held_apk(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory).resolve()
            tree=root/".worktrees/upstream-20261104T000000Z-abcdef"
            build=tree/"app/build"
            (build/"reports").mkdir(parents=True)
            (build/"reports/result.txt").write_text("pass")
            apk=build/"outputs/apk/full/debug/app-full-armeabi-v7a-debug.apk"
            apk.parent.mkdir(parents=True); apk.write_bytes(b"fixture")
            source=tree/"app/unchanged-source.kt"; source.write_text("keep")
            run={"id":"20261104T000000Z-abcdef","worktree":str(tree),"publication":None}
            state=root/".upstream-sync"
            sync.retire_build_outputs(run,root,state)
            self.assertTrue(source.exists())
            self.assertFalse(build.exists())
            self.assertTrue((state/"evidence"/run["id"]/"reports/result.txt").exists())
            self.assertTrue((state/"artifacts"/run["id"]/apk.name).exists())

    def test_locked_generated_file_is_deferred_without_stranding_finished_run(self):
        import os
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory).resolve()
            tree=root/".worktrees/upstream-20261104T000000Z-abcdef"
            build=tree/"app/build"; build.mkdir(parents=True)
            run={"id":"20261104T000000Z-abcdef","worktree":str(tree),"publication":{"verified":True}}
            def locked(path,onerror):
                error=PermissionError("fixture locked by shared worker")
                onerror(os.unlink,str(Path(path)/"locked.jar"),(PermissionError,error,None))
            with patch.object(sync.shutil,"rmtree",side_effect=locked):
                sync.retire_build_outputs(run,root,root/".upstream-sync")
            self.assertEqual(run["storage"]["cleanup_pending"][0]["path"],"locked.jar")
            self.assertTrue(build.exists())

    def test_deferred_cleanup_never_touches_a_reused_worktree(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory).resolve(); state=root/".upstream-sync"
            tree=root/".worktrees/upstream-20261104T000000Z-abcdef"; tree.mkdir(parents=True)
            old={"id":"20261104T000000Z-abcdef","worktree":str(tree),"finished_utc":"done",
                 "finished_head":"original", "storage":{"cleanup_pending":[{"path":"locked.jar"}]}}
            sync.save(state/"runs"/(old["id"]+".json"),old)
            with patch.object(sync,"git",return_value="new-development-head"), \
                 patch.object(sync,"retire_build_outputs") as cleanup:
                sync.retry_pending_cleanup(root,state)
                cleanup.assert_not_called()


if __name__ == "__main__":
    unittest.main()
