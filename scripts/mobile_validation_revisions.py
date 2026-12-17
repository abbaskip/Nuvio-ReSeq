"""Find TV validation revisions with the same mobile app and JVM test inputs."""
import subprocess
import sys


INSTRUMENTATION_DIRS = ("app/src/androidTest/", "app/src/androidTestMobile/", "app/src/androidTestFull/")


def candidates(head, parents, paths):
    yield head
    # A merge or a change to any other file needs its own unit-test evidence.
    if len(parents) == 1 and paths and all(path.startswith(INSTRUMENTATION_DIRS) for path in paths):
        yield parents[0]


if __name__ == "__main__":
    head, *parents = subprocess.check_output(
        ["git", "rev-list", "--parents", "-n", "1", sys.argv[1]], text=True
    ).split()
    paths = []
    if len(parents) == 1:
        names = subprocess.check_output(["git", "diff", "--name-only", "--no-renames", "-z", parents[0], head])
        paths = [name.decode("utf-8", "surrogateescape") for name in names.split(b"\0") if name]
    sys.stdout.reconfigure(newline="\n")
    print(*candidates(head, parents, paths), sep="\n")

