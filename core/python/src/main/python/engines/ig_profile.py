"""Profile lookup for the Instaloader engine, and the error inspection it needs.

Instaloader reads a profile from its public web page, always without the login. Instagram often
serves that page without the profile data, or redirects it to the login page, which Instaloader
reports as "does not exist" or "logged out". The web_profile_info endpoint uses the login and
frequently works in those cases.
"""

from __future__ import annotations

import re
from typing import Any, Dict, Iterator, Optional

from engines import common

_APP_ID = "936619743392459"  # public id of the instagram.com web app
_USERNAME = re.compile(r"[a-z0-9._]{1,30}")
#: "429 Too Many Requests when accessing https://…", as formatted by InstaloaderContext._response_error.
_STATUS = re.compile(r"(?:^|: )([1-5]\d\d)\b[^\n]{0,400}? when accessing ")


# -- error inspection --------------------------------------------------------

def error_chain(exc: BaseException) -> Iterator[BaseException]:
    """`exc` and the errors that caused it.

    Instaloader raises ConnectionException "from None" after its last retry, which leaves the
    real cause only in __context__.
    """
    current: Optional[BaseException] = exc
    for _ in range(10):
        if current is None:
            return
        yield current
        following = current.__cause__
        if following is None and type(current).__name__ == "ConnectionException":
            following = current.__context__
        current = following


def type_names(exc: BaseException) -> set:
    """Class names of `exc` and its bases. Matching by name keeps this usable without the packages."""
    return {cls.__name__ for cls in type(exc).__mro__}


def is_network_failure(exc: BaseException) -> bool:
    """True when no usable answer arrived at all, as opposed to Instagram answering with an error."""
    for error in error_chain(exc):
        if type_names(error) & {"ConnectionError", "Timeout", "TimeoutError", "ChunkedEncodingError"}:
            return True
        if any(cls.__module__.startswith("urllib3") and cls.__name__ == "HTTPError" for cls in type(error).__mro__):
            return True
    return False


def http_status(exc: BaseException) -> Optional[int]:
    """HTTP status that Instaloader put into the message, or None."""
    for error in error_chain(exc):
        match = _STATUS.search(str(error))
        if match:
            return int(match.group(1))
    return None


# -- lookup ------------------------------------------------------------------

def normalize_username(username: str) -> str:
    return username.strip().lstrip("@").split("/")[0].split("?")[0].lower()


def _fetch_web_profile_info(loader: Any, username: str) -> Dict[str, Any]:
    """The user node from web_profile_info. Raises EngineError when Instagram refuses."""
    context = loader.context
    logged_in = context.is_logged_in
    context.do_sleep()
    response = context._session.get(
        "https://www.instagram.com/api/v1/users/web_profile_info/",
        params={"username": username},
        headers={
            "Accept": "*/*",
            "X-IG-App-ID": _APP_ID,
            "X-Requested-With": "XMLHttpRequest",
            "Referer": f"https://www.instagram.com/{username}/",
        },
        allow_redirects=False,
    )
    status = response.status_code
    detail = f"web_profile_info answered {status} for {username}"
    if status == 404:
        # A missing account is answered in JSON. The generic "Page Not Found" web page means the
        # endpoint is closed to this visitor, which says nothing about the account.
        if "json" in (response.headers.get("Content-Type") or "").lower():
            raise common.EngineError(common.NOT_FOUND, detail)
        raise common.EngineError(common.UNKNOWN if logged_in else common.LOGIN_REQUIRED, detail)
    if status == 429:
        raise common.EngineError(common.RATE_LIMITED, detail)
    body = response.text[:2000].lower()
    if "checkpoint_required" in body or "challenge_required" in body:
        raise common.EngineError(common.CHECKPOINT, detail)
    if "please wait a few minutes" in body:
        raise common.EngineError(common.RATE_LIMITED, detail)
    if status == 401 or 300 <= status < 400:
        raise common.EngineError(common.LOGIN_EXPIRED if logged_in else common.LOGIN_REQUIRED, detail)
    if status == 403 and not logged_in:
        raise common.EngineError(common.LOGIN_REQUIRED, detail)
    if status != 200:
        raise common.EngineError(common.UNKNOWN, detail)
    try:
        user = (response.json().get("data") or {}).get("user")
    except (ValueError, AttributeError):
        raise common.EngineError(common.UNKNOWN, f"{detail} without JSON") from None
    if not user:
        raise common.EngineError(common.NOT_FOUND, f"Profile {username} does not exist")
    return user


def _fallback_allowed(exc: Exception) -> bool:
    """Asking a second endpoint cannot help when offline, rate limited or blocked."""
    if isinstance(exc, (common.EngineError, common.Cancelled)) or is_network_failure(exc):
        return False
    if http_status(exc) == 429 or any("TooManyRequestsException" in type_names(e) for e in error_chain(exc)):
        return False
    text = str(exc).lower()
    return not any(word in text for word in ("checkpoint_required", "challenge_required", "feedback_required",
                                             "please wait a few minutes"))


def fetch_profile(loader: Any, username: str) -> Any:
    """The instaloader Profile for `username`. Raises EngineError or an instaloader exception."""
    from instaloader import Profile

    username = normalize_username(username)
    if not _USERNAME.fullmatch(username):
        raise common.EngineError(common.NOT_FOUND, f"Not a username: {username}")
    try:
        return Profile.from_username(loader.context, username)
    except Exception as exc:
        if not _fallback_allowed(exc):
            raise
        first_error = exc
    try:
        return Profile(loader.context, _fetch_web_profile_info(loader, username))
    except common.EngineError as exc:
        if exc.code == common.UNKNOWN:
            raise first_error
        raise


def profile_preview(loader: Any, username: str) -> Dict[str, Any]:
    """Facts shown before a download, in at most two requests."""
    from instaloader import Profile

    username = normalize_username(username)
    logged_in = loader.context.is_logged_in
    node: Optional[Dict[str, Any]] = None
    if logged_in:
        # Only this endpoint returns the viewer's relationship to the account in one request.
        try:
            node = _fetch_web_profile_info(loader, username)
        except common.EngineError as exc:
            if exc.code != common.UNKNOWN:
                raise
    if node is None:
        # Read the node itself: Profile's properties would send further requests for missing fields.
        node = Profile.from_username(loader.context, username)._node
    # A page that was read without the login says nothing about whether the viewer follows the account.
    relation_known = not logged_in or "followed_by_viewer" in node or bool(node.get("friendship_status"))
    node = Profile._normalize_profile_data(node)
    return {
        "type": "profile",
        "owner": (node.get("username") or username).lower(),
        "item_count": (node.get("edge_owner_to_timeline_media") or {}).get("count"),
        "avatar_url": node.get("profile_pic_url_hd"),
        "is_private": bool(node.get("is_private")) and relation_known,
        "followed_by_viewer": bool(node.get("followed_by_viewer")),
    }
