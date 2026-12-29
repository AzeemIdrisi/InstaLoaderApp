"""Unit tests for reading Instagram's answers to a profile lookup."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

from engines import common, ig_profile  # noqa: E402


class Response(SimpleNamespace):
    def json(self):
        return self.payload


def loader(response: Response, logged_in: bool) -> SimpleNamespace:
    session = SimpleNamespace(get=lambda *_a, **_k: response)
    return SimpleNamespace(context=SimpleNamespace(
        is_logged_in=logged_in, do_sleep=lambda: None, _session=session))


def answer(status: int, content_type: str, text: str = "", payload=None) -> Response:
    return Response(status_code=status, headers={"Content-Type": content_type}, text=text, payload=payload)


class WebProfileInfoTest(unittest.TestCase):
    def code(self, response: Response, logged_in: bool = False) -> str:
        with self.assertRaises(common.EngineError) as caught:
            ig_profile._fetch_web_profile_info(loader(response, logged_in), "nasa")
        return caught.exception.code

    def test_web_page_404_is_a_closed_door_not_a_missing_account(self) -> None:
        page = answer(404, "text/html; charset=utf-8", "<title>Page Not Found</title>")
        self.assertEqual(common.LOGIN_REQUIRED, self.code(page))
        self.assertEqual(common.UNKNOWN, self.code(page, logged_in=True))

    def test_json_404_is_a_missing_account(self) -> None:
        self.assertEqual(common.NOT_FOUND, self.code(answer(404, "application/json", "{}")))

    def test_empty_user_is_a_missing_account(self) -> None:
        self.assertEqual(common.NOT_FOUND, self.code(answer(200, "application/json", "{}", {"data": {"user": None}})))

    def test_user_is_returned(self) -> None:
        good = answer(200, "application/json", "{}", {"data": {"user": {"username": "nasa"}}})
        self.assertEqual({"username": "nasa"}, ig_profile._fetch_web_profile_info(loader(good, False), "nasa"))


if __name__ == "__main__":
    unittest.main()
