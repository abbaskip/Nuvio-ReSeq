"""Select additional emulator journeys based on changes since the last mobile release."""
import re
import sys
from pathlib import Path


def checks(paths):
    common = any(p.startswith((".github/workflows/mobile-alpha.yml", "scripts/mobile_smoke.py",
                               "scripts/mobile_release_smoke.sh", "scripts/mobile_release_scope.py")) for p in paths)
    def changed(pattern):
        return common or any(re.search(pattern, path, re.IGNORECASE) for path in paths)

    trailers = changed(r"trailer|Mobile(Activity|Catalog|TitleExtras|PostPlay)\.kt|ui/screens/detail/MetaDetails|/core/player/|MobileFullscreenTrailerTest")
    providers = changed(r"livetv/(?!sports)|stalker|xtream|MobileLive|MobileSource|Playlist|Iptv")
    extended = changed(r"Mobile(Downloads|Settings|Navigation|Account|Catalog|Activity)|[Cc]asting|/download/|/playbackqueue/|/discovery/|[Oo]ffline|/backup/|[Dd]rive")
    return {"trailers": str(trailers).lower(), "providers": str(providers).lower(),
            "smoke": "--extended" if extended else "--catalog-only"}


if __name__ == "__main__":
    for key, value in checks(Path(sys.argv[1]).read_text(encoding="utf-8").splitlines()).items():
        print(f"{key}={value}")
