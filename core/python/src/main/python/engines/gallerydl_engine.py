"""Download engine backed by gallery-dl. See engines/common.py for the protocol.

gallery-dl keeps its configuration, its caches and its request timer in module globals, so
only one job or lookup may use it at a time (_SLOT).

gallery_dl is imported inside functions: the pure helpers below stay importable, and testable,
without the package.
"""

from __future__ import annotations

import base64
import binascii
import collections
import contextlib
import datetime
import logging
import os
import re
import threading
import time
from typing import Any, Callable, Dict, Iterable, Iterator, List, Optional, Tuple
from urllib.parse import parse_qs, unquote, urljoin, urlsplit

from . import common

ROOT = "https://www.instagram.com"

AVATAR = "avatar"
AVATAR_MEDIA_ID = "profile_pic"

#: Request section names; gallery-dl uses the same names for its sub-extractors.
SECTIONS = ("posts", "reels", "stories", "highlights", "tagged")
#: Stories and highlights have no meaningful "newest N", so the limit does not apply to them.
LIMITED_SECTIONS = frozenset({"posts", "reels", "tagged", "tag"})
#: Sections listed newest first, where one old post means the rest are old too.
CHRONOLOGICAL_SECTIONS = frozenset({"posts", "reels"})

#: A profile can pin three posts above newer ones, and the pinned flag is missing from some
#: responses. Only a run longer than this is taken to mean "everything from here on is older".
MAX_PINNED = 3
UNORDERED_TOLERANCE = 12

#: Errors that will hit every other section of the profile as well.
_JOB_ENDING_CODES = common.FATAL_CODES | {common.NETWORK, common.NOT_FOUND, common.PRIVATE}

_SLEEP_STEP_SECONDS = 0.25
_LINK_TIMEOUT_SECONDS = 15
_RESOLVE_TIMEOUT_SECONDS = 15
_MAX_REDIRECTS = 8

_SLOT = threading.Lock()
#: Set while a download waits for _SLOT, so that a lookup holding it gives up.
_RUN_WAITING = threading.Event()


class _Abort(BaseException):
    """Carries an error out of gallery-dl.

    gallery-dl logs and swallows every Exception in Job.run(), and turns some of them into
    "user not found" deeper down. A BaseException passes through both.
    """

    def __init__(self, cause: BaseException) -> None:
        super().__init__(str(cause))
        self.cause = cause


# -- targets and URLs --------------------------------------------------------

_USERNAME = re.compile(r"[a-z0-9._]{1,30}")
_SHORTCODE = re.compile(r"[A-Za-z0-9_-]{5,}")
_REEL_PATHS = frozenset({"reel", "reels", "tv"})
_PROFILE_TABS = frozenset({"reels", "tagged", "saved", "feed", "channel"})
_RESERVED_PATHS = frozenset({
    "p", "reel", "reels", "tv", "stories", "explore", "accounts", "direct", "about", "legal",
    "api", "developer", "privacy", "share", "challenge", "web", "emails", "graphql", "static", "s",
})
_INSTAGRAM_HOSTS = ("instagram.com", "instagr.am", "ig.me")


def target_url(target: Dict[str, Any]) -> str:
    """Canonical Instagram URL of a target; every form has a gallery-dl extractor."""
    kind = target["type"]
    if kind == "profile":
        return f"{ROOT}/{target['username']}/"
    if kind == "post":
        return f"{ROOT}/p/{target['shortcode']}/"
    if kind == "reel":
        return f"{ROOT}/reel/{target['shortcode']}/"
    if kind == "story":
        story_id = target.get("storyId")
        return f"{ROOT}/stories/{target['username']}/" + (f"{story_id}/" if story_id else "")
    if kind == "highlight":
        return f"{ROOT}/stories/highlights/{target['highlightId']}/"
    if kind == "hashtag":
        return f"{ROOT}/explore/tags/{target['tag']}/"
    if kind == "link":
        return target["url"]
    raise common.EngineError(common.UNSUPPORTED, f"Unknown target type: {kind}")


def include_for(target: Dict[str, Any], choices: Dict[str, Any], options: Dict[str, Any]) -> List[str]:
    """Value of gallery-dl's "include" option: the parts of a profile to visit, in order."""
    if target["type"] != "profile":
        return []
    include = [AVATAR] if options.get("profile_picture") else []
    photos, videos = options.get("photos", True), options.get("videos", True)
    wanted = choices.get("sections") or ()
    for section in SECTIONS:
        if section not in wanted or not (photos or videos):
            continue
        # Reels are always videos, and each one costs a request before it could be filtered.
        if section == "reels" and not videos:
            continue
        include.append(section)
    return include


def is_instagram_url(url: str) -> bool:
    parts = urlsplit(url)
    host = (parts.hostname or "").lower()
    return parts.scheme in ("http", "https") and any(
        host == known or host.endswith("." + known) for known in _INSTAGRAM_HOSTS)


def target_from_url(url: str) -> Optional[Dict[str, Any]]:
    """The target an Instagram URL points at, or None for share links and other pages."""
    if not is_instagram_url(url):
        return None
    segments = [unquote(part) for part in urlsplit(url).path.split("/") if part]
    if not segments:
        return None
    first = segments[0].lower()
    second = segments[1] if len(segments) > 1 else ""
    third = segments[2] if len(segments) > 2 else ""

    if first == "p" and _SHORTCODE.fullmatch(second):
        return {"type": "post", "shortcode": second, "owner": None}
    if first in _REEL_PATHS and _SHORTCODE.fullmatch(second):
        return {"type": "reel", "shortcode": second, "owner": None}
    if first == "explore" and second == "tags" and third:
        return {"type": "hashtag", "tag": third.lower()}
    if first == "stories" and second == "highlights" and third.isdecimal():
        return {"type": "highlight", "highlightId": third}
    if first == "stories" and _USERNAME.fullmatch(second.lower()) and second.lower() != "highlights":
        return {"type": "story", "username": second.lower(), "storyId": third if third.isdecimal() else None}
    if first == "s" and second:
        return _target_from_encoded_highlight(second)
    if first in _RESERVED_PATHS or not _USERNAME.fullmatch(first):
        return None
    if second == "p" and _SHORTCODE.fullmatch(third):
        return {"type": "post", "shortcode": third, "owner": first}
    if second in _REEL_PATHS and _SHORTCODE.fullmatch(third):
        return {"type": "reel", "shortcode": third, "owner": first}
    if not second or second in _PROFILE_TABS:
        return {"type": "profile", "username": first}
    return None


def _target_from_encoded_highlight(value: str) -> Optional[Dict[str, Any]]:
    """/s/<base64 of "highlight:<id>"> links, as the app shares them."""
    try:
        decoded = base64.urlsafe_b64decode(value + "=" * (-len(value) % 4)).decode("ascii")
    except (binascii.Error, ValueError):
        return None
    kind, _, highlight_id = decoded.partition(":")
    if kind == "highlight" and highlight_id.isdecimal():
        return {"type": "highlight", "highlightId": highlight_id}
    return None


def follow_link(url: str, session: Optional[Dict[str, Any]], user_agent: str = "",
                check: Callable[[], None] = lambda: None) -> Dict[str, Any]:
    """Follow a share or short link to the target it stands for. Raises EngineError."""
    import requests

    logged_in = common.is_logged_in(session)
    login_code = common.LOGIN_EXPIRED if logged_in else common.LOGIN_REQUIRED
    current = url
    with requests.Session() as http:
        http.headers["User-Agent"] = user_agent or common.DEFAULT_USER_AGENT
        for name, value in common.cookie_dict(session).items():
            # The domain keeps the login away from any other host in the redirect chain.
            http.cookies.set(name, value, domain=".instagram.com")

        for _ in range(_MAX_REDIRECTS):
            target = target_from_url(current)
            if target is not None:
                return target
            if not is_instagram_url(current):
                break
            path = urlsplit(current).path
            if path.startswith("/accounts/login"):
                following = parse_qs(urlsplit(current).query).get("next", [""])[0]
                target = target_from_url(urljoin(ROOT, following)) if following else None
                if target is not None:
                    return target
                raise common.EngineError(login_code, "The link redirects to the login page")
            if path.startswith("/challenge"):
                raise common.EngineError(common.CHECKPOINT, "The link redirects to a challenge page")

            check()
            try:
                response = http.get(current, allow_redirects=False, stream=True, timeout=_LINK_TIMEOUT_SECONDS)
            except requests.RequestException as exc:
                raise map_error(exc, logged_in) from exc
            response.close()
            if response.status_code == 429:
                raise common.EngineError(common.RATE_LIMITED, "HTTP 429 while opening the link")
            location = response.headers.get("Location")
            if not location:
                break
            current = urljoin(current, location)
    raise common.EngineError(common.NOT_FOUND, "The link does not lead to a post, story or profile")


# -- file names --------------------------------------------------------------

DEFAULT_FILE_TEMPLATE = "{date_utc}_UTC"
_DATE_FORMAT = "%Y-%m-%d_%H-%M-%S"
_PLACEHOLDER = re.compile(r"\{(\w+)(?::([^{}]*))?\}")
_DATE_SPEC = re.compile(r"%[\w%. -]*")
_FIELDS = {
    "date": "date",
    "date_utc": "date",
    "owner_username": "username",
    "username": "username",
    "profile": "username",
    "target": "username",
    "owner_id": "owner_id",
    "shortcode": "post_shortcode",
    "mediaid": "post_id",
}
#: This many posts in a row that cannot be looked up mean that something else is wrong.
_MAX_FAILED_LOOKUPS = 5
_UNIQUE_FIELDS = frozenset({"post_shortcode", "post_id"})


def _translate_template(template: str) -> Optional[str]:
    unique = False
    parts: List[str] = []
    literals: List[str] = []
    position = 0
    for match in _PLACEHOLDER.finditer(template):
        literals.append(template[position:match.start()])
        parts.append(literals[-1])
        position = match.end()
        field, spec = _FIELDS.get(match[1]), match[2]
        if field is None:
            return None
        if field == "date":
            if spec and not _DATE_SPEC.fullmatch(spec):
                return None
            parts.append(f"{{date:{spec or _DATE_FORMAT}}}")
            unique = unique or not spec
        elif spec:
            return None
        else:
            parts.append(f"{{{field}}}")
            unique = unique or field in _UNIQUE_FIELDS
    literals.append(template[position:])
    parts.append(literals[-1])
    if any("{" in text or "}" in text for text in literals):
        return None
    if not unique:
        # Posts would share one name, and gallery-dl skips a file whose name is taken.
        parts.append("_{post_shortcode}" if any(parts) else "{post_shortcode}")
    return "".join(parts)


def filename_format(template: str) -> Dict[str, str]:
    """Translate the app's file template to gallery-dl's conditional "filename" option.

    Keys are conditions on the file's metadata, tried in order; "" is the fallback.
    """
    cleaned = "".join(ch for ch in template or "" if ch.isprintable()).strip()
    base = (_translate_template(cleaned) if cleaned else None) or _translate_template(DEFAULT_FILE_TEMPLATE)
    # In a story the post fields describe the whole reel; the item has its own.
    story = base.replace("{post_shortcode}", "{shortcode}").replace("{post_id}", "{media_id}")
    # Two posts can share a time, which is all the default name holds. app_name_taken is set by the
    # job for the second one.
    return {
        "app_name_taken and type in ('story', 'highlight')": story + "_{media_id}.{extension}",
        "app_name_taken and (count > 1 or num > 1)": base + "_{post_shortcode}_{num}.{extension}",
        "app_name_taken": base + "_{post_shortcode}.{extension}",
        "type in ('story', 'highlight') and count > 1": story + "_{num}.{extension}",
        "type in ('story', 'highlight')": story + ".{extension}",
        "count > 1 or num > 1": base + "_{num}.{extension}",
        "": base + ".{extension}",
    }


# -- file metadata -----------------------------------------------------------

KIND_PHOTO = "photo"
KIND_VIDEO = "video"
KIND_THUMBNAIL = "thumbnail"
KIND_AUDIO = "audio"


def is_story_item(kwdict: Dict[str, Any]) -> bool:
    return kwdict.get("type") in ("story", "highlight")


def media_id_for(kwdict: Dict[str, Any], section: str = "") -> str:
    """Stable media id of one file, following the rules in engines/common.py."""
    if section == AVATAR:
        return AVATAR_MEDIA_ID
    if is_story_item(kwdict):
        # gallery-dl appends "p" to the id of a video's thumbnail.
        return str(kwdict["media_id"]).partition("_")[0].rstrip("p")
    shortcode = str(kwdict["post_shortcode"])
    number = kwdict.get("num") or 1
    if kwdict.get("sidecar_media_id") or (kwdict.get("count") or 1) > 1 or number > 1:
        return f"{shortcode}_{number}"
    return shortcode


def file_kind(url: str, kwdict: Dict[str, Any]) -> str:
    if kwdict.get("audio_url"):
        return KIND_AUDIO
    if kwdict.get("video_url"):
        return KIND_VIDEO if url == kwdict["video_url"] else KIND_THUMBNAIL
    return KIND_PHOTO


# -- errors ------------------------------------------------------------------

_URL = re.compile(r"https?://\S+")
_HTTP_STATUS = re.compile(r"'(\d{3}) ")


def _without_urls(text: str) -> str:
    """URLs hold long digit runs that would match status codes such as 429."""
    return _URL.sub("<url>", text)


def _type_names(exc: BaseException) -> set:
    return {cls.__name__ for cls in type(exc).__mro__}


def _json_error_code(body: str, login_code: str) -> Optional[str]:
    """Code for the JSON body Instagram sends with a 4xx. It is more precise than the status:
    a 401 can mean "log in" but also "wait a few minutes"."""
    lower = body[:4000].lower().lstrip()
    if not lower.startswith("{"):
        return None
    if "checkpoint" in lower or "challenge_required" in lower:
        return common.CHECKPOINT
    if "wait a few minutes" in lower or "feedback_required" in lower:
        return common.RATE_LIMITED
    if "login_required" in lower or "user_has_logged_out" in lower:
        return login_code
    return None


def map_error(exc: BaseException, logged_in: bool) -> common.EngineError:
    """Turn anything raised while talking to Instagram into an EngineError.

    gallery-dl exceptions are matched by class name because the package is imported lazily.
    """
    if isinstance(exc, common.EngineError):
        return exc
    names = _type_names(exc)
    login_code = common.LOGIN_EXPIRED if logged_in else common.LOGIN_REQUIRED
    message = str(exc)
    detail = f"{type(exc).__name__}: {message}"

    def error(code: str) -> common.EngineError:
        return common.EngineError(code, detail)

    if "HttpError" in names:
        response = getattr(exc, "response", None)
        status = getattr(exc, "status", 0) or 0
        code = _json_error_code(getattr(response, "text", "") or "", login_code)
        if code:
            return error(code)
        if status == 429:
            return error(common.RATE_LIMITED)
        if status in (401, 403):
            return error(login_code)
        if status in (404, 410):
            return error(common.NOT_FOUND)
        if status == 0 or status >= 500:
            return error(common.NETWORK)
        return error(common.classify_text(_without_urls(message), logged_in))
    if names & {"AuthenticationError", "AuthorizationError"}:
        return error(login_code)
    if "NotFoundError" in names:
        # Without a login Instagram answers with a login wall, which looks like a missing page.
        return error(common.NOT_FOUND if logged_in else common.LOGIN_REQUIRED)
    if "RequestException" in names:
        return error(common.NETWORK)
    if "InputError" in names:
        return error(common.UNKNOWN)
    if isinstance(exc, OSError):
        return common.classify_exception(exc, logged_in)
    if isinstance(exc, (LookupError, TypeError, AttributeError)):
        # An unexpected response shape; the text is a field name and says nothing about the cause.
        return error(common.UNKNOWN if logged_in else common.LOGIN_REQUIRED)

    lower = _without_urls(message).lower()
    if "redirect to challenge" in lower:
        return error(common.CHECKPOINT)
    if "redirect to login" in lower or "redirect to home" in lower or "log in" in lower:
        return error(login_code)
    code = common.classify_text(lower, logged_in)
    if code == common.UNKNOWN and not logged_in:
        code = common.LOGIN_REQUIRED
    return error(code)


def classify_download_failure(messages: Iterable[str]) -> str:
    """Code for one file that could not be fetched, from the downloader's log messages.

    Files come from a CDN with signed URLs, so a 401 or 403 there says nothing about the login.
    """
    # "Failed to download <name>" adds nothing but digits from the file name.
    text = _without_urls("\n".join(m for m in messages if not m.startswith("Failed to download")))
    statuses = _HTTP_STATUS.findall(text)
    if statuses:
        status = int(statuses[-1])
        if status == 429:
            return common.RATE_LIMITED
        if status in (404, 410):
            return common.NOT_FOUND
        if status >= 500:
            return common.NETWORK
        return common.UNKNOWN
    if "PermissionError" in text:
        return common.FOLDER_UNAVAILABLE
    if "file size mismatch" in text or "No data received" in text:
        return common.NETWORK
    code = common.classify_text(text, True)
    return code if code in (common.NETWORK, common.STORAGE_FULL) else common.UNKNOWN


# -- gallery-dl plumbing -----------------------------------------------------

_LOGGERS = ("instagram", "download", "downloader", "downloader.http", "cache", "config", "formatter",
            "postprocessor", "cookies")


class _LogCapture(logging.Handler):
    """Keeps gallery-dl's warnings and errors, which are often the only trace of a failure."""

    def __init__(self) -> None:
        super().__init__(logging.WARNING)
        self.messages: collections.deque = collections.deque(maxlen=50)
        self.private = False
        self._saved: List[Tuple[logging.Logger, int, bool]] = []

    def emit(self, record: logging.LogRecord) -> None:
        try:
            message = record.getMessage()
        except Exception:
            return
        if "posts are private" in message:
            self.private = True
        self.messages.append(message)

    def __enter__(self) -> "_LogCapture":
        for name in _LOGGERS:
            logger = logging.getLogger(name)
            self._saved.append((logger, logger.level, logger.propagate))
            logger.addHandler(self)
            # Never below WARNING: debug messages contain request tokens.
            logger.setLevel(logging.WARNING)
            logger.propagate = False
        return self

    def __exit__(self, *_exc: Any) -> None:
        for logger, level, propagate in self._saved:
            logger.removeHandler(self)
            logger.setLevel(level)
            logger.propagate = propagate
        self._saved.clear()


def user_agent_option(value: Optional[str]) -> Optional[str]:
    """The user agent to configure, or None to keep the one gallery-dl's Instagram support uses."""
    value = (value or "").strip()
    # gallery-dl reads "browser", "auto", "@..." and "+..." as instructions; "browser" opens one.
    return value if "/" in value and value[0] not in "@+" else None


def config_values(request: Dict[str, Any], include: List[str]) -> List[Tuple[Tuple[str, ...], str, Any]]:
    """Every gallery-dl option for one job as (path, key, value)."""
    options = request.get("options") or {}
    attempts = max(1, int(options.get("max_attempts") or 1))
    instagram = ("extractor", "instagram")
    values: List[Tuple[Tuple[str, ...], str, Any]] = [
        (("output",), "mode", "null"),
        (("extractor",), "input", False),
        (("extractor",), "directory", []),
        (("extractor",), "path-restrict", "windows"),
        # gallery-dl counts retries after the first attempt.
        (("extractor",), "retries", attempts - 1),
        (("extractor",), "timeout", max(5, int(options.get("timeout_seconds") or 60))),
        # 0 makes the downloader report a 429 at once; it would otherwise sleep a minute
        # with no way to cancel.
        (("downloader",), "sleep-429", 0),
        # The downloader pauses with a plain time.sleep(), longer after each try. Keep that short,
        # since it cannot be cancelled.
        (("downloader",), "sleep-retries", 1),
        # Calls the progress hook for every chunk, which is where a running file is cancelled.
        (("downloader",), "progress", 0.0),
        (instagram, "cookies", common.cookie_dict(request.get("session"))),
        # Users would otherwise be cached on disk for good, including whether they are private.
        (instagram, "user-cache", "memory"),
        # "merged" picks the ready-made MP4. The default is DASH, which needs yt-dlp and ffmpeg.
        (instagram, "videos", "merged" if options.get("videos", True) else False),
        (instagram, "previews",
         ["video"] if options.get("videos", True) and options.get("video_thumbnails") else False),
        (instagram, "filename", filename_format(options.get("file_template") or "")),
        (instagram + (AVATAR,), "filename", "{username}_profile_pic.{extension}"),
        (instagram, "include", include),
    ]
    user_agent = user_agent_option(options.get("user_agent"))
    if user_agent:
        values.append((instagram, "user-agent", user_agent))
    return values


@contextlib.contextmanager
def _gallery_dl(values: List[Tuple[Tuple[str, ...], str, Any]]) -> Iterator[_LogCapture]:
    """gallery-dl configured for one use. The caller must hold _SLOT."""
    from gallery_dl import config, output
    from gallery_dl.extractor import common as extractor_common

    # The downloader ends progress lines on stderr even when output is off.
    output.stderr_write = output.stdout_write = lambda _text: None
    config.clear()
    # Holds profile pages with request tokens that belong to one login.
    extractor_common.CACHE_MEMORY.clear()
    for path, key, value in values:
        config.set(path, key, value)
    try:
        with _LogCapture() as log:
            yield log
    finally:
        config.clear()
        extractor_common.CACHE_MEMORY.clear()


def _guard_extractor(extr: Any, check: Callable[[], None]) -> None:
    """Make an extractor's requests and pauses cancellable and keep its HTTP errors intact."""
    from gallery_dl import exception

    original_request = extr.request

    def checked() -> None:
        try:
            check()
        except common.Cancelled as exc:
            raise _Abort(exc) from None

    def request(url: str, *args: Any, **kwargs: Any) -> Any:
        checked()
        try:
            return original_request(url, *args, **kwargs)
        except exception.HttpError as exc:
            # The user lookup turns any Exception into "user not found".
            raise _Abort(exc) from exc

    def sleep(seconds: float, _reason: str = "") -> None:
        end = time.monotonic() + seconds
        while True:
            checked()
            remaining = end - time.monotonic()
            if remaining <= 0:
                return
            time.sleep(min(_SLEEP_STEP_SECONDS, remaining))

    def wait(*_args: Any, reason: str = "rate limit", **_kwargs: Any) -> None:
        # Only used for HTTP 429. More requests would extend the block, so tell the user now.
        raise _Abort(common.EngineError(common.RATE_LIMITED, str(reason)))

    extr.request = request
    extr.sleep = sleep
    extr.wait = wait


class _Item:
    """State of the post or story item being downloaded."""

    def __init__(self, key: str) -> None:
        self.key = key
        self.saved = False
        self.failed = False
        self.known = False


class _Download:
    """State of one job, shared by the gallery-dl jobs of all profile sections."""

    def __init__(self, request: Dict[str, Any], job: common.Job, include: List[str], log: _LogCapture) -> None:
        self.request = request
        self.target = request["target"]
        self.job = job
        self.log = log
        self.include = include
        options = request.get("options") or {}
        choices = request.get("choices") or {}
        self.logged_in = common.is_logged_in(request.get("session"))
        self.known = frozenset(request.get("known_ids") or ())
        self.limit: Optional[int] = choices.get("limit") or None
        self.since = common.since_datetime(choices) if self.target["type"] in ("profile", "hashtag") else None
        self.stop_at_saved = bool(options.get("stop_at_saved")) and self.target["type"] == "profile"
        self.kinds = {kind for kind, enabled in (
            (KIND_PHOTO, options.get("photos", True)),
            (KIND_VIDEO, options.get("videos", True)),
            (KIND_THUMBNAIL, options.get("videos", True) and options.get("video_thumbnails")),
        ) if enabled}

        self.section = ""
        self.started = False
        self.found_content = False
        self.first_section_error: Optional[common.EngineError] = None
        #: Files handled in this run: a reel is listed under both posts and reels.
        self.handled: set = set()
        #: Media that could not be fetched; their covers are left out too.
        self.failed_ids: set = set()
        self._name_owners: Dict[Any, str] = {}
        self._item: Optional[_Item] = None
        self._taken = 0
        self._stop = False
        self._known_in_a_row = 0
        self._lookups_failed = 0

    # -- progress ---------------------------------------------------------

    def check(self) -> None:
        if self.job.cancelled:
            raise _Abort(common.Cancelled())

    def enter_section(self, section: str) -> None:
        self.section = section
        self._taken = 0
        self._stop = False
        self._known_in_a_row = 0
        if self.started:
            self._report_section()

    def _report_section(self) -> None:
        self.job.set_section(self.section if self.section in self.include and self.section != AVATAR else "")

    def owner(self, kwdict: Optional[Dict[str, Any]] = None) -> Optional[str]:
        # The author of a tagged or shared post can be someone else, so the target's name wins.
        return self.target.get("username") or (kwdict or {}).get("username") or self.target.get("owner")

    def start(self, kwdict: Optional[Dict[str, Any]] = None) -> None:
        if self.started:
            return
        self.started = True
        kwdict = kwdict or {}
        if self.target["type"] == "hashtag":
            owner, title = None, "#" + self.target["tag"]
        else:
            owner, title = self.owner(kwdict), kwdict.get("highlight_title")
        self.job.started(self.target["type"], owner, title, self._total(kwdict))
        self._report_section()

    def _total(self, kwdict: Dict[str, Any]) -> Optional[int]:
        kind = self.target["type"]
        if kind in ("post", "reel") or (kind == "story" and self.target.get("storyId")):
            return 1
        if kind in ("story", "highlight"):
            count = kwdict.get("count")
            return count if isinstance(count, int) and count > 0 else None
        if [s for s in self.include if s != AVATAR] != ["posts"] or self.since or self.stop_at_saved:
            return None
        count = (kwdict.get("user") or {}).get("media_count")
        if not isinstance(count, int) or count <= 0:
            return None
        return (min(count, self.limit) if self.limit else count) + (AVATAR in self.include)

    # -- items ------------------------------------------------------------

    def begin_item(self, key: str) -> None:
        if self._item is None or self._item.key != key:
            self.finish_item()
            self._item = _Item(key)

    def finish_item(self) -> None:
        """Count the current item once, however many files it has."""
        item, self._item = self._item, None
        if item is None:
            return
        if item.saved:
            self._known_in_a_row = 0
            self.job.item_saved()
        elif not item.failed:
            self.job.item_skipped()

    def abandon_item(self) -> None:
        """Count the current item after an error, if any of it was saved."""
        if self._item is not None and self._item.saved:
            self.finish_item()
        self._item = None

    def name_taken(self, kwdict: Dict[str, Any], media_id: str) -> bool:
        """True when another post of this job was made in the same second."""
        story = is_story_item(kwdict)
        item = media_id if story else str(kwdict.get("post_shortcode") or media_id)
        return self._name_owners.setdefault((story, str(kwdict.get("date"))), item) != item

    def file_saved(self, path: str, media_id: str, cover: bool = False) -> None:
        if cover:
            self.job.side_file_saved(path, media_id)
            return
        if self._item is not None:
            self._item.saved = True
        self.job.file_saved(path, media_id)

    def file_failed(self, media_id: str) -> None:
        if self._item is not None:
            self._item.failed = True
        self.failed_ids.add(media_id)
        messages = list(self.log.messages)
        self.job.item_failed(media_id, classify_download_failure(messages), "\n".join(messages[-3:]))

    def found_known(self, pinned: Optional[bool]) -> None:
        """An item from an earlier run turned up. `pinned` is None when that cannot be told."""
        if not self.stop_at_saved or self.section not in LIMITED_SECTIONS or pinned:
            return
        if self._item is not None:
            # Each file of a carousel is known, but it is still one post.
            if self._item.known:
                return
            self._item.known = True
        self._known_in_a_row += 1
        if pinned is False or self._known_in_a_row > MAX_PINNED:
            self._stop = True

    def wants(self, kind: str, kwdict: Dict[str, Any]) -> bool:
        if self.section == AVATAR:
            return True
        if kind not in self.kinds:
            return False
        # Posts were checked in select(); the items of one story reel each have their own date.
        date = kwdict.get("date")
        return not (self.since and is_story_item(kwdict) and date and date < self.since)

    # -- choosing posts ---------------------------------------------------

    def _section_done(self) -> bool:
        limited = self.limit is not None and self.section in LIMITED_SECTIONS
        return self._stop or (limited and self._taken >= self.limit)

    def select(self, extr: Any) -> Iterator[Dict[str, Any]]:
        """Replaces extr.posts(): applies the date, the limit and stop-at-saved.

        Returning as soon as a section is done matters: asking for one more post can cost a
        request and the pause of several seconds before it.
        """
        if self.section in ("reels", "tagged"):
            self._skip_known_details(extr)
        old_in_a_row = 0
        tolerance = MAX_PINNED if self.section in CHRONOLOGICAL_SECTIONS else UNORDERED_TOLERANCE
        for post in type(extr).posts(extr):
            self.check()
            if "items" in post:
                _fill_story_time(post)
            elif self.since and _is_older(post, self.since):
                old_in_a_row += 1
                if old_in_a_row > tolerance:
                    return
                continue
            else:
                old_in_a_row = 0
            self._taken += 1
            yield post
            self.finish_item()
            if self._section_done():
                return

    def _skip_known_details(self, extr: Any) -> None:
        """Reels and some tagged posts are looked up one by one, with a pause before each.
        Skip that for the ones already saved, now or in an earlier run."""
        from gallery_dl import exception

        original_media = getattr(extr.api, "media", None)
        if original_media is None:
            return

        def media(shortcode: str) -> Iterable[Dict[str, Any]]:
            from_earlier_run = shortcode in self.known
            if not from_earlier_run and (shortcode, False) not in self.handled:
                return self._look_up_post(original_media, shortcode)
            self.check()
            self.found_content = True
            self.start()
            self._taken += 1
            self.begin_item(shortcode)
            self.finish_item()
            if from_earlier_run:
                self.found_known(None)
            if self._section_done():
                raise exception.StopExtraction()
            return ()

        extr.api.media = media

    def _look_up_post(self, original_media: Callable[[str], Iterable[Dict[str, Any]]],
                      shortcode: str) -> Iterable[Dict[str, Any]]:
        """Details of one listed post. A post that cannot be shown must not end the listing."""
        try:
            posts = list(original_media(shortcode))
            error = None if posts else common.EngineError(common.NOT_FOUND, "Instagram returned no media")
        except (_Abort, Exception) as exc:
            error = self.error_for(exc)
            posts = []
        if error is None:
            self._lookups_failed = 0
            return posts
        self._lookups_failed += 1
        broken = not isinstance(error, common.EngineError) \
            or (error.code in _JOB_ENDING_CODES and error.code != common.NOT_FOUND)
        if broken or self._lookups_failed >= _MAX_FAILED_LOOKUPS:
            raise _Abort(error)
        self.found_content = True
        self.start()
        self._taken += 1
        self.job.item_failed(shortcode, error.code, error.detail, fatal=False)
        return ()

    # -- errors -----------------------------------------------------------

    def error_for(self, exc: BaseException) -> BaseException:
        while isinstance(exc, _Abort):
            exc = exc.cause
        if isinstance(exc, common.Cancelled):
            return exc
        error = map_error(exc, self.logged_in)
        if error.code in (common.UNKNOWN, common.NOT_FOUND) and self.log.private:
            return common.EngineError(common.PRIVATE, error.detail)
        if error.code == common.UNKNOWN and self.target["type"] in ("post", "reel") \
                and isinstance(exc, (LookupError, TypeError)):
            # Instagram answers a lookup of a deleted post with an empty result.
            return common.EngineError(common.NOT_FOUND, error.detail)
        return error

    def section_failed(self, exc: BaseException) -> None:
        """End the job, or only this section when the others can still work."""
        self.abandon_item()
        error = self.error_for(exc)
        if not isinstance(error, common.EngineError) or error.code in _JOB_ENDING_CODES or len(self.include) < 2:
            raise _Abort(error) from exc
        self.first_section_error = self.first_section_error or error
        name = AVATAR_MEDIA_ID if self.section == AVATAR else self.section
        self.job.item_failed(name, error.code, error.detail)

    def raise_if_nothing_found(self) -> None:
        if self.first_section_error and not (self.job.saved or self.job.skipped):
            raise self.first_section_error
        if self.found_content:
            return
        kind = self.target["type"]
        if self.log.private and self.include != [AVATAR]:
            raise common.EngineError(common.PRIVATE, "The account is private")
        if kind in ("post", "reel", "highlight") or (kind == "story" and self.target.get("storyId")):
            raise common.EngineError(common.NOT_FOUND, "Instagram returned no media")


def _is_older(post: Dict[str, Any], since: datetime.datetime) -> bool:
    timestamp = post.get("taken_at") or post.get("created_at")
    if not timestamp:
        return False
    return int(timestamp) < since.replace(tzinfo=datetime.timezone.utc).timestamp()


def _fill_story_time(reel: Dict[str, Any]) -> None:
    """gallery-dl adds a day to "seen", which is null for a reel nobody viewed."""
    if reel.get("seen") is None:
        items = reel.get("items") or ({},)
        reel["seen"] = reel.get("latest_reel_media") or items[0].get("taken_at") or 0


def _job_class(download: _Download) -> type:
    """DownloadJob bound to `download`. gallery-dl creates one instance per profile section
    itself, as self.__class__(extractor, parent), so the state cannot be a constructor argument."""
    from gallery_dl import config, exception, job as gdl_job
    from gallery_dl.extractor import instagram

    class Output:
        """Receives the downloader's progress instead of a terminal."""

        def __init__(self, owner: "AppJob") -> None:
            self.owner = owner

        def start(self, path: str) -> None:
            pass

        def skip(self, path: str) -> None:
            pass

        def success(self, path: str) -> None:
            self.owner.saved_path = path

        def progress(self, _total: Any, _done: int, _per_second: int) -> None:
            download.check()

    class AppJob(gdl_job.DownloadJob):

        def __init__(self, extr: Any, parent: Any = None) -> None:
            gdl_job.DownloadJob.__init__(self, extr, parent)
            self.out = Output(self)
            self.saved_path: Optional[str] = None
            self.already_exists = False
            self.is_profile = isinstance(self.extractor, instagram.InstagramUserExtractor)
            if not self.is_profile:
                _guard_extractor(self.extractor, download.job.check_cancelled)
                self.extractor.posts = lambda: download.select(self.extractor)

        def dispatch(self, messages: Any) -> Any:
            if self.is_profile:
                return gdl_job.DownloadJob.dispatch(self, messages)
            download.enter_section(self.extractor.subcategory)
            try:
                result = gdl_job.DownloadJob.dispatch(self, messages)
            except exception.StopExtraction:
                download.finish_item()
                raise
            except (_Abort, Exception) as exc:
                download.section_failed(exc)
                return True
            download.finish_item()
            return result

        def handle_directory(self, kwdict: Dict[str, Any]) -> None:
            download.check()
            if download.section != AVATAR:
                download.found_content = True
            if self.pathfmt is None:
                # Read once, when the superclass creates the path formatter below.
                folder = common.target_folder(download.request, download.owner(kwdict))
                config.set(("extractor",), "base-directory", folder)
            gdl_job.DownloadJob.handle_directory(self, kwdict)
            download.start(kwdict)
            if not is_story_item(kwdict):
                download.begin_item(str(kwdict["post_shortcode"]))

        def handle_url(self, url: str, kwdict: Dict[str, Any]) -> None:
            download.check()
            kind = file_kind(url, kwdict)
            media_id = media_id_for(kwdict, download.section)
            if is_story_item(kwdict):
                download.begin_item(media_id)
            if not download.wants(kind, kwdict):
                return
            if media_id in download.known:
                download.found_known(bool(kwdict.get("pinned")) if download.section == "posts" else None)
                return
            cover = kind == KIND_THUMBNAIL
            handled = (media_id, cover)
            if handled in download.handled or (cover and media_id in download.failed_ids):
                return
            kwdict["app_name_taken"] = download.section != AVATAR and download.name_taken(kwdict, media_id)

            self.saved_path = None
            self.already_exists = False
            download.log.messages.clear()
            try:
                gdl_job.DownloadJob.handle_url(self, url, kwdict)
            except BaseException:
                self.remove_partial_file()
                raise
            if self.saved_path and os.path.exists(self.saved_path):
                download.handled.add(handled)
                download.file_saved(self.saved_path, media_id, cover)
            elif self.already_exists:
                download.handled.add(handled)
            else:
                self.remove_partial_file()
                download.file_failed(media_id)

        def handle_skip(self) -> None:
            self.already_exists = True

        def remove_partial_file(self) -> None:
            path = self.pathfmt.temppath if self.pathfmt else ""
            if path.endswith(".part"):
                with contextlib.suppress(OSError):
                    os.unlink(path)

    return AppJob


def _extractor_for(target: Dict[str, Any]) -> Any:
    """Built from the class directly: gallery_dl.extractor.find() would import modules for
    hundreds of other sites first."""
    from gallery_dl.extractor import instagram

    cls = {
        "profile": instagram.InstagramUserExtractor,
        "post": instagram.InstagramPostExtractor,
        "reel": instagram.InstagramPostExtractor,
        "story": instagram.InstagramStoriesExtractor,
        "highlight": instagram.InstagramStoriesExtractor,
        "hashtag": instagram.InstagramTagExtractor,
    }.get(target["type"])
    extr = cls.from_url(target_url(target)) if cls else None
    if extr is None:
        raise common.EngineError(common.UNSUPPORTED, f"gallery-dl does not accept {target_url(target)}")
    return extr


# -- protocol ----------------------------------------------------------------

def run(request: Dict[str, Any], job: common.Job) -> None:
    job.check_cancelled()
    target = request["target"]
    options = request.get("options") or {}
    if target["type"] == "link":
        target = follow_link(target["url"], request.get("session"), options.get("user_agent") or "",
                             job.check_cancelled)
        request = {**request, "target": target}

    include = include_for(target, request.get("choices") or {}, options)
    if target["type"] == "profile" and not include:
        job.started("profile", target["username"], total=0)
        job.finished()
        return

    _RUN_WAITING.set()
    try:
        while not _SLOT.acquire(timeout=_SLEEP_STEP_SECONDS):
            job.check_cancelled()
    finally:
        _RUN_WAITING.clear()
    try:
        with _gallery_dl(config_values(request, include)) as log:
            download = _Download(request, job, include, log)
            try:
                _job_class(download)(_extractor_for(target)).run()
            except (_Abort, Exception) as exc:
                raise download.error_for(exc) from exc
            download.raise_if_nothing_found()
            download.start()
    finally:
        _SLOT.release()
    job.finished()


def resolve(target: Dict[str, Any], session: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    try:
        return _resolve(target, session)
    except (_Abort, Exception):
        return None


def _resolve(target: Dict[str, Any], session: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    if target["type"] == "link":
        found = follow_link(target["url"], session)
        return {
            "type": found["type"],
            "owner": found.get("username") or found.get("owner"),
            "resolved_url": target_url(found),
        }
    if target["type"] == "hashtag":
        return {"type": "hashtag", "title": "#" + target["tag"]}

    # A running download owns gallery-dl for its whole duration; a preview is not worth the wait.
    if not _SLOT.acquire(blocking=False):
        return None
    try:
        options = {"max_attempts": 1, "timeout_seconds": _RESOLVE_TIMEOUT_SECONDS}
        with _gallery_dl(config_values({"options": options, "session": session}, [])):
            return _look_up(target, session)
    finally:
        _SLOT.release()


def _give_way_to_download() -> None:
    if _RUN_WAITING.is_set():
        raise common.Cancelled()


def _look_up(target: Dict[str, Any], session: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    from gallery_dl.extractor import instagram

    kind = target["type"]
    if kind in ("profile", "story"):
        extr = instagram.InstagramInfoExtractor.from_url(f"{ROOT}/{target['username']}/info/")
    else:
        extr = _extractor_for(target)
    if extr is None:
        return None
    _guard_extractor(extr, _give_way_to_download)
    extr.initialize()
    extr.login()

    if kind in ("profile", "story"):
        user = extr.api.user(target["username"], check_private=False)
        return user_preview(kind, user)
    if kind == "highlight":
        reel = next(iter(extr.api.reels_media((f"highlight:{target['highlightId']}",))), None)
        return {
            **user_preview(kind, reel.get("user") or {}),
            "title": reel.get("title"),
            "item_count": len(reel.get("items") or ()) or None,
        } if reel else None
    media = extr.api.media if common.is_logged_in(session) else extr.api.media_legacy
    post = next(iter(media(target["shortcode"])), None)
    return post_preview(kind, post) if post else None


def user_preview(kind: str, user: Dict[str, Any]) -> Dict[str, Any]:
    """TargetPreview fields from an Instagram user object."""
    friendship = user.get("friendship_status") or {}
    picture = (user.get("hd_profile_pic_url_info") or {}).get("url") or user.get("profile_pic_url")
    preview = {
        "type": kind,
        "owner": user.get("username"),
        "title": user.get("full_name") or None,
        "avatar_url": picture,
        "is_private": bool(user.get("is_private")),
        "followed_by_viewer": bool(friendship.get("following") or user.get("followed_by_viewer")),
    }
    count = user.get("media_count")
    if kind == "profile" and isinstance(count, int):
        preview["item_count"] = count
    return preview


def post_preview(kind: str, post: Dict[str, Any]) -> Dict[str, Any]:
    """TargetPreview fields from an Instagram post object."""
    caption = ((post.get("caption") or {}).get("text") or "").strip()
    return {
        **user_preview(kind, post.get("user") or {}),
        "title": caption.splitlines()[0][:120] if caption else None,
        "item_count": len(post.get("carousel_media") or ()) or 1,
    }


def version() -> str:
    from gallery_dl.version import __version__
    return __version__


def self_check() -> None:
    """Touch everything this adapter uses from the package, so that an incompatible update is found
    before a download needs it. Raises when something is missing."""
    from gallery_dl import config, exception, job, output
    from gallery_dl.extractor import common as extractor_common, instagram

    for owner, names in (
        (config, ("clear", "set")),
        (exception, ("StopExtraction", "HttpError")),
        (output, ("stderr_write", "stdout_write")),
        (extractor_common, ("CACHE_MEMORY",)),
        (extractor_common.Extractor, ("request", "sleep", "wait", "initialize")),
        (job.DownloadJob, ("dispatch", "handle_directory", "handle_url", "handle_skip", "run")),
        (instagram, ("InstagramUserExtractor", "InstagramPostExtractor", "InstagramStoriesExtractor",
                     "InstagramTagExtractor", "InstagramInfoExtractor")),
        (instagram.InstagramPostExtractor, ("posts", "login")),
    ):
        for name in names:
            getattr(owner, name)
    for target in ({"type": "profile", "username": "a"}, {"type": "post", "shortcode": "ABCDE12345"},
                   {"type": "hashtag", "tag": "a"}):
        _extractor_for(target)
