import json
import unittest
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

from mobile_smoke import fixture


class MobileMixFixtureTest(unittest.TestCase):
    def test_archive_playback_records_the_requested_episode_after_accepting_its_headers(self):
        with fixture() as (_, port, _, _, played_files, _):
            host = f"http://127.0.0.1:{port}"
            expected = []
            for episode in (1, 2):
                with urlopen(f"{host}/archive/stream/series/qaseries%3A1%3A{episode}.json", timeout=5) as metadata:
                    stream = json.load(metadata)["streams"][0]
                path = urlsplit(stream["url"]).path
                self.assertEqual(path, f"/files/qaseries:1:{episode}/archive.mp4")
                with self.assertRaises(HTTPError) as rejected:
                    urlopen(host + path, timeout=5)
                rejected.exception.close()
                self.assertEqual(rejected.exception.code, 403)
                self.assertEqual(played_files, expected)
                request = Request(host + path, headers=stream["behaviorHints"]["proxyHeaders"]["request"])
                with urlopen(request, timeout=5) as video:
                    self.assertEqual(video.headers.get_content_type(), "video/mp4")
                    self.assertGreater(len(video.read()), 0)
                expected.append(path)
                self.assertEqual(played_files, expected)
