from pathlib import Path
import unittest

from update_mobile_downloads import END, START, update_readme


ROOT = Path(__file__).resolve().parents[2]


def publication(version, *, action="published", draft=False):
    return {
        "action": action,
        "release": {
            "tag_name": f"mobile-v{version}",
            "draft": draft,
            "assets": [
                {"name": name, "state": "uploaded", "size": 10}
                for name in (
                    f"Nuvio-ReSeq-Mobile-v{version}-universal.apk",
                    f"Nuvio-ReSeq-Mobile-v{version}-arm64-v8a.apk",
                    "SHA256SUMS.txt",
                )
            ],
        },
    }


class MobileDownloadsTest(unittest.TestCase):
    def setUp(self):
        self.readme = (ROOT / "README.md").read_text(encoding="utf-8")
        self.before, block = self.readme.split(START)
        _, self.after = block.split(END)

    def test_updates_release_notes_and_both_apks_only_in_mobile_block(self):
        version = "9.0.0-beta.3.4.10"
        event = publication(version)
        updated = update_readme(self.readme, event)
        before, block = updated.split(START)
        downloads, after = block.split(END)
        self.assertEqual((before, after), (self.before, self.after))
        self.assertIn(f"/releases/tag/mobile-v{version}", downloads)
        self.assertIn("ReSeq Mobile 9.0.0 Beta 3.4.10 release notes", downloads)
        for abi in ("universal", "arm64-v8a"):
            self.assertIn(f"/download/mobile-v{version}/Nuvio-ReSeq-Mobile-v{version}-{abi}.apk", downloads)
        self.assertEqual(updated, update_readme(updated, event))

    def test_older_events_and_drafts_keep_the_current_links(self):
        latest = update_readme(self.readme, publication("9.0.0-beta.3.4.10"))
        for event in (
            publication("9.0.0-beta.3.4.9"),
            publication("9.0.0-alpha.99"),
            publication("9.0.0-beta.4", draft=True),
            publication("9.0.0-beta.4", action="edited"),
        ):
            with self.subTest(event=event["release"]["tag_name"]):
                self.assertEqual(latest, update_readme(latest, event))

    def test_stable_replaces_beta_and_stays_ahead_of_later_beta_events(self):
        beta = update_readme(self.readme, publication("9.0.0-beta.10"))
        stable = update_readme(beta, publication("9.0.0"))
        self.assertIn("ReSeq Mobile 9.0.0 release notes", stable)
        self.assertIn("mobile-v9.0.0/Nuvio-ReSeq-Mobile-v9.0.0-arm64-v8a.apk", stable)
        self.assertEqual(stable, update_readme(stable, publication("9.0.0-beta.11")))
        self.assertEqual(stable, update_readme(stable, publication("9.0.0")))

    def test_incomplete_release_cannot_replace_links(self):
        event = publication("9.0.0-beta.3.4.10")
        event["release"]["assets"][1]["size"] = 0
        with self.assertRaisesRegex(ValueError, "arm64-v8a.apk"):
            update_readme(self.readme, event)
