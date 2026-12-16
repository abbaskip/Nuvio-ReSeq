import contextlib
import io
import unittest
from unittest.mock import Mock
from tv_accessibility import OP, PACKAGE, setup


class TvAccessTests(unittest.TestCase):
    checksums = ("a" * 64) + "  Nuvio-ReSeq-v2.0.0-beta.1.1-armeabi-v7a.apk"

    def run_setup(self, mode="deny", allow=False, owners="no owners", digest="a", after="allow"):
        self.shell = Mock(side_effect=[
            "Android TV", "12", "package:/data/app/~~xyz/abc==/base.apk",
            digest * 64 + "  /data/app/~~xyz/abc==/base.apk", f"{OP}: {mode}",
            owners, "", f"{OP}: {after}"
        ])
        with contextlib.redirect_stdout(io.StringIO()):
            setup(self.shell, self.checksums, allow)

    def writes(self):
        return [c.args for c in self.shell.call_args_list if "set" in c.args or "put" in c.args]

    def test_default_only_reports(self):
        self.run_setup()
        self.assertFalse(self.writes())

    def test_other_apk_is_refused(self):
        with self.assertRaisesRegex(ValueError, "does not match"):
            self.run_setup(allow=True, digest="b")
        self.assertFalse(self.writes())

    def test_managed_device_is_refused(self):
        with self.assertRaisesRegex(ValueError, "administrator"):
            self.run_setup(allow=True, owners="1 owner")
        self.assertFalse(self.writes())

    def test_grant_only_for_selected_user_and_package(self):
        self.run_setup(allow=True)
        self.assertEqual([("cmd", "appops", "set", "--user", "12", PACKAGE, OP, "allow")], self.writes())
        self.shell.assert_called_with("cmd", "appops", "get", "--user", "12", PACKAGE, OP)

    def test_already_allowed(self):
        self.run_setup(allow=True, mode="allow")
        self.assertFalse(self.writes())

    def test_rejected_grant_is_reported(self):
        with self.assertRaisesRegex(ValueError, "did not accept"):
            self.run_setup(allow=True, after="deny")


if __name__ == "__main__":
    unittest.main()
