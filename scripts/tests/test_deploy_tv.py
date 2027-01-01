import unittest
from unittest.mock import patch

from deploy_tv import NAVIGATION, PACKAGE, deploy


class DeployTvTest(unittest.TestCase):
    def setUp(self):
        self.top = PACKAGE
        self.after = "stock.launcher"
        self.installed = False
        self.started = False
        self.video = ""
        self.navigation = NAVIGATION
        self.running = True
        self.starts = []

    def adb(self, *args):
        if args == ("install", "-r", "signed.apk"):
            self.installed = True
            self.top = self.after
            return "Success"
        command = " ".join(args[1:])
        if command == "am get-current-user":
            return "0"
        if command == "settings --user 0 get secure enabled_accessibility_services":
            return self.navigation
        if command == "dumpsys activity services " + PACKAGE:
            return "* ServiceRecord{abc u0 " + NAVIGATION + "}" if self.running else ""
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
            self.starts.append(args)
            self.started = True
            self.top = PACKAGE
            return "Status: ok"
        self.fail(command)

    def test_relaunch_recreates_only_the_task_and_preserves_navigation(self):
        self.navigation = "another.app/.Service:" + NAVIGATION
        deploy(self.adb, relaunch=True)
        self.assertFalse(self.installed)
        self.assertEqual(len(self.starts), 1)
        self.assertNotIn("-S", self.starts[0])
        self.assertIn("0x10008000", self.starts[0])

    def test_relaunch_leaves_other_apps_and_playback_alone(self):
        self.top = "another.app"
        with self.assertRaises(ValueError):
            deploy(self.adb, relaunch=True)
        self.top = PACKAGE
        self.video = "SurfaceView " + PACKAGE
        with self.assertRaises(ValueError):
            deploy(self.adb, relaunch=True)
        self.assertFalse(self.started)

    @patch("deploy_tv.time.sleep")
    def test_missing_service_after_background_update_is_reported(self, sleep):
        self.top = self.after
        self.running = False
        with self.assertRaisesRegex(ValueError, "navigation did not return"):
            deploy(self.adb, "signed.apk", "old", "new")
        self.assertTrue(self.installed)
        self.assertFalse(self.started)
        self.assertEqual(10, sleep.call_count)

    def test_previously_disabled_service_is_left_alone(self):
        self.navigation = "null"
        self.running = False
        deploy(self.adb, "signed.apk", "old", "new")
        self.assertTrue(self.started)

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
