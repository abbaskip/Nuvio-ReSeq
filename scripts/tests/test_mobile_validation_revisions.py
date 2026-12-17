import unittest
from mobile_validation_revisions import candidates


class MobileValidationRevisionsTest(unittest.TestCase):
    def test_only_instrumentation_changes_can_reuse_the_parent(self):
        paths = ["app/src/androidTest/java/SettingsTest.kt", "app/src/androidTestMobile/assets/fixture.json"]
        self.assertEqual(list(candidates("new", ["old"], paths)), ["new", "old"])

    def test_other_inputs_require_the_release_revision(self):
        for path in ["app/src/main/java/Player.kt", "app/src/test/java/PlayerTest.kt",
                     "app/src/testMobile/java/TrackerTest.kt", "app/src/androidTestExtra/Sample.kt",
                     "app/build.gradle.kts", "scripts/ci.gradle", ".github/workflows/reseq-release.yml"]:
            with self.subTest(path=path):
                self.assertEqual(list(candidates("new", ["old"], ["app/src/androidTest/F.kt", path])), ["new"])

    def test_a_merge_root_or_empty_diff_requires_the_exact_revision(self):
        for parents, paths in [([], ["app/src/androidTest/F.kt"]), (["a", "b"], ["app/src/androidTest/F.kt"]),
                               (["a"], [])]:
            self.assertEqual(list(candidates("new", parents, paths)), ["new"])

