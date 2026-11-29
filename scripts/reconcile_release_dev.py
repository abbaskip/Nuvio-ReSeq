"""Keep published release ancestry on dev using only normal fast-forward pushes."""
import argparse
import re
import subprocess


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def contains(tip, commit):
    result = subprocess.run(["git", "merge-base", "--is-ancestor", commit, tip])
    if result.returncode not in (0, 1):
        result.check_returncode()
    return result.returncode == 0


def remote_dev():
    git("fetch", "--no-tags", "origin", "refs/heads/dev")
    return git("rev-parse", "FETCH_HEAD^{commit}")


def reconcile(tag, expected=None, check_only=False):
    if not re.fullmatch(r"(?:mobile-)?v\d+(?:\.\d+)+(?:-[0-9A-Za-z]+(?:[.-][0-9A-Za-z]+)*)?", tag):
        raise ValueError("Unrecognised release tag: " + tag)
    git("fetch", "--no-tags", "origin", "refs/tags/" + tag)
    release = git("rev-parse", "FETCH_HEAD^{commit}")
    if expected and release != expected:
        raise RuntimeError("Published tag differs from the validated commit")
    dev = remote_dev()
    if not contains(dev, release):
        if not contains(release, dev):
            raise RuntimeError(f"dev {dev} and {tag} {release} diverged. Integrate both histories and validate the merge.")
        if check_only:
            print(f"Remote dev can fast-forward to {tag} at {release}")
            return
        result = subprocess.run(["git", "push", "origin", release + ":refs/heads/dev"])
        dev = remote_dev()
        if not contains(dev, release):
            result.check_returncode()
            raise RuntimeError(f"Remote dev is missing {tag} after push")
    print(f"Verified remote dev {dev} contains {tag} at {release}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("--expected")
    parser.add_argument("--check-only", action="store_true")
    args = parser.parse_args()
    reconcile(args.tag, args.expected, args.check_only)
