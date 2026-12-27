import datetime
import json
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

from engines import common, instaloader_engine as engine  # noqa: E402

DAY = datetime.timedelta(days=1)
NEWEST = datetime.datetime(2024, 6, 30)


# Named like Instaloader's exceptions: classify() matches by class name.
class InstaloaderException(Exception):
    pass


class ConnectionException(InstaloaderException):
    pass


class TooManyRequestsException(ConnectionException):
    pass


class QueryReturnedNotFoundException(ConnectionException):
    pass


class LoginRequiredException(InstaloaderException):
    pass


class PrivateProfileNotFollowedException(InstaloaderException):
    pass


class BadResponseException(InstaloaderException):
    pass


class PostChangedException(InstaloaderException):
    pass


class AbortDownloadException(Exception):
    pass


class FakePost:
    def __init__(self, number, videos=(False,), pinned=False, date=None):
        self.shortcode = f"code{number}"
        self.date_utc = date or NEWEST - number * DAY
        self.is_pinned = pinned
        self.videos = list(videos)
        self.is_video = self.videos == [True]
        self.mediacount = len(self.videos)
        self.typename = "GraphSidecar" if len(self.videos) > 1 else "GraphVideo" if self.is_video else "GraphImage"

    def get_is_videos(self):
        return self.videos

    def get_sidecar_nodes(self):
        for number, is_video in enumerate(self.videos, start=1):
            yield SimpleNamespace(display_url=f"https://cdn/x/{self.shortcode}-img{number}.jpg?a=1",
                                  video_url=f"https://cdn/x/{self.shortcode}-vid{number}.mp4?a=1" if is_video else None)


class FakeStoryItem:
    def __init__(self, mediaid, is_video=False):
        self.mediaid = mediaid
        self.date_utc = NEWEST
        self.is_video = is_video


class FakeLoader:
    """Writes the files Instaloader would write. `errors` maps a shortcode to an exception to raise."""

    def __init__(self, folder, written, captions=False):
        self.folder = Path(folder)
        self.written = written
        self.captions = captions
        self.download_pictures = True
        self.download_videos = True
        self.download_video_thumbnails = False
        self.filename_pattern = "{date_utc}_UTC"
        self.errors = {}
        self.downloaded = []
        self.on_download = lambda item: None

    def format_filename(self, item, target=None):
        return getattr(item, "shortcode", None) or str(item.mediaid)

    def _write(self, name, media=True):
        path = self.folder / name
        if path.exists():
            return
        path.write_bytes(b"data")
        if media:
            self.written.append(str(path))

    def download_post(self, post, target):
        self.on_download(post)
        stem = post.shortcode
        carousel = post.typename == "GraphSidecar"
        for number, is_video in enumerate(post.videos, start=1):
            if number > 1 and stem in self.errors:
                break
            self._write(f"{stem}{'_' + str(number) if carousel else ''}.{'mp4' if is_video else 'jpg'}")
        if stem in self.errors:
            raise self.errors[stem]
        if self.captions:
            self._write(f"{stem}.txt", media=False)
        self.downloaded.append(stem)
        return True

    def download_storyitem(self, item, target):
        self.on_download(item)
        self._write(f"{item.mediaid}.jpg")
        self.downloaded.append(str(item.mediaid))
        return True


class FakeNodeIterator:
    """Advances before it fails to load an item's details, like instaloader.NodeIterator."""

    def __init__(self, items):
        self.items = items
        self.total_index = 0

    def __iter__(self):
        return self

    def __next__(self):
        if self.total_index >= len(self.items):
            raise StopIteration
        item = self.items[self.total_index]
        self.total_index += 1
        if isinstance(item, Exception):
            raise item
        return item


class ItemLoopTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = temp.name
        self.events = []
        self.cancel = threading.Event()
        self.job = common.Job(lambda text: self.events.append(json.loads(text)), self.cancel)
        self.written = []
        self.loader = FakeLoader(self.folder, self.written)

    def downloader(self, known=(), logged_in=False, **options):
        return engine.ItemDownloader(self.loader, self.job, options, known, self.folder, "nasa", logged_in,
                                     self.written)

    def files(self):
        return [event["media_id"] for event in self.events if event["type"] == "file"]

    def problems(self):
        return [event["problem"] for event in self.events if event["type"] == "problem"]

    def counts(self):
        return self.job.saved, self.job.skipped, self.job.failed

    def test_saves_and_reports_every_item(self):
        self.downloader().download([FakePost(1), FakePost(2)])
        self.assertEqual(["code1", "code2"], self.files())
        self.assertEqual((2, 0, 0), self.counts())

    def test_limit_stops_without_loading_another_item(self):
        listed = []

        def posts():
            for number in range(10):
                listed.append(number)
                yield FakePost(number)

        self.downloader().download(posts(), limit=3)
        self.assertEqual((3, 0, 0), self.counts())
        self.assertEqual([0, 1, 2], listed)

    def test_filtered_items_do_not_count_toward_the_limit(self):
        posts = [FakePost(1), FakePost(2, videos=[True]), FakePost(3), FakePost(4, videos=[True]), FakePost(5)]
        self.downloader().download(posts, limit=2, accept=lambda post: post.is_video)
        self.assertEqual(["code2", "code4"], self.files())
        self.assertEqual((2, 2, 0), self.counts())

    def test_unwanted_media_type_is_skipped(self):
        self.loader.download_videos = False
        self.downloader().download([FakePost(1, videos=[True]), FakePost(2)], limit=1)
        self.assertEqual(["code2"], self.files())

    def test_since_date_ends_a_newest_first_section(self):
        posts = iter([FakePost(1), FakePost(2), FakePost(3), FakePost(4)])
        self.downloader().download(posts, since=NEWEST - 2 * DAY)
        self.assertEqual(["code1", "code2"], self.files())
        self.assertEqual("code4", next(posts).shortcode)

    def test_since_date_passes_over_pinned_posts(self):
        posts = [FakePost(300, pinned=True), FakePost(1), FakePost(400)]
        self.downloader().download(posts, since=NEWEST - 2 * DAY)
        self.assertEqual(["code1"], self.files())

    def test_since_date_passes_over_leading_posts_that_may_be_pinned(self):
        posts = [FakePost(300), FakePost(1), FakePost(2), FakePost(3), FakePost(400), FakePost(4)]
        self.downloader().download(posts, since=NEWEST - 10 * DAY, pinned=3)
        self.assertEqual(["code1", "code2", "code3"], self.files())

    def test_since_date_only_filters_unordered_sections(self):
        posts = [FakePost(300), FakePost(1)]
        self.downloader().download(posts, since=NEWEST - 2 * DAY, newest_first=False)
        self.assertEqual(["code1"], self.files())

    def test_patience_tolerates_single_old_items(self):
        posts = [FakePost(300), FakePost(1), FakePost(301), FakePost(302), FakePost(2)]
        self.downloader().download(posts, since=NEWEST - 2 * DAY, patience=2)
        self.assertEqual(["code1"], self.files())

    def test_known_items_are_skipped_and_count_toward_the_limit(self):
        self.downloader(known=["code1"]).download([FakePost(1), FakePost(2), FakePost(3)], limit=2)
        self.assertEqual(["code2"], self.loader.downloaded)
        self.assertEqual((1, 1, 0), self.counts())

    def test_stop_at_saved(self):
        posts = [FakePost(1), FakePost(2), FakePost(3)]
        self.downloader(known=["code2"], stop_at_saved=True).download(posts)
        self.assertEqual((1, 1, 0), self.counts())

    def test_stop_at_saved_ignores_pinned_posts(self):
        posts = [FakePost(300, pinned=True), FakePost(1), FakePost(2), FakePost(3)]
        self.downloader(known=["code300", "code2"], stop_at_saved=True).download(posts)
        self.assertEqual(["code1"], self.loader.downloaded)

    def test_item_saved_in_an_earlier_section_does_not_stop_the_next(self):
        downloader = self.downloader(stop_at_saved=True)
        downloader.download([FakePost(1)])
        downloader.download([FakePost(1), FakePost(2)])
        self.assertEqual(["code1", "code2"], self.loader.downloaded)
        self.assertEqual((2, 1, 0), self.counts())

    def test_cancelled_between_items(self):
        self.loader.on_download = lambda item: self.cancel.set()
        with self.assertRaises(common.Cancelled):
            self.downloader().download([FakePost(1), FakePost(2)])
        self.assertEqual(["code1"], self.loader.downloaded)

    def test_cancelled_inside_an_item_leaves_nothing_behind(self):
        other = Path(self.folder, "users-own.jpg")
        other.write_bytes(b"x")
        self.loader.errors["code1"] = common.Cancelled()
        with self.assertRaises(common.Cancelled):
            self.downloader().download([FakePost(1, videos=[False, False])])
        self.assertEqual([other], list(Path(self.folder).iterdir()))
        self.assertEqual([], self.files())

    def test_fatal_error_stops_the_job(self):
        self.loader.errors["code2"] = TooManyRequestsException("429 Too Many Requests when accessing https://x")
        with self.assertRaises(common.EngineError) as caught:
            self.downloader().download([FakePost(1), FakePost(2), FakePost(3)])
        self.assertEqual(common.RATE_LIMITED, caught.exception.code)
        self.assertEqual(["code1"], self.loader.downloaded)
        self.assertEqual("code2", self.problems()[0]["item"])

    def test_other_errors_do_not_stop_the_job(self):
        self.loader.errors["code1"] = QueryReturnedNotFoundException("404 Not Found when accessing https://x")
        downloader = self.downloader()
        downloader.download([FakePost(1), FakePost(2)])
        downloader.raise_if_nothing_saved()
        self.assertEqual((1, 0, 1), self.counts())
        self.assertEqual(common.NOT_FOUND, self.problems()[0]["code"])

    def test_a_run_of_failures_stops_the_job(self):
        self.loader.errors = {f"code{n}": ValueError("broken") for n in range(20)}
        with self.assertRaises(common.EngineError):
            self.downloader().download([FakePost(n) for n in range(20)])
        self.assertEqual(5, self.job.failed)

    def test_job_in_which_everything_failed_is_a_failure(self):
        self.loader.errors["code1"] = ValueError("broken")
        downloader = self.downloader()
        downloader.download([FakePost(1)])
        with self.assertRaises(common.EngineError):
            downloader.raise_if_nothing_saved()

    def test_unreadable_item_is_passed_over(self):
        self.downloader().download(FakeNodeIterator([FakePost(1), KeyError("x"), FakePost(2)]))
        self.assertEqual((2, 0, 1), self.counts())

    def test_failed_page_ends_the_section(self):
        def posts():
            yield FakePost(1)
            raise ConnectionException("page failed")

        with self.assertRaises(ConnectionException):
            self.downloader().download(posts())

    def test_changed_post_is_retried(self):
        calls = []

        def once(item):
            calls.append(item)
            if len(calls) == 1:
                raise PostChangedException()

        self.loader.on_download = once
        self.downloader().download([FakePost(1)])
        self.assertEqual((1, 0, 0), self.counts())

    def test_carousel_ids(self):
        self.loader.captions = True
        self.downloader().download([FakePost(1, videos=[False, True])])
        self.assertEqual(["code1_1", "code1_2", "code1#caption"], self.files())

    def test_a_caption_does_not_mark_a_carousel_as_saved(self):
        # What an earlier run leaves behind when it is stopped right after the caption.
        self.downloader(known=["code1#caption", "code1"]).download([FakePost(1, videos=[False, False])])
        self.assertEqual(["code1_1", "code1_2"], self.files())

    def test_items_with_the_same_name_are_both_saved(self):
        self.loader.format_filename = lambda item, target=None: "same-second"
        patterns = []
        self.loader.on_download = lambda item: patterns.append(self.loader.filename_pattern)
        self.downloader().download([FakeStoryItem(11), FakeStoryItem(12)], story=True)
        self.assertEqual(["{date_utc}_UTC", "{date_utc}_UTC_{mediaid}"], patterns)
        self.assertEqual("{date_utc}_UTC", self.loader.filename_pattern)

    def test_story_video_that_only_left_a_cover_is_a_failure(self):
        self.downloader().download([FakeStoryItem(11, is_video=True), FakeStoryItem(12)], story=True)
        self.assertEqual(["12"], self.files())
        self.assertEqual((1, 0, 1), self.counts())
        self.assertEqual(["12.jpg"], [path.name for path in Path(self.folder).iterdir()])

    def test_one_closed_post_does_not_end_a_logged_out_listing(self):
        self.loader.errors["code1"] = LoginRequiredException("x")
        downloader = engine.ItemDownloader(self.loader, self.job, {}, (), self.folder, "nasa", False, self.written,
                                           listing=True)
        downloader.download([FakePost(1), FakePost(2)])
        self.assertEqual((1, 0, 1), self.counts())

    def test_a_closed_door_ends_a_logged_out_listing(self):
        self.loader.errors = {f"code{n}": LoginRequiredException("x") for n in range(9)}
        downloader = engine.ItemDownloader(self.loader, self.job, {}, (), self.folder, "nasa", False, self.written,
                                           listing=True)
        with self.assertRaises(common.EngineError) as caught:
            downloader.download([FakePost(n) for n in range(9)])
        self.assertEqual((common.LOGIN_REQUIRED, 5), (caught.exception.code, self.job.failed))

    def test_carousel_ids_for_files_named_after_their_url(self):
        self.loader.format_filename = lambda item, target=None: "{filename}"
        paths = [f"{self.folder}/code1-img1.jpg", f"{self.folder}/code1-vid2.mp4", f"{self.folder}/code1-img1.txt"]
        indexes = self.downloader()._carousel_indexes(FakePost(1, videos=[False, True]), paths)
        self.assertEqual({paths[0]: 1, paths[1]: 2}, indexes)

    def test_unfinished_carousel_is_completed_later(self):
        post = FakePost(1, videos=[False, False])
        self.downloader(known=["code1_1"]).download([post])
        self.assertEqual(["code1_2"], self.files())
        self.assertEqual(["code1_2.jpg"], [path.name for path in Path(self.folder).iterdir()])

    def test_finished_carousel_is_known(self):
        post = FakePost(1, videos=[False, False])
        self.downloader(known=["code1_1", "code1_2"]).download([post])
        self.assertEqual([], self.loader.downloaded)

    def test_failed_carousel_reports_only_finished_media(self):
        self.loader.errors["code1"] = ValueError("broken")
        self.downloader().download([FakePost(1, videos=[False, False])])
        self.assertEqual(["code1_1"], self.files())
        self.assertEqual((0, 0, 1), self.counts())

    def test_story_items_use_their_numeric_id(self):
        self.downloader(known=["12"]).download([FakeStoryItem(11), FakeStoryItem(12)], story=True)
        self.assertEqual(["11"], self.files())
        self.assertEqual((1, 1, 0), self.counts())

    def test_known_posts_are_not_looked_up(self):
        looked_up = []

        def wrap(node):
            looked_up.append(node["code"])
            return FakePost(int(node["code"][4:]))

        iterator = SimpleNamespace(_node_wrapper=wrap, _is_first=object())
        engine.skip_known_lookups(iterator, frozenset({"code1", "code2_1"}))
        items = [iterator._node_wrapper({"code": f"code{n}"}) for n in (1, 2)]
        self.assertEqual(["code2"], looked_up)
        self.downloader(known=["code1"]).download(items)
        self.assertEqual((1, 1, 0), self.counts())


class LinkTest(unittest.TestCase):
    def follow(self, location, logged_in=False):
        response = SimpleNamespace(status_code=302, headers={"location": location}, text="")
        job = common.Job(lambda _: None, threading.Event())
        return engine.follow_link(SimpleNamespace(get=lambda *a, **k: response),
                                  "https://www.instagram.com/share/x", job, logged_in)

    def test_blocked_links_say_why(self):
        for location, logged_in, code in (
            ("https://www.instagram.com/challenge/?next=/p/x/", True, common.CHECKPOINT),
            ("https://www.instagram.com/accounts/login/", False, common.LOGIN_REQUIRED),
            ("https://www.instagram.com/accounts/login/", True, common.LOGIN_EXPIRED),
        ):
            with self.subTest(location), self.assertRaises(common.EngineError) as caught:
                self.follow(location, logged_in)
            self.assertEqual(code, caught.exception.code)

    def test_hashtags_are_decoded(self):
        self.assertEqual({"type": "hashtag", "tag": "caf\u00e9"},
                         engine.parse_instagram_url("https://www.instagram.com/explore/tags/caf%C3%A9/"))


class CancellableLoaderTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = str(Path(temp.name, "video.mp4"))
        self.cancel = threading.Event()
        self.written = []
        self.context = SimpleNamespace(sleep=True)
        engine.make_cancellable(SimpleNamespace(context=self.context), common.Job(lambda _: None, self.cancel),
                                self.written)

    def response(self, chunks, before_read=lambda: None):
        remaining = list(chunks)

        def read(_size):
            before_read()
            return remaining.pop(0) if remaining else b""

        return SimpleNamespace(raw=SimpleNamespace(read=read), close=lambda: None)

    def test_writes_the_whole_response(self):
        self.context.write_raw(self.response([b"ab", b"cd"]), self.path)
        self.assertEqual(b"abcd", Path(self.path).read_bytes())
        self.assertEqual([self.path], self.written)

    def test_cancel_during_a_file_removes_it(self):
        with self.assertRaises(common.Cancelled):
            self.context.write_raw(self.response([b"ab", b"cd"], before_read=self.cancel.set), self.path)
        self.assertEqual([], list(Path(self.path).parent.iterdir()))
        self.assertEqual([], self.written)

    def test_cancel_interrupts_the_pause_between_requests(self):
        self.cancel.set()
        with self.assertRaises(common.Cancelled):
            self.context.do_sleep()


class ClassifyTest(unittest.TestCase):
    def code(self, exc, logged_in=False):
        return engine.classify(exc, logged_in).code

    def test_exception_types(self):
        self.assertEqual(common.LOGIN_REQUIRED, self.code(LoginRequiredException("x")))
        self.assertEqual(common.LOGIN_EXPIRED, self.code(LoginRequiredException("x"), logged_in=True))
        self.assertEqual(common.PRIVATE, self.code(PrivateProfileNotFollowedException("x")))
        self.assertEqual(common.NOT_FOUND, self.code(QueryReturnedNotFoundException("x")))
        self.assertEqual(common.CHECKPOINT, self.code(AbortDownloadException('400 - message "checkpoint_required"')))
        self.assertEqual(common.RATE_LIMITED, self.code(AbortDownloadException('message "feedback_required"')))
        self.assertEqual(common.LOGIN_EXPIRED,
                         self.code(AbortDownloadException("Redirected to login page."), logged_in=True))
        self.assertEqual(common.LOGIN_REQUIRED, self.code(BadResponseException("Fetching Post metadata failed.")))
        self.assertEqual(common.NOT_FOUND,
                         self.code(BadResponseException("Fetching Post metadata failed."), logged_in=True))

    def test_status_codes(self):
        text = "JSON Query to api/graphql: {} when accessing https://www.instagram.com/api/graphql"
        self.assertEqual(common.RATE_LIMITED, self.code(ConnectionException(text.format("429 Too Many Requests"))))
        self.assertEqual(common.LOGIN_REQUIRED, self.code(ConnectionException(text.format("401 Unauthorized"))))
        self.assertEqual(common.LOGIN_EXPIRED,
                         self.code(ConnectionException(text.format("403 Forbidden")), logged_in=True))
        wait = '401 Unauthorized - "fail" status, message "Please wait a few minutes before you try again."'
        self.assertEqual(common.RATE_LIMITED, self.code(ConnectionException(text.format(wait))))

    def test_digits_in_ids_are_not_status_codes(self):
        error = ConnectionException(
            "JSON Query to api/v1/media/4290401/info/: 500 Server Error when accessing https://i.instagram.com/429")
        self.assertEqual(common.UNKNOWN, self.code(error))

    def test_network_failure_hidden_by_from_none(self):
        try:
            try:
                raise TimeoutError("timed out")
            except TimeoutError:
                raise ConnectionException("download_pic(...): timed out") from None
        except ConnectionException as exc:
            self.assertEqual(common.NETWORK, self.code(exc))

    def test_full_disk(self):
        self.assertEqual(common.STORAGE_FULL, self.code(OSError(28, "No space left on device")))


class LinkTest(unittest.TestCase):
    def test_parse(self):
        base = "https://www.instagram.com"
        cases = {
            f"{base}/p/ABCdef123/?igsh=x": {"type": "post", "shortcode": "ABCdef123", "owner": None},
            f"{base}/nasa/reel/ABCdef123/": {"type": "reel", "shortcode": "ABCdef123", "owner": "nasa"},
            f"{base}/nasa?igsh=x": {"type": "profile", "username": "nasa"},
            f"{base}/stories/nasa/123/": {"type": "story", "username": "nasa", "storyId": "123"},
            f"{base}/stories/highlights/123/": {"type": "highlight", "highlightId": "123"},
            f"{base}/s/aGlnaGxpZ2h0OjEyMw==?x=1": {"type": "highlight", "highlightId": "123"},
            f"{base}/accounts/login/?next=%2Freel%2FABCdef123%2F": {"type": "reel", "shortcode": "ABCdef123",
                                                                    "owner": None},
            f"{base}/share/p/ABCdef123/": None,
            f"{base}/": None,
            "https://example.com/p/ABCdef123/": None,
            "https://instagram.com.example.com/p/ABCdef123/": None,
        }
        for url, expected in cases.items():
            with self.subTest(url):
                self.assertEqual(expected, engine.parse_instagram_url(url))

    def follow(self, responses):
        requested = []

        def get(url, **_kwargs):
            requested.append(url)
            status, location, text = responses.pop(0)
            return SimpleNamespace(status_code=status, headers={"location": location} if location else {}, text=text)

        job = common.Job(lambda _: None, threading.Event())
        target = engine.follow_link(SimpleNamespace(get=get), "https://www.instagram.com/share/abc", job)
        return target, requested

    def test_follows_redirects_without_loading_the_target(self):
        target, requested = self.follow([
            (302, "/share/r/abc/", ""),
            (302, "https://www.instagram.com/reel/XYZab/", ""),
        ])
        self.assertEqual({"type": "reel", "shortcode": "XYZab", "owner": None}, target)
        self.assertEqual(2, len(requested))

    def test_never_leaves_instagram(self):
        with self.assertRaises(common.EngineError) as caught:
            self.follow([(302, "https://example.com/p/XYZab/", "")])
        self.assertEqual(common.NOT_FOUND, caught.exception.code)

    def test_canonical_address_in_the_page(self):
        page = '<meta property="og:url" content="https://www.instagram.com/p/XYZab/" />'
        target, _ = self.follow([(200, None, page)])
        self.assertEqual("XYZab", target["shortcode"])


class RequestRulesTest(unittest.TestCase):
    def test_login_is_required_only_when_nothing_else_was_requested(self):
        profile = {"type": "profile", "username": "nasa"}
        engine._require_login(profile, {"sections": ["posts", "stories"]}, False)
        engine._require_login(profile, {"sections": ["stories"]}, True)
        for target, sections in ((profile, ["stories", "tagged"]), ({"type": "hashtag", "tag": "x"}, [])):
            with self.assertRaises(common.EngineError) as caught:
                engine._require_login(target, {"sections": sections}, False)
            self.assertEqual(common.LOGIN_REQUIRED, caught.exception.code)

    def test_file_template_cannot_leave_the_folder(self):
        self.assertEqual("etc/{shortcode}", engine.safe_file_template("/../../etc/./{shortcode}"))
        self.assertIsNone(engine.safe_file_template(" "))


if __name__ == "__main__":
    unittest.main()
