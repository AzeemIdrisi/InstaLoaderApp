import datetime
import sys
import unittest
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

from engines import ig_filters  # noqa: E402


class FakePost:
    likes = 0
    is_video = False
    caption = None
    caption_hashtags = ()
    video_duration = None
    date_utc = datetime.datetime(2024, 1, 1)
    date_local = datetime.datetime(2024, 1, 1, tzinfo=datetime.timezone.utc)

    def get_comments(self):
        raise AssertionError("a filter must not be able to call methods")


def post(**values):
    defaults = {name: getattr(FakePost, name) for name in ig_filters.allowed_names(FakePost)}
    return SimpleNamespace(**{**defaults, **values})


class MissingCaptionTest(unittest.TestCase):
    def test_a_post_without_caption_counts_as_an_empty_one(self):
        matches = ig_filters.compile_filter("'ad' not in caption", FakePost)
        self.assertTrue(matches(post(caption=None)))
        self.assertFalse(matches(post(caption="an ad")))


class ValidationTest(unittest.TestCase):
    def check(self, expression):
        return ig_filters.validate(expression, FakePost)

    def test_valid_expressions(self):
        for expression in ("", "   ", "is_video", "likes > 100 and not is_video", "10 < likes <= 20",
                           "'cat' in caption_hashtags", "likes in [1, 2]", "date_utc >= datetime(2024, 1, 31)"):
            with self.subTest(expression):
                self.assertIsNone(self.check(expression))

    def test_unknown_name(self):
        self.assertEqual("Unknown name: xyz", self.check("xyz > 1"))
        self.assertEqual("Unknown name: datetime", self.check("date_utc > datetime"))

    def test_methods_and_private_names_are_unknown(self):
        self.assertEqual("Unknown name: get_comments", self.check("get_comments"))
        self.assertEqual("Unknown name: __class__", self.check("__class__"))

    def test_unsafe_syntax_is_rejected(self):
        message = "Only comparisons and and/or/not are allowed"
        for expression in ("get_comments()", "caption.upper()", "caption.__class__", "likes + 1 > 2", "caption[0]",
                           "[x for x in caption]", "lambda: 1", "likes if is_video else 1", "f'{likes}'", "b'x'",
                           "(likes := 5)", "__import__('os')", "-likes > 1"):
            with self.subTest(expression):
                self.assertEqual(message, self.check(expression))

    def test_dates(self):
        message = "Write dates as datetime(2024, 1, 31)"
        for expression in ("date_utc > datetime(2024, 13, 1)", "date_utc > datetime()",
                           "date_utc > datetime(year=2024, month=1, day=1)", "date_utc > datetime(likes, 1, 1)"):
            with self.subTest(expression):
                self.assertEqual(message, self.check(expression))

    def test_syntax_errors_are_reported(self):
        self.assertTrue(self.check("likes >").startswith("Not a valid filter"))
        self.assertTrue(self.check("likes = 5").startswith("Not a valid filter"))

    def test_too_long(self):
        self.assertEqual("The filter is too long", self.check("likes > 1 or " * 200 + "is_video"))


class EvaluationTest(unittest.TestCase):
    def matches(self, expression, **values):
        return ig_filters.compile_filter(expression, FakePost)(post(**values))

    def test_blank_filter_is_none(self):
        self.assertIsNone(ig_filters.compile_filter(" ", FakePost))
        self.assertIsNone(ig_filters.compile_filter(None, FakePost))

    def test_invalid_filter_raises(self):
        with self.assertRaises(ig_filters.FilterError):
            ig_filters.compile_filter("nope", FakePost)

    def test_comparisons(self):
        self.assertTrue(self.matches("likes > 100 and not is_video", likes=101))
        self.assertFalse(self.matches("likes > 100 and not is_video", likes=101, is_video=True))
        self.assertTrue(self.matches("'cat' in caption_hashtags", caption_hashtags=["cat"]))
        self.assertTrue(self.matches("likes in (1, 2)", likes=2))

    def test_dates_with_and_without_time_zone(self):
        self.assertTrue(self.matches("date_utc < datetime(2024, 1, 31)"))
        self.assertTrue(self.matches("date_local < datetime(2024, 1, 31)"))
        self.assertFalse(self.matches("date_local > datetime(2024, 1, 31)"))

    def test_missing_value_does_not_match(self):
        self.assertFalse(self.matches("video_duration > 10"))
        self.assertTrue(self.matches("video_duration > 10", video_duration=11.5))


if __name__ == "__main__":
    unittest.main()
