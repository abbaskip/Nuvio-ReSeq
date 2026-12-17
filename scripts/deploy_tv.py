"""Install a signed TV upgrade and restore ReSeq only if it was in front.

python scripts/deploy_tv.py --serial SERIAL --reference-apk INSTALLED.apk NEW.apk
Specify --aapt, --apksigner and --adb if the Android SDK tools are not on PATH.
"""
from __future__ import annotations

import argparse
import hashlib
from pathlib import Path
import re
import subprocess

from prepare_release_apks import PACKAGE, certificate, identity

LEANBACK = "android.intent.category.LEANBACK_LAUNCHER"
MAIN = "android.intent.action.MAIN"


def digest(apk):
    checksum = hashlib.sha256()
    with apk.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            checksum.update(block)
    return checksum.hexdigest()


def component(output, package=None):
    for line in output.splitlines():
        token = line.strip()
        if re.fullmatch(r"[\w.]+/[\w.$]+", token) and (not package or token.startswith(package + "/")):
            return token
    return None


def foreground(shell):
    value = shell("dumpsys", "activity", "activities")
    match = re.search(r"(?:topResumedActivity|mResumedActivity)\s*[:=].*?\s([\w.]+)/", value)
    return match[1] if match else None


def deploy(adb, apk, previous, expected):
    def shell(*args):
        return adb("shell", *args).strip()

    user = shell("am", "get-current-user")
    if not user.isdecimal():
        raise ValueError("Unknown TV user")
    profile = ("--user", user)

    def installed():
        paths = shell("pm", "path", *profile, PACKAGE).splitlines()
        if len(paths) != 1 or not re.fullmatch(r"package:/data/app/[\w.~=/+-]+/base\.apk", paths[0]):
            raise ValueError("Expected a single installed ReSeq TV APK")
        return shell("sha256sum", paths[0][8:]).split()[0].lower()

    if installed() != previous:
        raise ValueError("The installed app differs from the reference APK")
    home = component(shell("cmd", "package", "resolve-activity", *profile, "--brief",
                           "-a", MAIN, "-c", "android.intent.category.HOME"))
    if re.search(r"SurfaceView.*" + re.escape(PACKAGE), shell("dumpsys", "SurfaceFlinger", "--list")) or \
            "state:started" in shell("dumpsys", "audio"):
        raise ValueError("Playback may be active, leaving the TV unchanged")
    restore = foreground(shell) == PACKAGE and "mWakefulness=Awake" in shell("dumpsys", "power")
    if "Success" not in adb("install", "-r", str(apk)) or installed() != expected:
        raise ValueError("Could not verify the updated TV package")
    print("Installed and verified", apk)
    if not restore or shell("am", "get-current-user") != user or "mWakefulness=Awake" not in shell("dumpsys", "power"):
        return
    current = foreground(shell)
    if current == PACKAGE:
        return
    if not home or current != home.split("/")[0]:
        print("Leaving the new foreground app alone")
        return
    target = component(shell("cmd", "package", "query-activities", *profile, "--brief",
                             "-a", MAIN, "-c", LEANBACK, "-p", PACKAGE), PACKAGE)
    if not target:
        raise ValueError("No active ReSeq TV launcher icon")
    result = shell("am", "start", "-W", *profile, "-a", MAIN, "-c", LEANBACK, "-n", target)
    if "Status: ok" not in result or foreground(shell) != PACKAGE:
        raise ValueError("Installed successfully but could not restore ReSeq to the foreground")
    print("Restored ReSeq to the foreground")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--reference-apk", type=Path, required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--aapt", default="aapt")
    parser.add_argument("--apksigner", default="apksigner")
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    old = identity(args.aapt, args.reference_apk)
    new = identity(args.aapt, args.apk)
    if old[0] != PACKAGE or new[0] != PACKAGE or new[1] <= old[1]:
        parser.error("Expected a newer version of the installed ReSeq TV package")
    if certificate(args.apksigner, args.apk) != certificate(args.apksigner, args.reference_apk):
        parser.error("Signing certificate changed")

    def adb(*command):
        return subprocess.check_output([args.adb, "-s", args.serial, *command], timeout=180,
                                       text=True, encoding="utf-8", errors="replace")

    deploy(adb, args.apk, digest(args.reference_apk), digest(args.apk))


if __name__ == "__main__":
    main()
