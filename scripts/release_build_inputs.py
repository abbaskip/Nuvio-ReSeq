"""Transfer locally signed release inputs to the ordinary CI verification jobs."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

from verify_apk_services import approved_registrations
from prepare_release_apks import ABIS, verify_source_revision


def gh(*args):
    return subprocess.check_output(["gh", *args], text=True).strip()


def input_files(flavor):
    build = Path("app/build")
    variant = flavor + "Release"
    cap = variant[0].upper() + variant[1:]
    apk_dir = build / "outputs/apk" / flavor / "release"
    files = [apk_dir / f"app-{flavor}-{abi}-release.apk" for abi in ("universal", *ABIS)]
    files += [apk_dir / "output-metadata.json",
              build / f"intermediates/merged_art_profile/{variant}/merge{cap}ArtProfile/baseline-prof.txt"]
    if flavor == "full":
        files.append(build / f"outputs/mapping/{variant}/mapping.txt")
    else:
        files.append(build / f"intermediates/merged_manifests/{variant}/process{cap}Manifest/universal/AndroidManifest.xml")
    return files


def digest(path):
    with path.open("rb") as stream:
        checksum = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            checksum.update(chunk)
        return checksum.hexdigest()


def build(flavor, reference_apk, gradle_args):
    # Recover the registered IDs by fingerprint, including the client for pre-V2 tokens.
    # Override stale local.properties and local.dev.properties for this process only.
    clients = approved_registrations(reference_apk)
    env = os.environ | {"RESEQ_" + name: value for name, value in clients.items()}
    gradle = str(Path("gradlew.bat" if os.name == "nt" else "gradlew").resolve())
    variant = f"{flavor.capitalize()}Release"
    # Local signing prepares the inputs. The release workflow owns lint and tests.
    local_signing_args = [] if env.get("GITHUB_ACTIONS") == "true" else ["-x", f":app:lintVital{variant}"]
    subprocess.run([gradle, f":app:assemble{variant}", *local_signing_args,
                    "-PuseLocalFfmpegDecoder=false", "-Pkotlin.compiler.execution.strategy=in-process",
                    "--console=plain", *gradle_args], env=env, check=True)


def transfer(action, flavor):
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    tag = f"build-inputs-{flavor}-{head}"
    repo = ["--repo", "abbaskip/Nuvio-ReSeq"]
    files = input_files(flavor)
    apks = [p for p in files if p.suffix == ".apk"]
    with tempfile.TemporaryDirectory() as temp:
        manifest = Path(temp) / "inputs.json"
        if action == "stage":
            verify_source_revision(apks, head)
            ids = approved_registrations(apks[0])
            for path in files:
                if path.suffix != ".apk":
                    data = path.read_bytes()
                    if any(value.encode() in data for value in ids.values()):
                        raise ValueError(f"Tracker registration outside APK: {path.name}")
            manifest.write_text(json.dumps({p.name: digest(p) for p in files}), encoding="utf-8")
            # Draft only. Final tags, releases and channels belong to the release workflows.
            gh("release", "create", tag, *repo, "--draft", "--target", head, "--title", tag,
               "--notes", "Private signed inputs for release verification.", *map(str, files), str(manifest))
        else:
            received = Path("build/signed-inputs")
            release = json.loads((received / "draft.json").read_text())
            manifest = received / "inputs.json"
            names = {p.name for p in files}
            if not release["isDraft"] or release["targetCommitish"] != head or {
                    a["name"] for a in release["assets"]} != names | {manifest.name}:
                raise ValueError("Staging release must be a complete draft for this exact commit")
            if {p.name for p in received.iterdir()} != names | {"draft.json", manifest.name}:
                raise ValueError("Unexpected files in signed input handoff")
            saved = json.loads(manifest.read_text())
            if set(saved) != names:
                raise ValueError("Incomplete checksum manifest")
            for path in files:
                source = received / path.name
                if digest(source) != saved[path.name]:
                    raise ValueError(f"Staged file differs: {path.name}")
                path.parent.mkdir(parents=True, exist_ok=True)
                shutil.move(str(source), path)
            metadata = json.loads((apks[0].parent / "output-metadata.json").read_text())
            if {e["outputFile"] for e in metadata["elements"]} != {p.name for p in apks}:
                raise ValueError("Gradle metadata must reference exactly the verified input APKs")
            verify_source_revision(apks, head)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["build", "stage", "restore"])
    parser.add_argument("flavor", choices=["full", "mobile"])
    parser.add_argument("--reference-apk", type=Path, help="Previously signed ReSeq APK with the approved tracker registrations")
    args, gradle_args = parser.parse_known_args()
    if args.action == "build":
        if not args.reference_apk:
            parser.error("build requires --reference-apk")
        build(args.flavor, args.reference_apk, gradle_args)
    else:
        if gradle_args or args.reference_apk:
            parser.error("Unexpected arguments for " + args.action)
        transfer(args.action, args.flavor)
