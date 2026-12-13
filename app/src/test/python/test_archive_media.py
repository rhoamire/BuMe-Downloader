import json
import io
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))
from archive_media import _normalise_youtube_url, _transfer_headers, _url_records, extract_reel, extract_tiktok_video, extract_x_post, extract_youtube_video, extract_youtube_audio


class DataJobRecordTest(unittest.TestCase):
    def test_url_records_skips_two_field_directory_and_error_messages(self):
        records = [
            (1, {"directory": "post"}),
            (2, "https://cdn.example/image.jpg", {"extension": "jpg"}),
            (-1, {"error": "ValueError", "message": "sample"}),
        ]

        self.assertEqual(
            list(_url_records(records, 2)),
            [("https://cdn.example/image.jpg", {"extension": "jpg"})],
        )


class GalleryDlXPostTest(unittest.TestCase):
    def _run(self, records):
        captured = {}

        class Config:
            def clear(self):
                captured["cleared"] = True

            def set(self, section, key, value):
                captured[(section, key)] = value

        class DataJob:
            def __init__(self, url):
                captured["url"] = url
                self.data = records
                self.exception = None

            def run(self):
                pass

        gallery_dl = SimpleNamespace(config=Config(), job=SimpleNamespace(DataJob=DataJob))
        common = SimpleNamespace(Message=SimpleNamespace(Url=2))
        with patch.dict(sys.modules, {
            "gallery_dl": gallery_dl,
            "gallery_dl.extractor": SimpleNamespace(),
            "gallery_dl.extractor.common": common,
        }):
            result = json.loads(extract_x_post("https://x.com/example/status/123"))
        return result, captured

    def test_requests_selected_photo_size_and_queues_ordered_photos_and_videos(self):
        result, captured = self._run([
            (1, {"directory": "ignored"}),
            (2, "https://pbs.twimg.com/media/first.jpg?format=jpg&name=orig", {"extension": "jpg"}),
            (2, "https://video.twimg.com/clip.mp4", {"extension": "mp4"}),
            (2, "https://pbs.twimg.com/media/second.webp?format=webp&name=orig", {"extension": "webp"}),
        ])
        self.assertEqual(captured[(("extractor", "twitter"), "size")], ["orig"])
        self.assertIs(captured[(("extractor", "twitter"), "videos")], True)
        self.assertEqual([item["url"] for item in result], [
            "https://pbs.twimg.com/media/first.jpg?format=jpg&name=orig",
            "https://video.twimg.com/clip.mp4",
            "https://pbs.twimg.com/media/second.webp?format=webp&name=orig",
        ])
        self.assertEqual([item["mediaType"] for item in result], ["IMAGE", "VIDEO", "IMAGE"])

    def test_refuses_variant_other_than_the_selected_size(self):
        captured = {}

        class Config:
            def clear(self): pass
            def set(self, *_): pass

        class DataJob:
            def __init__(self, _url):
                self.data = [(2, "https://pbs.twimg.com/media/photo.jpg?name=large", {"extension": "jpg"})]
                self.exception = None
            def run(self): pass

        with patch.dict(sys.modules, {
            "gallery_dl": SimpleNamespace(config=Config(), job=SimpleNamespace(DataJob=DataJob)),
            "gallery_dl.extractor": SimpleNamespace(),
            "gallery_dl.extractor.common": SimpleNamespace(Message=SimpleNamespace(Url=2)),
        }):
            with self.assertRaisesRegex(RuntimeError, "selected X image size"):
                extract_x_post("https://x.com/example/status/123")

    def test_rejects_unsupported_size_name(self):
        with self.assertRaisesRegex(ValueError, "Unsupported X image size"):
            extract_x_post("https://x.com/example/status/123", "unknown")


class _FakeYoutubeDL:
    def __init__(self, info, options=None):
        self.info = info
        self.options = options or {}

    def __enter__(self):
        return self

    def __exit__(self, *_):
        return False

    def extract_info(self, _url, download=False):
        return self.info

    def urlopen(self, request):
        if "unplayable" in request.url:
            raise RuntimeError("HTTP 403")
        return io.BytesIO(b"v")


class ReelFormatTest(unittest.TestCase):
    def test_selects_best_muxed_direct_stream(self):
        captured = {}

        class YoutubeDL(_FakeYoutubeDL):
            def __init__(self, options):
                captured["options"] = options
                super().__init__({"id": "reel", "formats": [
                    {"url": "https://cdn.example/360.mp4", "height": 360, "vcodec": "h264", "acodec": "aac", "ext": "mp4", "protocol": "https"},
                    {"url": "https://cdn.example/720.mp4", "height": 720, "vcodec": "h264", "acodec": "aac", "ext": "mp4", "protocol": "https"},
                ]})

        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=YoutubeDL)}):
            items = json.loads(extract_reel("https://www.instagram.com/reel/example/"))

        self.assertNotIn("format", captured["options"])
        self.assertEqual(items[0]["url"], "https://cdn.example/720.mp4")
        self.assertEqual(items[0]["mediaType"], "VIDEO")

    def test_forwards_imported_cookie_file_to_ytdlp(self):
        captured = {}

        class YoutubeDL(_FakeYoutubeDL):
            def __init__(self, options):
                captured.update(options)
                super().__init__({"formats": [
                    {"url": "https://cdn.example/video.mp4", "vcodec": "h264", "acodec": "aac", "ext": "mp4", "protocol": "https"},
                ]})

            def extract_info(self, url, download=False):
                captured["url"] = url
                return self.info

        with tempfile.NamedTemporaryFile() as cookie_file:
            with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=YoutubeDL)}):
                extract_reel("https://www.instagram.com/reel/example/", cookie_file.name)
        self.assertEqual(captured["cookiefile"], cookie_file.name)

    def test_video_only_stream_is_not_queued_as_a_complete_reel(self):
        info = {"formats": [
            {"url": "https://cdn.example/video", "vcodec": "h264", "acodec": "none", "protocol": "https"},
        ]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda _opts: _FakeYoutubeDL(info))}):
            with self.assertRaisesRegex(RuntimeError, "did not provide a downloadable video and audio"):
                extract_reel("https://www.instagram.com/reel/example/")

    def test_separate_reel_tracks_are_returned_as_one_merge_task(self):
        info = {"formats": [
            {"url": "https://cdn.example/video", "height": 720, "vcodec": "h264", "acodec": "none", "protocol": "https", "http_headers": {"Referer": "https://www.instagram.com/"}},
            {"url": "https://cdn.example/audio", "abr": 128, "vcodec": "none", "acodec": "aac", "protocol": "https"},
        ]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda _opts: _FakeYoutubeDL(info))}):
            items = json.loads(extract_reel("https://www.instagram.com/reel/example/"))
        self.assertEqual(len(items), 1)
        self.assertEqual(items[0]["mediaType"], "VIDEO_MERGE")
        self.assertEqual(items[0]["url"], "https://cdn.example/video")
        self.assertEqual(items[0]["audioUrl"], "https://cdn.example/audio")


class NewVideoSourceTest(unittest.TestCase):
    def test_youtube_audio_selects_best_standalone_audio_without_video(self):
        info = {"http_headers": {"User-Agent": "SessionAgent"}, "formats": [
            {"url": "https://cdn.example/video.mp4", "vcodec": "h264", "acodec": "aac", "tbr": 3000, "protocol": "https"},
            {"url": "https://cdn.example/128.m4a", "vcodec": "none", "acodec": "aac", "abr": 128, "ext": "m4a", "protocol": "https"},
            {"url": "https://cdn.example/160.webm", "vcodec": "none", "acodec": "opus", "abr": 160, "ext": "webm", "protocol": "https"},
        ]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: _FakeYoutubeDL(info))}):
            item = json.loads(extract_youtube_audio("https://youtu.be/video123"))[0]
        self.assertEqual(item["url"], "https://cdn.example/160.webm")
        self.assertEqual(item["extension"], "webm")
        self.assertEqual(item["mediaType"], "AUDIO")
        self.assertNotIn("audioUrl", item)
        self.assertEqual(item["headers"]["User-Agent"], "SessionAgent")

    def test_youtube_audio_cannot_silently_return_a_video(self):
        info = {"formats": [{"url": "https://cdn.example/video.mp4", "vcodec": "h264", "acodec": "aac", "protocol": "https"}]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: _FakeYoutubeDL(info))}):
            with self.assertRaisesRegex(RuntimeError, "standalone audio stream"):
                extract_youtube_audio("https://youtu.be/video123")

    def test_youtube_audio_rejects_playlists(self):
        with self.assertRaisesRegex(RuntimeError, "single YouTube video link"):
            extract_youtube_audio("https://www.youtube.com/playlist?list=PL123")

    def setUp(self):
        network = patch.dict(sys.modules, {"yt_dlp.networking": SimpleNamespace(Request=lambda url, headers: SimpleNamespace(url=url, headers=headers))})
        network.start()
        self.addCleanup(network.stop)

    def test_transfer_merges_global_and_format_headers_with_scoped_session_cookie(self):
        jar = SimpleNamespace(get_cookie_header=lambda url: "session=secret" if url == "https://cdn.example/video" else None)
        headers = _transfer_headers({"http_headers": {"Referer": "https://www.tiktok.com/@user/video/123", "User-Agent": "SessionAgent"}},
                                    {"url": "https://cdn.example/video", "http_headers": {"Accept": "*/*"}}, jar, "tiktok")
        self.assertEqual(headers["Referer"], "https://www.tiktok.com/@user/video/123")
        self.assertEqual(headers["User-Agent"], "SessionAgent")
        self.assertEqual(headers["Cookie"], "session=secret")

    def test_video_sources_forward_platform_cookies(self):
        captured = []
        info = {"formats": [{"url": "https://cdn.example/video.mp4", "vcodec": "h264", "acodec": "aac", "ext": "mp4", "protocol": "https"}]}
        def factory(options):
            captured.append(options)
            return _FakeYoutubeDL(info)
        with tempfile.NamedTemporaryFile() as cookies:
            with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=factory)}):
                extract_youtube_video("https://youtu.be/video123", cookies.name)
                extract_tiktok_video("https://www.tiktok.com/@user/video/123", cookies.name)
            self.assertEqual([options["cookiefile"] for options in captured], [cookies.name, cookies.name])

    def test_tiktok_does_not_queue_rejected_media_urls(self):
        info = {"formats": [{"url": "https://cdn.example/unplayable.mp4", "vcodec": "h264", "acodec": "aac", "protocol": "https"}]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: _FakeYoutubeDL(info))}):
            with self.assertRaisesRegex(RuntimeError, "TikTok rejected"):
                extract_tiktok_video("https://www.tiktok.com/@user/video/123")

    def test_tiktok_india_redirect_has_actionable_error(self):
        class Redirected(_FakeYoutubeDL):
            def extract_info(self, url, download=False):
                raise RuntimeError("Unsupported URL: https://www.tiktok.com/in/about")
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: Redirected({}))}):
            with self.assertRaisesRegex(RuntimeError, "India availability page"):
                extract_tiktok_video("https://www.tiktok.com/t/example/")

    def test_youtube_login_request_points_to_platform_cookie_import(self):
        class Restricted(_FakeYoutubeDL):
            def extract_info(self, url, download=False):
                raise RuntimeError("Sign in to confirm your age. Use cookies.")
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: Restricted({}))}):
            with self.assertRaisesRegex(RuntimeError, "select YouTube and import"):
                extract_youtube_video("https://m.youtube.com/watch?v=abc123")

    def test_youtube_single_video_uses_shared_ytdlp_and_disables_playlists(self):
        captured = {}

        class YoutubeDL(_FakeYoutubeDL):
            def __init__(self, options):
                captured.update(options)
                super().__init__({"formats": [
                    {"url": "https://cdn.example/video.mp4", "vcodec": "h264", "acodec": "aac", "ext": "mp4", "protocol": "https"},
                ]})

            def extract_info(self, url, download=False):
                captured["url"] = url
                return self.info

        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=YoutubeDL)}):
            items = json.loads(extract_youtube_video("https://youtu.be/video123"))
        self.assertTrue(captured["noplaylist"])
        self.assertEqual(items[0]["url"], "https://cdn.example/video.mp4")
        self.assertEqual(items[0]["mediaType"], "VIDEO")
        self.assertEqual(items[0]["headers"]["Referer"], "https://www.youtube.com/")
        self.assertEqual(captured["url"], "https://www.youtube.com/watch?v=video123")

    def test_youtube_quality_caps_choose_correct_split_stream_and_keep_audio(self):
        formats = [
            {"url": "https://cdn.example/360.mp4", "width": 640, "height": 360, "vcodec": "h264", "acodec": "aac", "protocol": "https"},
            *[{"url": "https://cdn.example/" + str(height), "width": height * 16 // 9, "height": height, "vcodec": "h264", "acodec": "none", "protocol": "https"} for height in (720, 1080, 2160)],
            {"url": "https://cdn.example/audio", "vcodec": "none", "acodec": "aac", "protocol": "https"},
        ]
        for quality, expected in (("720", 720), ("1080", 1080), ("best", 2160)):
            with self.subTest(quality=quality), patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: _FakeYoutubeDL({"formats": formats}))}):
                item = json.loads(extract_youtube_video("https://youtu.be/video123", quality=quality))[0]
                self.assertEqual(item["height"], expected)
                self.assertEqual(item["audioUrl"], "https://cdn.example/audio")

    def test_quality_cap_uses_lower_available_rendition(self):
        info = {"formats": [{"url": "https://cdn.example/480.mp4", "height": 480, "width": 854, "vcodec": "h264", "acodec": "aac", "protocol": "https"}]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: _FakeYoutubeDL(info))}):
            self.assertEqual(json.loads(extract_youtube_video("https://youtu.be/video123", quality="720"))[0]["height"], 480)

    def test_quality_cap_never_silently_exceeds_limit(self):
        info = {"formats": [{"url": "https://cdn.example/1080.mp4", "height": 1080, "width": 1920, "vcodec": "h264", "acodec": "aac", "protocol": "https"}]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: _FakeYoutubeDL(info))}):
            with self.assertRaisesRegex(RuntimeError, "at or below 720p"):
                extract_youtube_video("https://youtu.be/video123", quality="720")

    def test_tiktok_quality_filters_portrait_formats_before_probing(self):
        for quality, expected in (("720", 720), ("1080", 1080), ("best", 1080)):
            formats = [{"url": "https://cdn.example/" + str(width), "width": width, "height": width * 16 // 9,
                        "vcodec": "h264", "acodec": "aac", "protocol": "https"} for width in (720, 1080)]
            with self.subTest(quality=quality), patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda options: _FakeYoutubeDL({"formats": formats}))}):
                self.assertEqual(json.loads(extract_tiktok_video("https://www.tiktok.com/@user/video/123", quality=quality))[0]["width"], expected)

    def test_mobile_youtube_hosts_are_canonicalized(self):
        self.assertEqual(
            _normalise_youtube_url("https://m.youtube.com/shorts/abc123?feature=share"),
            "https://www.youtube.com/shorts/abc123?feature=share",
        )
        self.assertEqual(
            _normalise_youtube_url("https://music.youtube.com/watch?v=abc123"),
            "https://www.youtube.com/watch?v=abc123",
        )

    def test_tiktok_uses_shared_ytdlp_and_has_video_referer(self):
        info = {"formats": [
            {"url": "https://cdn.example/tiktok.mp4", "vcodec": "h264", "acodec": "aac", "ext": "mp4", "protocol": "https"},
        ]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda _options: _FakeYoutubeDL(info))}):
            items = json.loads(extract_tiktok_video("https://www.tiktok.com/@user/video/123"))
        self.assertEqual(items[0]["headers"]["Referer"], "https://www.tiktok.com/")

    def test_unplayable_tiktok_formats_are_not_selected(self):
        info = {"formats": [
            {"url": "https://cdn.example/unplayable.mp4", "height": 1080, "tbr": 5000, "vcodec": "bytevc2", "acodec": "aac", "ext": "mp4", "protocol": "https", "__needs_testing": True},
            {"url": "https://cdn.example/playable.mp4", "height": 720, "tbr": 2400, "vcodec": "h264", "acodec": "aac", "ext": "mp4", "protocol": "https"},
        ]}
        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=lambda _options: _FakeYoutubeDL(info))}):
            items = json.loads(extract_tiktok_video("https://www.tiktok.com/@user/video/123"))
        self.assertEqual(items[0]["url"], "https://cdn.example/playable.mp4")

    def test_youtube_playlist_only_url_is_rejected(self):
        with self.assertRaisesRegex(RuntimeError, "single YouTube video link"):
            extract_youtube_video("https://www.youtube.com/playlist?list=PL123")


if __name__ == "__main__":
    unittest.main()
