"""Unit tests for the yt-dlp adapter. No network, and yt_dlp itself is replaced by a stub."""

from __future__ import annotations

import json
import os
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

from engines import common, ytdlp_engine as engine  # noqa: E402

DAY = 86400
VIDEO = {"formats": [{"url": "https://cdn.example/v.mp4", "ext": "mp4"}]}


class ExtractorError(Exception):
    def __init__(self, msg, cause=None):
        super().__init__(msg)
        self.cause = cause


class HTTPError(Exception):
    def __init__(self, status, body=b""):
        super().__init__(f"HTTP Error {status}")
        self.status = status
        self.response = mock.Mock(read=lambda _size: body)


class TransportError(Exception):
    pass


class DownloadError(Exception):
    def __init__(self, original):
        super().__init__(f"ERROR: {original}")
        self.exc_info = (type(original), original, None)


class DownloadCancelled(Exception):
    pass


class FakeYdl:
    """Answers extract_info from `pages` and "downloads" by writing a file."""

    pages: dict = {}
    failures: dict = {}
    on_download = None
    requested: list = []
    cookie_files: list = []

    def __init__(self, params):
        self.params = params
        path = params["cookiefile"]
        FakeYdl.cookie_files.append(path)
        if path:
            assert os.path.exists(path)

    def __enter__(self):
        return self

    def __exit__(self, *_args):
        return None

    def extract_info(self, url, download, process):
        assert download is False and process is False
        FakeYdl.requested.append(url)
        page = self.pages[url]
        if isinstance(page, Exception):
            raise page
        return page

    def process_ie_result(self, info, download):
        if info["id"] in self.failures:
            raise self.failures[info["id"]]
        if FakeYdl.on_download:
            FakeYdl.on_download()
        folder = os.path.dirname(self.params["outtmpl"]["default"].replace("%%", "%"))
        path = os.path.join(folder, f"{info['id']}.mp4")
        for hook in self.params["progress_hooks"]:
            hook({"status": "downloading", "filename": path})
        Path(path).write_bytes(b"video")
        if self.params["writedescription"]:
            Path(folder, f"{info['id']}.description").write_text("caption", encoding="utf-8")
        for hook in self.params["progress_hooks"]:
            hook({"status": "finished", "filename": path})
        return info

    @staticmethod
    def sanitize_info(info, _remove_private_keys):
        return info


def post(shortcode="ABCDE12345", **extra):
    return {"id": shortcode, "channel": "alice", "timestamp": 100 * DAY, "extractor": "Instagram",
            "extractor_key": "Instagram", **extra}


class TemplateTest(unittest.TestCase):
    def test_date_template_gets_the_id_appended(self):
        self.assertEqual(
            "%(upload_date>%Y-%m-%d|unknown-date)s_%(timestamp>%H-%M-%S|00-00-00)s_UTC_%(id)s.%(ext)s",
            engine.translate_template("{date_utc}_UTC"))

    def test_owner_uses_the_account_name_first(self):
        self.assertTrue(engine.translate_template("{owner_username}_{date_utc}_UTC")
                        .startswith("%(channel,uploader,uploader_id|unknown)s_"))

    def test_id_is_not_added_twice(self):
        self.assertEqual("%(id)s.%(ext)s", engine.translate_template("{shortcode}"))
        self.assertEqual("%(id)s.%(ext)s", engine.translate_template(""))

    def test_literal_text_cannot_form_fields_variables_or_folders(self):
        self.assertEqual("100%%_$%(no_value|)sHOME_x_%(id)s.%(ext)s", engine.translate_template("100%_$HOME/x"))
        self.assertEqual("%%(id)s_%(id)s.%(ext)s", engine.translate_template("%(id)s"))

    def test_unknown_token_is_dropped(self):
        self.assertEqual("a_%(id)s.%(ext)s", engine.translate_template("a{nonsense}"))

    def test_custom_date_format(self):
        self.assertEqual("%(timestamp>%Y-%m|unknown-date)s_%(id)s.%(ext)s",
                         engine.translate_template("{date_utc:%Y/%m}"))

    def test_folder_is_escaped(self):
        self.assertEqual("/a/50%%/%(id)s.%(ext)s", engine.output_template("/a/50%", "{shortcode}"))


class UrlTest(unittest.TestCase):
    def test_kinds(self):
        base = "https://www.instagram.com"
        cases = {
            f"{base}/p/ABCDE/?igsh=x": "post",
            f"{base}/reel/ABCDE/": "reel",
            f"{base}/reels/ABCDE/": "reel",
            f"{base}/alice/p/ABCDE/": "post",
            f"{base}/stories/alice/123/": "story",
            f"{base}/stories/highlights/123/": "highlight",
            f"{base}/explore/tags/cats/": "hashtag",
            f"{base}/share/reel/xyz/": "link",
            f"{base}/accounts/login/?next=/p/ABCDE/": "login",
            f"{base}/": "login",
            f"{base}/challenge/abc/": "checkpoint",
            f"{base}/alice/": "profile",
            "https://instagram.com.evil.example/p/ABCDE/": None,
        }
        for url, kind in cases.items():
            with self.subTest(url):
                self.assertEqual(kind, engine.parse_instagram_url(url).kind)

    def test_tracking_parameters_are_removed(self):
        self.assertEqual("https://www.instagram.com/reel/ABCDE/",
                         engine.parse_instagram_url("https://www.instagram.com/reels/ABCDE/?igsh=x").url)

    def test_unsupported_target(self):
        for target in ({"type": "profile", "username": "a"}, {"type": "highlight", "highlightId": "1"},
                       {"type": "hashtag", "tag": "a"}):
            with self.assertRaises(common.EngineError) as caught:
                engine.target_url(target)
            self.assertEqual(common.UNSUPPORTED, caught.exception.code)


class ItemTest(unittest.TestCase):
    def test_single_post_uses_the_shortcode(self):
        self.assertEqual(["ABC"], [i.media_id for i in engine.plan_items("post", {"id": "ABC", **VIDEO})])

    def test_carousel_counts_photos_in_the_position(self):
        result = {"_type": "playlist", "id": "ABC", "entries": [{"id": "ABC"}, {"id": "ABC", **VIDEO}]}
        items = engine.plan_items("post", result)
        self.assertEqual([("ABC_1", False), ("ABC_2", True)], [(i.media_id, i.has_video) for i in items])

    def test_story_uses_the_numeric_id(self):
        # From yt-dlp's own test data: media 482584233761418119 is post aye83DjauH.
        self.assertEqual("482584233761418119", engine.story_item_id("aye83DjauH"))
        self.assertEqual("not an id", engine.story_item_id("not an id"))

    def test_newest(self):
        items = [engine.Item(str(t), {"timestamp": t}) for t in (1, 3, 2)]
        self.assertEqual(["3", "2"], [i.media_id for i in engine.newest(items, 2)])
        self.assertEqual(3, len(engine.newest(items, None)))

    def test_date_limit_includes_the_chosen_day(self):
        self.assertFalse(engine.is_unwanted(engine.Item("a", {"timestamp": 10 * DAY}), set(), 10))
        self.assertTrue(engine.is_unwanted(engine.Item("a", {"timestamp": 10 * DAY - 1}), set(), 10))
        self.assertFalse(engine.is_unwanted(engine.Item("a", {}), set(), 10))


class ClassifyTest(unittest.TestCase):
    def code(self, message, logged_in=False, cause=None):
        return engine.classify_error(DownloadError(ExtractorError(message, cause)), logged_in).code

    def test_image_only_post(self):
        for message in ("[Instagram] ABC: There is no video in this post",
                        "[Instagram] ABC: No video formats found!; please report this issue on  https://x"):
            error = engine.classify_error(DownloadError(ExtractorError(message)), True)
            self.assertEqual((common.UNSUPPORTED, engine.NO_VIDEO), (error.code, error.detail))

    def test_login_depends_on_the_session(self):
        messages = (
            "[Instagram] ABC: Requested content is not available, rate-limit reached or login required",
            "[Instagram] ABC: Instagram sent an empty media response. Check if this post is accessible",
            "The provided Instagram account cookies are no longer valid",
            "[instagram:story] a.b: This content is unreachable. Use --cookies for the authentication",
        )
        for message in messages:
            with self.subTest(message):
                self.assertEqual(common.LOGIN_REQUIRED, self.code(message))
                self.assertEqual(common.LOGIN_EXPIRED, self.code(message, logged_in=True))

    def test_empty_story_list(self):
        message = "[instagram:story] a: You need to log in to access this content. Use --cookies for the authentication"
        self.assertEqual(common.LOGIN_REQUIRED, self.code(message))
        self.assertEqual(common.NOT_FOUND, self.code(message, logged_in=True))

    def test_http_status(self):
        self.assertEqual(common.RATE_LIMITED, self.code("HTTP Error 429: Too Many Requests"))
        self.assertEqual(common.RATE_LIMITED, self.code("failed", cause=HTTPError(429)))
        self.assertEqual(common.NOT_FOUND, self.code("failed", cause=HTTPError(404)))

    def test_api_body_explains_a_400(self):
        checkpoint = HTTPError(400, b'{"message":"checkpoint_required"}')
        missing = HTTPError(400, b'{"message":"Media not found or unavailable"}')
        self.assertEqual(common.CHECKPOINT, self.code("HTTP Error 400: Bad Request", True, checkpoint))
        self.assertEqual(common.NOT_FOUND, self.code("HTTP Error 400: Bad Request", True, missing))

    def test_ids_and_urls_are_not_read_as_status_codes(self):
        self.assertEqual(common.UNKNOWN, self.code("[Instagram] C429x404: Something odd at https://x/401"))

    def test_other_causes(self):
        self.assertEqual(common.UNSUPPORTED, self.code("Unsupported URL: https://example.com/404"))
        self.assertEqual(common.NETWORK, self.code("failed", cause=TransportError("reset")))
        self.assertEqual(common.STORAGE_FULL, self.code("unable to write data", cause=OSError(28, "No space")))

    def test_bug_report_text_is_removed(self):
        error = engine.classify_error(DownloadError(ExtractorError("Odd; please report this issue on  https://x")), False)
        self.assertEqual("Odd", error.detail)


class RunTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.private = tempfile.TemporaryDirectory()
        self.addCleanup(self.private.cleanup)
        self.addCleanup(self.temp.cleanup)
        FakeYdl.pages, FakeYdl.failures, FakeYdl.on_download = {}, {}, None
        FakeYdl.requested, FakeYdl.cookie_files = [], []
        patcher = mock.patch.object(engine, "_load_yt_dlp", lambda: (FakeYdl, DownloadCancelled))
        patcher.start()
        self.addCleanup(patcher.stop)
        self.events = []
        self.cancel = threading.Event()
        self.job = common.Job(lambda text: self.events.append(json.loads(text)), self.cancel)

    def run_engine(self, target, known=(), limit=None, since=None, session=None, **options):
        engine.run({
            "job_id": 1, "target": target, "output_dir": self.temp.name, "temp_dir": self.private.name, "known_ids": list(known),
            "choices": {"sections": [], "limit": limit, "since_epoch_day": since}, "session": session,
            "options": {"videos": True, "photos": True, "folder_template": "{target}",
                        "file_template": "{shortcode}", **options},
        }, self.job)

    def of_type(self, kind):
        return [e for e in self.events if e["type"] == kind]

    POST = {"type": "post", "shortcode": "ABCDE12345", "owner": None}
    POST_URL = "https://www.instagram.com/p/ABCDE12345/"

    def test_single_video(self):
        FakeYdl.pages = {self.POST_URL: post(**VIDEO)}
        self.run_engine(self.POST)
        file = self.of_type("file")[0]
        self.assertEqual(("ABCDE12345", "video", 5), (file["media_id"], file["media_type"], file["bytes"]))
        self.assertEqual(os.path.join(self.temp.name, "alice"), os.path.dirname(file["path"]))
        self.assertEqual({"saved": 1, "skipped": 0, "failed": 0, "total": 1}, self.of_type("finished")[0]["counts"])

    def test_date_and_limit_for_profiles_do_not_apply_to_a_single_post(self):
        FakeYdl.pages = {self.POST_URL: post(**{**VIDEO, "timestamp": 1})}
        self.run_engine(self.POST, since=20000, limit=1)
        self.assertEqual(1, self.of_type("finished")[0]["counts"]["saved"])

    def test_photo_post_is_unsupported(self):
        FakeYdl.pages = {self.POST_URL: post(formats=[])}
        with self.assertRaises(common.EngineError) as caught:
            self.run_engine(self.POST)
        self.assertEqual(common.UNSUPPORTED, caught.exception.code)

    def test_mixed_carousel_saves_videos_and_reports_photos(self):
        FakeYdl.pages = {self.POST_URL: post(_type="playlist",
                                             entries=[post(**VIDEO), post(formats=[]), post(**VIDEO)])}
        self.run_engine(self.POST)
        self.assertEqual(["ABCDE12345_1", "ABCDE12345_3"], [e["media_id"] for e in self.of_type("file")])
        self.assertEqual("ABCDE12345_2", self.of_type("problem")[0]["problem"]["item"])
        self.assertEqual({"saved": 1, "skipped": 0, "failed": 1, "total": 2}, self.of_type("finished")[0]["counts"])

    def test_photos_off_does_not_report_photos(self):
        FakeYdl.pages = {self.POST_URL: post(_type="playlist", entries=[post(**VIDEO), post(formats=[])])}
        self.run_engine(self.POST, photos=False)
        self.assertEqual([], self.of_type("problem"))

    def test_known_post_needs_no_request(self):
        self.run_engine(self.POST, known=["ABCDE12345"])
        self.assertEqual([], FakeYdl.requested)
        self.assertEqual(1, self.of_type("finished")[0]["counts"]["skipped"])

    def test_known_carousel_item_is_not_downloaded_again(self):
        FakeYdl.pages = {self.POST_URL: post(_type="playlist", entries=[post(**VIDEO), post(**VIDEO)])}
        self.run_engine(self.POST, known=["ABCDE12345_1"])
        self.assertEqual(["ABCDE12345_2"], [e["media_id"] for e in self.of_type("file")])

    def test_story_continues_after_a_failed_item(self):
        url = "https://www.instagram.com/stories/alice/"
        entries = [post("B", **{**VIDEO, "timestamp": 1}), post("C", **{**VIDEO, "timestamp": 2}),
                   post("D", **{**VIDEO, "timestamp": 3})]
        FakeYdl.pages = {url: post("s", _type="playlist", entries=entries)}
        FakeYdl.failures = {"3": DownloadError(ExtractorError("Odd"))}
        self.run_engine({"type": "story", "username": "alice", "storyId": None}, known=["2"])
        self.assertEqual({"saved": 1, "skipped": 1, "failed": 1, "total": 3}, self.of_type("finished")[0]["counts"])

    def test_missing_single_story(self):
        FakeYdl.pages = {"https://www.instagram.com/stories/alice/12/": None}
        with self.assertRaises(common.EngineError) as caught:
            self.run_engine({"type": "story", "username": "alice", "storyId": "12"})
        self.assertEqual(common.UNSUPPORTED, caught.exception.code)

    def test_link_is_followed_to_the_post(self):
        share = "https://www.instagram.com/share/xyz"
        FakeYdl.pages = {share: {"_type": "url", "url": self.POST_URL + "?igsh=1"}, self.POST_URL: post(**VIDEO)}
        self.run_engine({"type": "link", "url": share})
        self.assertEqual([share, self.POST_URL], FakeYdl.requested)
        self.assertEqual("post", self.of_type("started")[0]["target_type"])

    def test_link_to_a_profile_or_login_page(self):
        share = "https://www.instagram.com/share/xyz"
        for destination, code in (("alice/", common.UNSUPPORTED), ("accounts/login/", common.LOGIN_REQUIRED)):
            FakeYdl.pages = {share: {"_type": "url", "url": "https://www.instagram.com/" + destination}}
            with self.subTest(destination), self.assertRaises(common.EngineError) as caught:
                self.run_engine({"type": "link", "url": share})
            self.assertEqual(code, caught.exception.code)

    def test_videos_off_and_unsupported_target(self):
        for target, videos in ((self.POST, False), ({"type": "profile", "username": "alice"}, True)):
            with self.assertRaises(common.EngineError) as caught:
                self.run_engine(target, videos=videos)
            self.assertEqual(common.UNSUPPORTED, caught.exception.code)

    def test_cancel_stops_a_download_in_progress(self):
        FakeYdl.pages = {self.POST_URL: post(**VIDEO)}
        FakeYdl.on_download = self.cancel.set
        with self.assertRaises(common.Cancelled):
            self.run_engine(self.POST)
        self.assertEqual([], self.of_type("file"))

    def test_cookie_file_is_deleted(self):
        FakeYdl.pages = {self.POST_URL: DownloadError(ExtractorError("Odd"))}
        session = {"username": "me", "user_id": "1", "cookies": [{"name": "sessionid", "value": "secret"}]}
        with self.assertRaises(common.EngineError):
            self.run_engine(self.POST, session=session)
        # The login must never touch the download folder, which other apps may be able to read.
        self.assertTrue(FakeYdl.cookie_files[0].startswith(self.private.name))
        self.assertFalse(FakeYdl.cookie_files[0].startswith(self.temp.name))
        self.assertEqual([], os.listdir(self.private.name))

    def test_side_files_carry_no_cookies(self):
        formats = [{"url": "https://cdn.example/v.mp4", "cookies": "sessionid=secret", "http_headers": {"A": "b"}}]
        FakeYdl.pages = {self.POST_URL: post(formats=formats)}
        self.run_engine(self.POST, metadata=True, captions=True)
        names = [os.path.basename(e["path"]) for e in self.of_type("file")]
        self.assertEqual(["ABCDE12345", "ABCDE12345#caption", "ABCDE12345#data"],
                         [e["media_id"] for e in self.of_type("file")])
        self.assertEqual(["ABCDE12345.mp4", "ABCDE12345.txt", "ABCDE12345.info.json"], names)
        text = Path(self.temp.name, "alice", "ABCDE12345.info.json").read_text(encoding="utf-8")
        self.assertNotIn("secret", text)
        self.assertNotIn("http_headers", text)

    def test_resolve(self):
        FakeYdl.pages = {self.POST_URL: post(description="Hello\n  world", **VIDEO)}
        self.assertEqual(
            {"type": "post", "owner": "alice", "title": "Hello world", "resolved_url": self.POST_URL},
            engine.resolve(self.POST, None))
        FakeYdl.pages = {self.POST_URL: DownloadError(ExtractorError("Odd"))}
        self.assertIsNone(engine.resolve(self.POST, None))
        self.assertIsNone(engine.resolve({"type": "profile", "username": "alice"}, None))


if __name__ == "__main__":
    unittest.main()
