"""Check one TV's signed ReSeq release and optionally allow its Android setup switch."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

PACKAGE = "io.github.abbaskip.nuvioreseq"
OP = "ACCESS_RESTRICTED_SETTINGS"


def setup(shell, checksums, allow):
    model = shell("getprop", "ro.product.model")
    user = shell("am", "get-current-user")
    if not user.isdecimal() or not model:
        raise ValueError("Cannot identify the TV user")
    print(f"Device {model}, Android user {user}")
    args = ("--user", user)
    base = shell("pm", "path", *args, PACKAGE).splitlines()[0].removeprefix("package:")
    if not re.fullmatch(r"/data/app/[\w.~=/+-]+/base\.apk", base):
        raise ValueError("Cannot locate the installed ReSeq release")
    digest = shell("sha256sum", base).split()[0].lower()
    hashes = {line.split()[0].lower() for line in checksums.splitlines() if
              re.fullmatch(r"[a-fA-F0-9]{64}\s+Nuvio-ReSeq-v[0-9A-Za-z._-]+\.apk", line)}
    if digest not in hashes:
        raise ValueError("Installed TV APK does not match this release. Use the matching trusted TV checksum file.")
    print("Installed ReSeq TV package matches the release checksum")

    def status():
        line = shell("cmd", "appops", "get", *args, PACKAGE, OP)
        match = re.search(r"ACCESS_RESTRICTED_SETTINGS:\s+(\w+)", line)
        if match:
            return match[1]
        if "No operations" in line:
            return "default"
        raise ValueError("This Android version does not expose the restricted settings check")

    state = status()
    print("Restricted settings", state)
    if state in ("deny", "ignore") and allow:
        if shell("dpm", "list-owners").strip().lower() != "no owners":
            raise ValueError("Cannot confirm an unmanaged device. Ask the device administrator.")
        shell("cmd", "appops", "set", *args, PACKAGE, OP, "allow")
        if status() != "allow":
            raise ValueError("Android did not accept the change")
        print("Restricted settings allowed for ReSeq TV")
    elif state in ("deny", "ignore"):
        print("No settings changed. Use --allow only on your own TV with a trusted release.")
        return
    print("On the TV select Settings > Accessibility > ReSeq TV navigation and confirm.")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial", required=True, help="One already-authorised TV from adb devices")
    p.add_argument("--checksums", type=Path, default=Path(__file__).with_name("SHA256SUMS.txt"))
    p.add_argument("--allow", action="store_true", help="Allow restricted settings for this release only")
    options = p.parse_args()
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
               or Path.home() / "AppData/Local/Android/Sdk")
    adb = shutil.which("adb") or shutil.which("adb", path=str(sdk / "platform-tools"))
    if not adb:
        p.error("Install Android SDK Platform Tools and add adb to PATH")

    def shell(*args):
        return subprocess.check_output([adb, "-s", options.serial, "shell", *args], text=True,
                                       timeout=30, stderr=subprocess.STDOUT).strip()

    setup(shell, options.checksums.read_text(encoding="utf-8"), options.allow)


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.SubprocessError, ValueError, IndexError) as exc:
        sys.exit(f"TV setup failed. Check the device, APK and ADB authorisation. {exc}")
