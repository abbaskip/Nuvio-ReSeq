import unittest

from deploy_tv import PACKAGE, deploy


class DeployTvTest(unittest.TestCase):
    def setUp(self):
        self.top = PACKAGE
        self.after = "stock.launcher"
        self.installed = False
        self.started = False
        self.video = ""

    def adb(self, *args):
        if args == ("install", "-r", "signed.apk"):
            self.installed = True
            self.top = self.after
            return "Success"
        command = " ".join(args[1:])
        if command == "am get-current-user":
            return "0"
        if command.startswith("pm path "):
            return "package:/data/app/~~abc/test/base.apk"
        if command.startswith("sha256sum "):
            return "new" if self.installed else "old"
        if command.startswith("cmd package resolve-activity "):
            return "stock.launcher/.Home"
        if command == "dumpsys activity activities":
            return "topResumedActivity=ActivityRecord{abc u0 " + self.top + "/.Main t7}"
        if command == "dumpsys power":
            return "mWakefulness=Awake"
        if command == "dumpsys SurfaceFlinger --list":
            return self.video
        if command == "dumpsys audio":
            return ""
        if command.startswith("cmd package query-activities "):
            return "1 activities found:\n    " + PACKAGE + "/.CustomIcon"
        if command.startswith("am start -W "):
            self.assertTrue(command.endswith("-n " + PACKAGE + "/.CustomIcon"))
            self.started = True
            self.top = PACKAGE
            return "Status: ok"
        self.fail(command)

    def test_visible_tv_returns_with_its_selected_icon(self):
        deploy(self.adb, "signed.apk", "old", "new")
        self.assertTrue(self.started)

    def test_background_install_does_not_open(self):
        self.top = self.after
        deploy(self.adb, "signed.apk", "old", "new")
        self.assertFalse(self.started)

    def test_changing_apps_during_install_keeps_the_new_app(self):
        self.after = "another.app"
        deploy(self.adb, "signed.apk", "old", "new")
        self.assertFalse(self.started)

    def test_active_playback_and_wrong_reference_stop_before_install(self):
        with self.assertRaises(ValueError):
            deploy(self.adb, "signed.apk", "other", "new")
        self.video = "SurfaceView " + PACKAGE
        with self.assertRaises(ValueError):
            deploy(self.adb, "signed.apk", "old", "new")
        self.assertFalse(self.installed)
