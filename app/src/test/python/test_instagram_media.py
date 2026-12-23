import json
import sys
import unittest
from http.cookiejar import CookieJar
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))
import instagram_media as ig

POST = "https://www.instagram.com/p/example/"
SOURCE = "https://cdn.example/"
PHOTO = {"pk": "a", "media_type": 1, "original_width": 1282, "original_height": 1686,
         "image_versions2": {"candidates": [{"url": SOURCE + "large.jpg"},
                                            {"url": SOURCE + "s640x640/crop.jpg"}]}}
VIDEO = {"pk": "b", "media_type": 2, "original_width": 1080, "original_height": 1920,
         "video_versions": [{}], "image_versions2": PHOTO["image_versions2"]}
TRACK = {"url": SOURCE + "hd.mp4", "height": 1920, "width": 1080, "vcodec": "vp9", "acodec": "none"}
AUDIO = {"url": SOURCE + "audio.m4a", "vcodec": "none", "acodec": "aac", "abr": 128}
MUX = {"url": SOURCE + "mux.mp4", "width": 720, "height": 1280, "acodec": "aac", "vcodec": "h264"}


class PublicInstagramTest(unittest.TestCase):
    def run_post(self, product, formats=(), path=POST):
        test = self

        class Downloader:
            def __init__(self, options, auto_init):
                test.assertFalse(auto_init)
                test.assertFalse(options.get("cookiefile"))
                test.assertFalse(options.get("cookiesfrombrowser"))
                self.cookiejar = CookieJar()

            def __enter__(self):
                return self

            def __exit__(self, *_):
                return False

        class Extractor:
            def __init__(self, ydl):
                self.ydl = ydl

            def extract(self, url):
                test.assertFalse(self.ydl.cookiejar._policy.set_ok(None, None))
                test.assertFalse(self.ydl.cookiejar._policy.return_ok(None, None))
                test.assertNotIn("?", url)
                return self._extract_product(product, video_id="example", get_comments=False)

            def _extract_product_media(self, child):
                return {"formats": formats}

        with patch.dict(sys.modules, {"yt_dlp": SimpleNamespace(YoutubeDL=Downloader),
                                     "yt_dlp.extractor.instagram": SimpleNamespace(InstagramIE=Extractor)}):
            return json.loads(ig.extract_instagram(path))

    def test_mixed_retains_order_and_duplicates_without_video_covers(self):
        post = {"carousel_media_count": 3, "carousel_media": [PHOTO, VIDEO, dict(PHOTO, pk="c")]}
        items = self.run_post(post, [MUX, TRACK, AUDIO], POST + "?igsh=test")
        self.assertEqual([m["mediaType"] for m in items], ["IMAGE", "VIDEO_MERGE", "IMAGE"])
        self.assertEqual([m["sourceId"] for m in items], ["a", "b", "c"])
        self.assertEqual(items[0]["url"], items[2]["url"])
        self.assertEqual(items[1]["url"], TRACK["url"])
        self.assertEqual(items[1]["audioUrl"], AUDIO["url"])
        self.assertTrue(items[1]["expectsAudio"])
        for item in items:
            self.assertEqual(item["headers"], ig.REFERER)
            self.assertNotIn("Cookie", item.get("audioHeaders", {}))

    def test_silent_video_inside_eight_item_album(self):
        post = {"carousel_media": [PHOTO] * 4 + [dict(VIDEO, has_audio=False)] + [PHOTO] * 3}
        items = self.run_post(post, [TRACK])
        self.assertEqual(len(items), 8)
        self.assertEqual(items[4]["mediaType"], "VIDEO")
        self.assertFalse(items[4]["expectsAudio"])
        self.assertNotIn("audioUrl", items[4])

    def test_all_slides_inherit_original_post_details(self):
        items = self.run_post({"carousel_media": [PHOTO, VIDEO], "user": {"username": "creator"},
                               "taken_at": 1704067200}, [TRACK, AUDIO])
        for item in items:
            self.assertEqual(item["author"], "@creator")
            self.assertEqual(item["published"], "2024-01-01T00:00:00+00:00")

    def test_video_only_stream_requires_explicit_silent_flag(self):
        with self.assertRaisesRegex(RuntimeError, "audio"):
            self.run_post(VIDEO, [TRACK])

    def test_reel_accepts_unlabelled_direct_mp4_but_requires_audio_check(self):
        item, = self.run_post(VIDEO, [{"url": SOURCE + "direct.mp4"}], POST.replace("/p/", "/reel/"))
        self.assertTrue(item["expectsAudio"])
        self.assertEqual(item["height"], 1920)

    def test_reel_selects_best_muxed(self):
        item, = self.run_post(VIDEO, [MUX, dict(MUX, width=1080, height=1920, url=SOURCE + "hd.mp4")])
        self.assertEqual(item["url"], SOURCE + "hd.mp4")

    def test_single_photo_preserves_unlabelled_first_candidate(self):
        item, = self.run_post(PHOTO)
        self.assertEqual((item["width"], item["height"]), (1282, 1686))
        self.assertEqual(item["url"], SOURCE + "large.jpg")

    def test_rejects_small_or_cropped_photo(self):
        for candidate in (dict(url=SOURCE + "tiny.jpg", width=320, height=400),
                          dict(url=SOURCE + "s640x640/cover.jpg")):
            with self.assertRaisesRegex(RuntimeError, "full-size"):
                self.run_post(dict(PHOTO, image_versions2={"candidates": [candidate]}))

    def test_rejects_incomplete_carousel_and_video_with_cover_only(self):
        with self.assertRaises(RuntimeError):
            self.run_post({"carousel_media_count": 5, "carousel_media": [PHOTO]})
        with self.assertRaisesRegex(RuntimeError, "Item 2"):
            self.run_post({"carousel_media": [PHOTO, VIDEO]})

    def test_access_limit_stops_without_leaking_url(self):
        with patch.object(ig, "_read_post", side_effect=Exception("429 secret")) as read:
            with self.assertRaisesRegex(RuntimeError, "limited") as context:
                ig.extract_instagram(POST)
            self.assertNotIn("secret", str(context.exception))
            read.assert_called_once()

    def test_share_redirect_stays_on_instagram(self):
        from unittest.mock import MagicMock
        session = MagicMock()
        session.return_value.__enter__.return_value = session
        response = session.get.return_value.__enter__.return_value
        with patch.dict(sys.modules, {"requests": SimpleNamespace(Session=session)}):
            response.headers = {"Location": "/p/example/?igsh=sample"}
            self.assertEqual(ig._public_url("https://www.instagram.com/share/token"), POST)
            self.assertFalse(session.get.call_args.kwargs["allow_redirects"])
            response.headers = {"Location": "https://example.com/p/example/"}
            with self.assertRaises(ValueError):
                ig._public_url("https://www.instagram.com/share/token")

    def test_profiles_and_offsite_urls_rejected(self):
        for url in ("https://www.instagram.com/example/", "https://example.com/p/abc/"):
            with self.assertRaises(ValueError):
                ig._public_url(url)
