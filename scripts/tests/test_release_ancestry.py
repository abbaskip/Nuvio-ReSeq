import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "reconcile_release_dev.py"


class ReleaseAncestryTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.repo = self.root / "repo"
        subprocess.run(["git", "init", "--bare", self.root / "origin"], check=True, capture_output=True)
        subprocess.run(["git", "init", "-b", "dev", self.repo], check=True, capture_output=True)
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("remote", "add", "origin", str(self.root / "origin"))
        self.git("commit", "--allow-empty", "-m", "base")
        self.base = self.git("rev-parse", "HEAD")
        self.git("push", "origin", "dev")
        self.git("switch", "-c", "release")
        self.git("commit", "--allow-empty", "-m", "candidate")
        self.tip = self.git("rev-parse", "HEAD")
        self.tag = "mobile-v0.1.0-beta.3.3"
        self.git("tag", "-a", self.tag, "-m", "published")
        self.git("push", "origin", "refs/tags/" + self.tag)

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.repo, capture_output=True, text=True, check=True).stdout.strip()

    def verify(self, *args):
        return subprocess.run([sys.executable, SCRIPT, self.tag, *args], cwd=self.repo, capture_output=True)

    def test_annotated_tag_fast_forward_and_idempotent_rerun(self):
        self.assertEqual(self.verify("--check-only").returncode, 0)
        self.assertTrue(self.git("ls-remote", "origin", "refs/heads/dev").startswith(self.base))
        for _ in range(2):
            self.assertEqual(self.verify("--expected", self.tip).returncode, 0)
            self.assertTrue(self.git("ls-remote", "origin", "refs/heads/dev").startswith(self.tip))

    def test_mismatched_tag_or_divergent_dev_preserves_remote(self):
        self.assertNotEqual(self.verify("--expected", self.base).returncode, 0)
        self.git("switch", "dev")
        self.git("commit", "--allow-empty", "-m", "concurrent development")
        self.git("push", "origin", "dev")
        self.assertNotEqual(self.verify().returncode, 0)
        self.assertTrue(self.git("ls-remote", "origin", "refs/heads/dev").startswith(self.git("rev-parse", "dev")))
