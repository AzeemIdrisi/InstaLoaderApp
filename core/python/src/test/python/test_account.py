"""Unit tests for judging whether Instagram still accepts a login."""

import sys
import types
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

try:
    import requests  # noqa: F401
except ImportError:  # not needed on the host; every call is replaced below
    stub = types.ModuleType("requests")
    stub.get = None
    stub.exceptions = SimpleNamespace(RequestException=OSError)
    sys.modules["requests"] = stub

from engines import account  # noqa: E402

SESSION = {"cookies": [{"name": "sessionid", "value": "x"}]}


class WhoAmITest(unittest.TestCase):
    def status(self, code, body, location=None):
        def read():
            if body is None:
                raise ValueError()
            return body

        response = SimpleNamespace(status_code=code, json=read, headers={"Location": location} if location else {},
                                   url="https://www.instagram.com/", close=lambda: None)
        with mock.patch.object(account.requests, "get", lambda *a, **k: response):
            return account.who_am_i(SESSION)["status"]

    def test_a_pause_or_check_is_not_a_logout(self):
        for code, message in ((401, "Please wait a few minutes before you try again."), (403, "feedback_required"),
                              (400, "checkpoint_required"), (403, "challenge_required")):
            with self.subTest(message):
                self.assertEqual("unknown", self.status(code, {"message": message, "require_login": True}))

    def test_logged_out(self):
        self.assertEqual("invalid", self.status(403, {"message": "login_required"}))
        self.assertEqual("invalid", self.status(401, {"message": "", "require_login": True}))
        self.assertEqual("invalid", self.status(302, None, "https://www.instagram.com/accounts/login/"))
        self.assertEqual("invalid", account.who_am_i(None)["status"])

    def test_unreadable_answers_decide_nothing(self):
        self.assertEqual("unknown", self.status(403, None))
        self.assertEqual("unknown", self.status(500, None))

    def test_valid(self):
        self.assertEqual("valid", self.status(200, {"user": {"username": "me"}}))


if __name__ == "__main__":
    unittest.main()
