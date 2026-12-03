import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from mobile_release_scope import checks


class MobileReleaseScopeTest(unittest.TestCase):
    def test_version_or_notes_use_basic_smoke(self):
        self.assertEqual(checks(["releases/mobile-v1.0.3.md", "app/build.gradle.kts"]),
                         {"trailers": "false", "providers": "false", "smoke": "--catalog-only"})

    def test_trailer_view_uses_rendering_fixture(self):
        self.assertEqual(checks(["app/src/mobile/java/com/nuvio/tv/mobile/MobileTitleExtras.kt"]),
                         {"trailers": "true", "providers": "false", "smoke": "--catalog-only"})

    def test_provider_and_download_changes_compose(self):
        self.assertEqual(checks(["app/src/main/java/com/nuvio/tv/livetv/StalkerClient.kt",
                                 "app/src/mobile/java/com/nuvio/tv/mobile/MobileDownloads.kt"]),
                         {"trailers": "false", "providers": "true", "smoke": "--extended"})

    def test_smoke_harness_change_exercises_each_path(self):
        self.assertEqual(checks(["scripts/mobile_smoke.py"]),
                         {"trailers": "true", "providers": "true", "smoke": "--extended"})
