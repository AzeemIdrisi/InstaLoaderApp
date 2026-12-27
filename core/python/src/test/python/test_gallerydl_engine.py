"""Unit tests for the pure parts of the gallery-dl engine. gallery_dl itself is not needed."""

from __future__ import annotations

import datetime
import json
import sys
import threading
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

from engines import common, gallerydl_engine as engine  # noqa: E402


class GalleryDLException(Exception):
    pass


class HttpError(GalleryDLException):
    def __init__(self, message: str, status: int, body: str = "") -> None:
        super().__init__(message)
        self.status = status
        self.response = type("Response", (), {"text": body})() if status else None


class AuthorizationError(GalleryDLException):
    pass


class NotFoundError(GalleryDLException):
    pass


class AbortExtraction(GalleryDLException):
    pass


class FilenameFormatTest(unittest.TestCase):
    DEFAULT = "{date:%Y-%m-%d_%H-%M-%S}_UTC"

    def single(self, template: str) -> str:
        return engine.filename_format(template)[""]

    def test_default_template(self):
        formats = engine.filename_format("{date_utc}_UTC")
        self.assertEqual(self.DEFAULT + ".{extension}", formats[""])
        self.assertEqual(self.DEFAULT + "_{num}.{extension}", formats["count > 1 or num > 1"])

    def test_owner_and_shortcode(self):
        self.assertEqual("{username}_" + self.DEFAULT + ".{extension}",
                         self.single("{owner_username}_{date_utc}_UTC"))
        self.assertEqual("{post_shortcode}.{extension}", self.single("{shortcode}"))

    def test_story_uses_the_item_fields(self):
        formats = engine.filename_format("{shortcode}")
        self.assertEqual("{shortcode}.{extension}", formats["type in ('story', 'highlight')"])

    def test_custom_date_format_gets_a_unique_suffix(self):
        self.assertEqual("{date:%Y-%m-%d}_{post_shortcode}.{extension}", self.single("{date_utc:%Y-%m-%d}"))

    def test_template_without_unique_field_gets_one(self):
        self.assertEqual("{username}_{post_shortcode}.{extension}", self.single("{owner_username}"))

    def test_invalid_templates_fall_back_to_default(self):
        for template in ("", "  ", "{nope}", "{date_utc", "a}b", "{date_utc!r}", "{shortcode:>10}", "{date:D%Y}"):
            with self.subTest(template=template):
                self.assertEqual(self.DEFAULT + ".{extension}", self.single(template))


class MediaIdTest(unittest.TestCase):
    def test_single_post(self):
        self.assertEqual("CODE1", engine.media_id_for({"post_shortcode": "CODE1", "count": 1, "num": 1}))

    def test_carousel_item(self):
        self.assertEqual("CODE1_3", engine.media_id_for({"post_shortcode": "CODE1", "count": 5, "num": 3}))

    def test_carousel_with_one_usable_item_keeps_its_number(self):
        self.assertEqual("CODE1_1", engine.media_id_for(
            {"post_shortcode": "CODE1", "count": 1, "num": 1, "sidecar_media_id": "99"}))

    def test_story_and_highlight_items(self):
        for kind in ("story", "highlight"):
            self.assertEqual("123", engine.media_id_for(
                {"type": kind, "media_id": "123", "post_shortcode": "X", "count": 4, "num": 2}))

    def test_story_thumbnail_and_owner_suffix(self):
        self.assertEqual("123", engine.media_id_for({"type": "story", "media_id": "123p"}))
        self.assertEqual("123", engine.media_id_for({"type": "story", "media_id": "123_456"}))

    def test_avatar(self):
        self.assertEqual("profile_pic", engine.media_id_for({"post_shortcode": "X"}, "avatar"))

    def test_file_kind(self):
        self.assertEqual("photo", engine.file_kind("i", {"display_url": "i", "video_url": None}))
        self.assertEqual("video", engine.file_kind("v", {"display_url": "i", "video_url": "v"}))
        self.assertEqual("thumbnail", engine.file_kind("i", {"display_url": "i", "video_url": "v"}))


class TargetTest(unittest.TestCase):
    URLS = (
        ({"type": "profile", "username": "natgeo"}, "https://www.instagram.com/natgeo/"),
        ({"type": "post", "shortcode": "ABCDE", "owner": None}, "https://www.instagram.com/p/ABCDE/"),
        ({"type": "reel", "shortcode": "ABCDE", "owner": None}, "https://www.instagram.com/reel/ABCDE/"),
        ({"type": "story", "username": "natgeo", "storyId": None}, "https://www.instagram.com/stories/natgeo/"),
        ({"type": "story", "username": "natgeo", "storyId": "12"}, "https://www.instagram.com/stories/natgeo/12/"),
        ({"type": "highlight", "highlightId": "12"}, "https://www.instagram.com/stories/highlights/12/"),
        ({"type": "hashtag", "tag": "sea"}, "https://www.instagram.com/explore/tags/sea/"),
    )

    def test_urls_round_trip(self):
        for target, url in self.URLS:
            with self.subTest(url=url):
                self.assertEqual(url, engine.target_url(target))
                self.assertEqual(target, engine.target_from_url(url))

    def test_owner_first_and_encoded_highlight_links(self):
        self.assertEqual({"type": "reel", "shortcode": "ABCDE", "owner": "natgeo"},
                         engine.target_from_url("https://instagram.com/natgeo/reel/ABCDE/?igsh=1"))
        self.assertEqual({"type": "highlight", "highlightId": "123"},
                         engine.target_from_url("https://www.instagram.com/s/aGlnaGxpZ2h0OjEyMw=="))

    def test_unresolved_and_foreign_links(self):
        for url in ("https://www.instagram.com/share/p/ABCDE/", "https://www.instagram.com/accounts/login/",
                    "https://www.instagram.com/", "https://instagram.com.evil.test/natgeo/",
                    "ftp://www.instagram.com/natgeo/"):
            with self.subTest(url=url):
                self.assertIsNone(engine.target_from_url(url))

    def test_include(self):
        profile = {"type": "profile", "username": "natgeo"}
        everything = {"sections": ["tagged", "highlights", "stories", "reels", "posts"]}
        self.assertEqual(["avatar", "posts", "reels", "stories", "highlights", "tagged"],
                         engine.include_for(profile, everything, {"profile_picture": True}))
        self.assertEqual(["posts"], engine.include_for(
            profile, {"sections": ["posts", "reels"]}, {"photos": True, "videos": False}))
        self.assertEqual([], engine.include_for(self.URLS[1][0], everything, {"profile_picture": True}))


class ErrorMappingTest(unittest.TestCase):
    def code(self, exc: BaseException, logged_in: bool = True) -> str:
        return engine.map_error(exc, logged_in).code

    def test_http_statuses(self):
        for status, expected in ((429, common.RATE_LIMITED), (401, common.LOGIN_EXPIRED),
                                 (403, common.LOGIN_EXPIRED), (404, common.NOT_FOUND),
                                 (502, common.NETWORK), (0, common.NETWORK)):
            with self.subTest(status=status):
                self.assertEqual(expected, self.code(HttpError(f"'{status} x' for 'https://i/429'", status)))
        self.assertEqual(common.LOGIN_REQUIRED, self.code(HttpError("", 401), logged_in=False))

    def test_json_body_is_more_precise_than_the_status(self):
        for message, expected in (("Please wait a few minutes before you try again.", common.RATE_LIMITED),
                                  ("checkpoint_required", common.CHECKPOINT),
                                  ("login_required", common.LOGIN_EXPIRED)):
            with self.subTest(message=message):
                self.assertEqual(expected, self.code(HttpError("", 400, json.dumps({"message": message}))))

    def test_redirects(self):
        for page, expected in (("login", common.LOGIN_EXPIRED), ("home", common.LOGIN_EXPIRED),
                               ("challenge", common.CHECKPOINT)):
            exc = AbortExtraction(f"HTTP redirect to {page} page (https://www.instagram.com/x/)")
            self.assertEqual(expected, self.code(exc))

    def test_exception_types(self):
        self.assertEqual(common.LOGIN_EXPIRED, self.code(AuthorizationError("no")))
        self.assertEqual(common.NOT_FOUND, self.code(NotFoundError("user")))
        self.assertEqual(common.LOGIN_REQUIRED, self.code(NotFoundError("user"), logged_in=False))
        self.assertEqual(common.STORAGE_FULL, self.code(OSError(28, "No space left on device")))
        self.assertEqual(common.UNKNOWN, self.code(KeyError("xdt_api__v1__user_timeline_graphql_connection")))

    def test_engine_errors_pass_through(self):
        error = common.EngineError(common.PRIVATE)
        self.assertIs(error, engine.map_error(error, True))

    def test_download_failures(self):
        for message, expected in (("'403 Forbidden' for 'https://cdn/401'", common.UNKNOWN),
                                  ("'429 Too Many Requests' for 'https://cdn/x'", common.RATE_LIMITED),
                                  ("'404 Not Found' for 'https://cdn/x'", common.NOT_FOUND),
                                  ("Read timed out. (1/3)", common.NETWORK),
                                  ("PermissionError: [Errno 13]", common.FOLDER_UNAVAILABLE)):
            with self.subTest(message=message):
                self.assertEqual(expected, engine.classify_download_failure(
                    [message, "Failed to download 2026-04-29_429.jpg"]))


class DownloadStateTest(unittest.TestCase):
    """Counting and selection, with a stand-in for gallery-dl's extractor."""

    def download(self, include=("posts",), known=(), choices=None, **options):
        self.events = []
        job = common.Job(lambda event: self.events.append(json.loads(event)), threading.Event())
        request = {
            "target": {"type": "profile", "username": "natgeo"},
            "choices": {"sections": list(include), **(choices or {})},
            "options": options, "known_ids": list(known), "session": None, "output_dir": "/unused",
        }
        return engine._Download(request, job, list(include), engine._LogCapture())

    @staticmethod
    def extractor(posts):
        return type("Extractor", (), {"posts": lambda self: iter(posts)})()

    def test_carousel_counts_once(self):
        download = self.download()
        download.begin_item("A")
        download.file_saved("/unused/1.jpg", "A_1")
        download.file_saved("/unused/2.jpg", "A_2")
        download.begin_item("B")
        download.finish_item()
        self.assertEqual((1, 1, 0), (download.job.saved, download.job.skipped, download.job.failed))

    def test_limit_stops_without_asking_for_another_post(self):
        def posts():
            yield {"code": "A"}
            yield {"code": "B"}
            raise AssertionError("asked for one post too many")

        download = self.download(choices={"limit": 2})
        download.enter_section("posts")
        self.assertEqual(["A", "B"], [p["code"] for p in download.select(self.extractor(posts()))])

    def test_since_skips_old_pinned_posts_and_stops_at_old_ones(self):
        since = (datetime.date(2026, 1, 1) - datetime.date(1970, 1, 1)).days
        old, new = 1_000_000_000, 1_790_000_000
        posts = [{"code": "pinned", "taken_at": old}] * 3 + [{"code": "new", "taken_at": new}] \
            + [{"code": "old", "taken_at": old}] * 4 + [{"code": "never", "taken_at": new}]
        download = self.download(choices={"since_epoch_day": since})
        download.enter_section("posts")
        self.assertEqual(["new"], [p["code"] for p in download.select(self.extractor(posts))])

    def test_stop_at_saved(self):
        download = self.download(stop_at_saved=True)
        download.enter_section("posts")
        seen = []
        for post in download.select(self.extractor([{"code": c} for c in "PAB"])):
            seen.append(post["code"])
            download.begin_item(post["code"])
            download.found_known(pinned=post["code"] == "P")
        self.assertEqual(["P", "A"], seen)
        self.assertEqual(2, download.job.skipped)

    def test_cancelled_while_selecting(self):
        download = self.download()
        download.job._cancel.set()
        download.enter_section("posts")
        with self.assertRaises(engine._Abort) as caught:
            next(download.select(self.extractor([{"code": "A"}])))
        self.assertIsInstance(download.error_for(caught.exception), common.Cancelled)

    def test_one_failing_section_does_not_end_the_job(self):
        download = self.download(include=("posts", "highlights"))
        download.logged_in = True
        download.enter_section("highlights")
        download.section_failed(AbortExtraction("execution error"))
        self.assertEqual(1, download.job.failed)
        with self.assertRaises(engine._Abort):
            download.section_failed(HttpError("", 429))

    def test_empty_private_profile(self):
        download = self.download()
        download.log.private = True
        with self.assertRaises(common.EngineError) as caught:
            download.raise_if_nothing_found()
        self.assertEqual(common.PRIVATE, caught.exception.code)


class ConfigTest(unittest.TestCase):
    def test_special_user_agents_are_ignored(self):
        for value in (None, "", "browser", "auto", "@firefox/x", "+chrome/x"):
            self.assertIsNone(engine.user_agent_option(value))
        self.assertEqual("Mozilla/5.0", engine.user_agent_option(" Mozilla/5.0 "))

    def test_never_uses_dash_videos(self):
        def videos(**options):
            return next(v for _, key, v in engine.config_values({"options": options}, []) if key == "videos")

        self.assertEqual("merged", videos(videos=True))
        self.assertIs(False, videos(videos=False))


class DownloadStateTest(unittest.TestCase):
    def setUp(self):
        import json
        import threading
        self.events = []
        self.job = common.Job(lambda text: self.events.append(json.loads(text)), threading.Event())
        request = {"target": {"type": "profile", "username": "nasa"}, "options": {}, "choices": {},
                   "session": {"cookies": [{"name": "sessionid", "value": "x"}]}}
        log = type("Log", (), {"messages": [], "private": False})()
        self.download = engine._Download(request, self.job, ["reels", "stories"], log)
        self.download.enter_section("reels")

    def test_a_missing_reel_does_not_end_the_listing(self):
        def broken(_code):
            raise TypeError("'NoneType' object is not subscriptable")

        self.assertEqual((), self.download._look_up_post(broken, "AAAAA"))
        self.assertEqual((), self.download._look_up_post(lambda _code: [], "BBBBB"))
        self.assertEqual([{"code": "CCCCC"}], self.download._look_up_post(lambda _c: [{"code": "CCCCC"}], "CCCCC"))
        self.assertEqual(["AAAAA", "BBBBB"], [e["problem"]["item"] for e in self.events if e["type"] == "problem"])

    def test_a_rate_limit_or_a_run_of_failures_ends_it(self):
        def limited(_code):
            raise common.EngineError(common.RATE_LIMITED)

        with self.assertRaises(engine._Abort):
            self.download._look_up_post(limited, "AAAAA")
        self.download._lookups_failed = 0
        with self.assertRaises(engine._Abort):
            for _ in range(5):
                self.download._look_up_post(lambda _code: [], "AAAAA")

    def test_names_are_taken_by_time(self):
        taken = lambda code, date: self.download.name_taken({"date": date, "post_shortcode": code}, code)  # noqa: E731
        self.assertEqual([False, False, True, False], [taken("A", 1), taken("A", 1), taken("B", 1), taken("B", 2)])

if __name__ == "__main__":
    unittest.main()
