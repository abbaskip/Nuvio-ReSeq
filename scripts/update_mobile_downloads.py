"""Point the README downloads at the verified assets of a published mobile release."""
import json
from pathlib import Path
import re
import sys


START = "<!-- mobile-downloads:start -->"
END = "<!-- mobile-downloads:end -->"
MOBILE_TAG = r"mobile-v(\d+\.\d+\.\d+)(?:-(alpha|beta)\.(\d+(?:\.\d+)*))?"


def version_order(match: re.Match[str]) -> tuple[tuple[int, ...], int, tuple[int, ...]]:
    core, channel, revision = match.groups()
    phase = {"alpha": 0, "beta": 1, None: 2}[channel]
    return tuple(map(int, core.split("."))), phase, tuple(map(int, revision.split("."))) if revision else ()


def version_label(match: re.Match[str]) -> str:
    core, channel, revision = match.groups()
    return f"{core} {channel.title()} {revision}" if channel else core


def update_readme(readme: str, event: dict) -> str:
    release = event["release"]
    incoming = re.fullmatch(MOBILE_TAG, release["tag_name"])
    if event["action"] != "published" or release["draft"] or not incoming:
        return readme

    before, _, rest = readme.partition(START)
    downloads, end, after = rest.partition(END)
    link = re.search(r"/releases/tag/([^\s)]+)\)", downloads)
    previous = re.fullmatch(MOBILE_TAG, link[1]) if link else None
    if readme.count(START) != 1 or readme.count(END) != 1 or not end or not previous:
        raise ValueError("Expected one marked README block with a mobile release link")

    if version_order(incoming) < version_order(previous):
        return readme

    tag = incoming[0]
    version = tag.removeprefix("mobile-v")
    universal = f"Nuvio-ReSeq-Mobile-v{version}-universal.apk"
    arm64 = f"Nuvio-ReSeq-Mobile-v{version}-arm64-v8a.apk"
    uploaded = {
        asset["name"] for asset in release["assets"]
        if asset["state"] == "uploaded" and asset["size"] > 0
    }
    missing = {universal, arm64, "SHA256SUMS.txt"} - uploaded
    if missing:
        raise ValueError(f"{tag} is missing published assets: {', '.join(sorted(missing))}")

    previous_tag = previous[0]
    previous_version = previous_tag.removeprefix("mobile-v")
    label = version_label(incoming)
    old_label = version_label(previous)
    updated = downloads.replace(previous_tag, tag)
    updated = updated.replace(f"Nuvio-ReSeq-Mobile-v{previous_version}-", f"Nuvio-ReSeq-Mobile-v{version}-")
    updated = updated.replace(f"ReSeq Mobile {old_label} release notes", f"ReSeq Mobile {label} release notes")
    return before + START + updated + END + after


if __name__ == "__main__":
    path = Path("README.md")
    original = path.read_bytes().decode("utf-8")
    event = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    updated = update_readme(original, event)
    if updated != original:
        path.write_bytes(updated.encode("utf-8"))
