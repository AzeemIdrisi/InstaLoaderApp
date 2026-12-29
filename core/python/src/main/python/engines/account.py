"""Checks who an Instagram login belongs to, without going through a download engine."""

from __future__ import annotations

from typing import Any, Dict, Optional

import requests

from . import common

CURRENT_USER_URL = "https://www.instagram.com/api/v1/accounts/current_user/?edit=true"
WEB_APP_ID = "936619743392459"
TIMEOUT_SECONDS = 12

VALID = "valid"
INVALID = "invalid"
UNKNOWN = "unknown"

#: Messages Instagram sends with a 4xx when the login itself is no longer accepted.
_LOGGED_OUT_MESSAGES = ("login_required", "user_has_logged_out", "not authorized", "unauthorized")


_STILL_LOGGED_IN_MESSAGES = ("wait a few minutes", "feedback_required", "checkpoint", "challenge")


def _result(status: str) -> Dict[str, Any]:
    return {"status": status}


def _json(response: "requests.Response") -> Optional[Dict[str, Any]]:
    try:
        data = response.json()
    except ValueError:
        return None
    return data if isinstance(data, dict) else None


def _is_login_redirect(response: "requests.Response") -> bool:
    location = response.headers.get("Location") or ""
    return "/accounts/login" in location


def who_am_i(session: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    """{"status": "valid", "username": str, "avatar_url": str | None}
    | {"status": "invalid"} | {"status": "unknown"}"""
    cookies = common.cookie_dict(session)
    if not cookies.get("sessionid"):
        return _result(INVALID)

    headers = {
        "User-Agent": common.DEFAULT_USER_AGENT,
        "Accept": "*/*",
        "Accept-Language": "en-US,en;q=0.9",
        "X-IG-App-ID": WEB_APP_ID,
        "X-Requested-With": "XMLHttpRequest",
        "Referer": "https://www.instagram.com/accounts/edit/",
    }
    csrf_token = cookies.get("csrftoken")
    if csrf_token:
        headers["X-CSRFToken"] = csrf_token

    try:
        response = requests.get(
            CURRENT_USER_URL,
            headers=headers,
            cookies=cookies,
            timeout=TIMEOUT_SECONDS,
            allow_redirects=False,
        )
    except requests.exceptions.RequestException:
        return _result(UNKNOWN)

    try:
        status = response.status_code
        if status in (301, 302, 303, 307, 308):
            # Anything other than the login page (a challenge, a consent screen) leaves the
            # login's state open.
            return _result(INVALID if _is_login_redirect(response) else UNKNOWN)
        if status == 429 or status >= 500:
            return _result(UNKNOWN)

        data = _json(response)
        if status == 200:
            user = (data or {}).get("user")
            if isinstance(user, dict) and user.get("username"):
                return {
                    "status": VALID,
                    "username": str(user["username"]),
                    "avatar_url": user.get("profile_pic_url") or None,
                }
            if data is None and "/accounts/login" in (response.url or ""):
                return _result(INVALID)
        if data is not None:
            message = str(data.get("message") or "").lower()
            # Instagram also answers 401 to a login it still accepts, to slow it down or to have the
            # user confirm something. Neither says that the login is gone.
            if any(marker in message for marker in _STILL_LOGGED_IN_MESSAGES):
                return _result(UNKNOWN)
            if data.get("require_login") is True or any(marker in message for marker in _LOGGED_OUT_MESSAGES):
                return _result(INVALID)
        return _result(UNKNOWN)
    finally:
        response.close()
