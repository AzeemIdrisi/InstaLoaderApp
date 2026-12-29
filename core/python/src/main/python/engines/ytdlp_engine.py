"""yt-dlp adapter: videos from posts, reels, stories and share links.

yt-dlp is asked only to extract (`process=False`); this module then walks the posts and hands them
back one at a time for downloading. That keeps one bad entry from ending the job, allows a stable
media id per carousel item, and means yt-dlp never resolves a link to a target we do not support.

There is no ffmpeg on the device, so only single-file formats are requested and every feature that
would start a process (merging, fixups, thumbnail conversion) is off.

yt_dlp is imported lazily so that the pure helpers can be tested without it.
"""

from __future__ import annotations

import collections
import contextlib
import json
import os
import re
import shutil
import tempfile
import urllib.parse
from typing import Any, Dict, Iterator, List, NamedTuple, Optional, Set, Tuple

from engines import common

NO_VIDEO = "No video in this post"
NO_VIDEO_STORY = "No video in this story, or it is no longer available"
VIDEOS_ONLY = "yt-dlp downloads videos only"

SUPPORTED_TARGETS = frozenset({"post", "reel", "story", "link"})
#: What a link may resolve to. "link" itself means "still a share link; follow it".
_DOWNLOADABLE_KINDS = frozenset({"post", "reel", "story", "link"})

#: An mp4 with sound and picture in one file, else any such file. Never "a+b": that needs ffmpeg.
#: For silent videos yt-dlp's "b" selector itself falls back to the video-only file.
FORMAT = "b[ext=mp4]/b"

_MAX_REDIRECTS = 5
_RESOLVE_TIMEOUT_SECONDS = 10
_TITLE_LENGTH = 80
_UNFINISHED_SUFFIXES = (".part", ".ytdl", ".temp", ".tmp")
_SHORTCODE_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"


# -- Instagram URLs ----------------------------------------------------------

class InstagramUrl(NamedTuple):
    #: A target type, "login", "checkpoint", or None when it is not a known Instagram page.
    kind: Optional[str]
    #: The URL without tracking parameters when the kind is known, else unchanged.
    url: str
    owner: Optional[str] = None


def parse_instagram_url(url: str) -> InstagramUrl:
    """Say what an Instagram URL points at, so redirects can be checked before following them."""
    parts = urllib.parse.urlsplit(url)
    host = (parts.hostname or "").lower()
    if host != "instagram.com" and not host.endswith(".instagram.com"):
        return InstagramUrl(None, url)
    segments = [s for s in parts.path.split("/") if s]
    # Instagram sends logged-out visitors to the login form or to the bare front page.
    if not segments or segments[:2] == ["accounts", "login"]:
        return InstagramUrl("login", url)

    first = segments[0].lower()
    second = segments[1] if len(segments) > 1 else None
    third = segments[2] if len(segments) > 2 else None
    media_paths = {"p": "post", "reel": "reel", "reels": "reel", "tv": "reel"}

    if first in media_paths and second:
        return _media_url(media_paths[first], second)
    if first == "stories" and second:
        if second.lower() == "highlights":
            return InstagramUrl("highlight", url)
        story_id = f"{third}/" if third and third.isdigit() else ""
        return InstagramUrl("story", f"https://www.instagram.com/stories/{second}/{story_id}", second)
    if first == "explore" and second == "tags":
        return InstagramUrl("hashtag", url)
    if first == "share":
        return InstagramUrl("link", url)
    if first in ("challenge", "checkpoint"):
        return InstagramUrl("checkpoint", url)
    if first in ("accounts", "explore", "stories", "direct", "about", "legal", *media_paths):
        return InstagramUrl(None, url)
    if second and third and second.lower() in media_paths:
        return _media_url(media_paths[second.lower()], third, first)
    return InstagramUrl("profile", url, first)


def _media_url(kind: str, shortcode: str, owner: Optional[str] = None) -> InstagramUrl:
    path = "p" if kind == "post" else "reel"
    return InstagramUrl(kind, f"https://www.instagram.com/{path}/{shortcode}/", owner)


def target_url(target: Dict[str, Any]) -> str:
    kind = target["type"]
    if kind == "post":
        return f"https://www.instagram.com/p/{target['shortcode']}/"
    if kind == "reel":
        return f"https://www.instagram.com/reel/{target['shortcode']}/"
    if kind == "story":
        story_id = target.get("storyId")
        return f"https://www.instagram.com/stories/{target['username']}/" + (f"{story_id}/" if story_id else "")
    if kind == "link":
        return target["url"]
    raise _unsupported(kind)


def _unsupported(kind: str) -> common.EngineError:
    return common.EngineError(common.UNSUPPORTED, f"yt-dlp cannot download this kind of link: {kind}")


# -- file names --------------------------------------------------------------

_TOKEN = re.compile(r"\{([a-z_]+)(?::([^{}]*))?\}")
_OWNER_FIELD = "%(channel,uploader,uploader_id|unknown)s"
_DATE_FIELD = "%(upload_date>%Y-%m-%d|unknown-date)s_%(timestamp>%H-%M-%S|00-00-00)s"
_FIELDS = {
    "shortcode": "%(id)s",
    "mediaid": "%(id)s",
    "owner_username": _OWNER_FIELD,
    "profile": _OWNER_FIELD,
    "target": _OWNER_FIELD,
    "owner_id": "%(uploader_id|unknown)s",
}


def _escape_literal(text: str) -> str:
    """Text yt-dlp must copy as is: it expands both %(fields)s and $VARIABLES in templates.

    "$" has no escape there (os.path.expandvars), so an always-empty field separates it from the
    text that would otherwise be read as a variable name.
    """
    return text.replace("%", "%%").replace("$", "$%(no_value|)s")


def _token_field(name: str, spec: Optional[str]) -> str:
    if name in ("date", "date_utc"):
        if not spec:
            return _DATE_FIELD
        # Characters outside this set end or split a yt-dlp date format.
        safe = re.sub(r"[^%A-Za-z0-9_\-. ]", "-", spec)
        return f"%(timestamp>{safe}|unknown-date)s"
    return _FIELDS.get(name, "")


def translate_template(file_template: str) -> str:
    """Turn the app's file name template into a yt-dlp one (without a directory).

    The id is always part of the name: two videos posted in the same second, or two items of one
    carousel, would otherwise overwrite each other.
    """
    parts: List[str] = []
    position = 0
    has_id = False
    for match in _TOKEN.finditer(file_template or ""):
        parts.append(_escape_literal(file_template[position:match.start()]))
        field = _token_field(match.group(1), match.group(2))
        has_id = has_id or field == "%(id)s"
        parts.append(field)
        position = match.end()
    parts.append(_escape_literal((file_template or "")[position:]))
    body = re.sub(r"[/\\]", "_", "".join(parts)).strip(" .")
    if not has_id:
        body = f"{body}_%(id)s" if body else "%(id)s"
    return body + ".%(ext)s"


def output_template(folder: str, file_template: str) -> str:
    return os.path.join(_escape_literal(folder), translate_template(file_template))


# -- items -------------------------------------------------------------------

class Item(NamedTuple):
    media_id: str
    info: Dict[str, Any]

    @property
    def has_video(self) -> bool:
        return bool(self.info.get("formats") or self.info.get("url"))


def story_item_id(entry_id: str) -> str:
    """yt-dlp gives story items a shortcode; the app identifies them by their numeric id."""
    value = 0
    for char in entry_id:
        digit = _SHORTCODE_ALPHABET.find(char)
        if digit < 0:
            return entry_id
        value = value * 64 + digit
    return str(value)


def plan_items(kind: str, result: Dict[str, Any]) -> List[Item]:
    """The media in an extraction result with the ids the app stores.

    yt-dlp gives every item of a carousel the id of the post, and includes the photos as entries
    without formats, so the position in the list is the position in the post.
    """
    is_playlist = result.get("_type") == "playlist"
    entries = [e for e in (result.get("entries") or []) if e] if is_playlist else [result]
    if kind == "story":
        return [Item(story_item_id(str(e.get("id") or "")), e) for e in entries]
    if not is_playlist:
        return [Item(str(result.get("id") or ""), result)]
    return [Item(f"{result.get('id')}_{n}", e) for n, e in enumerate(entries, start=1)]


def newest(items: List[Item], limit: Optional[int]) -> List[Item]:
    ordered = sorted(items, key=lambda item: item.info.get("timestamp") or 0, reverse=True)
    return ordered if limit is None else ordered[:max(int(limit), 0)]


def is_unwanted(item: Item, known: Set[str], since_epoch_day: Optional[int]) -> bool:
    """True for items already saved or older than the chosen date. Undated items are kept."""
    if item.media_id in known:
        return True
    timestamp = item.info.get("timestamp")
    return since_epoch_day is not None and timestamp is not None and timestamp < int(since_epoch_day) * 86400


def owner_of(result: Dict[str, Any]) -> Optional[str]:
    """Account name. `channel` holds it; `uploader` is the display name and `uploader_id` a number."""
    for info in (result, *((result.get("entries") or [])[:1])):
        if info and info.get("channel"):
            return str(info["channel"])
    return None


def title_of(result: Dict[str, Any]) -> Optional[str]:
    for key in ("description", "title"):
        text = " ".join(str(result.get(key) or "").split())
        if text:
            return text[:_TITLE_LENGTH].rstrip()
    return None


# -- errors ------------------------------------------------------------------

_NO_VIDEO_TEXTS = ("no video formats found", "there is no video in this post")
_UNSUPPORTED_TEXTS = ("unsupported url", "no suitable extractor", "is not a valid url",
                      "requested format is not available")
_LOGIN_TEXTS = ("login required", "login_required", "only available for registered users",
                "empty media response", "cookies are no longer valid", "redirected to the login page",
                "content is unreachable", "for the authentication", "lsd token")
_MISSING_TEXTS = ("isn't available", "isn\u2019t available", "link may be broken", "may have been removed")
_BUG_REPORT = re.compile(r"[\s;,.]*please report this issue on .*", re.IGNORECASE | re.DOTALL)
_MESSAGE_PREFIX = re.compile(r"^\s*(?:ERROR:\s*)?(?:\[[^\]]+\]\s+(?:[^\s:]+:\s+)?)?")
_HTTP_STATUS = re.compile(r"http error (\d{3})")


def _error_chain(exc: BaseException) -> Iterator[BaseException]:
    """The exception and what caused it. yt-dlp keeps causes in `cause` and `exc_info`."""
    queue: List[Any] = [exc]
    seen: Set[int] = set()
    while queue:
        current = queue.pop(0)
        if not isinstance(current, BaseException) or id(current) in seen:
            continue
        seen.add(id(current))
        yield current
        exc_info = getattr(current, "exc_info", None)
        queue += [
            getattr(current, "cause", None),
            exc_info[1] if isinstance(exc_info, tuple) and len(exc_info) == 3 else None,
            current.__cause__,
            current.__context__,
        ]


def _is_a(exc: BaseException, class_name: str) -> bool:
    return any(cls.__name__ == class_name for cls in type(exc).__mro__)


def _api_message(error: BaseException) -> str:
    """Instagram explains a refused API call in a JSON body, which yt-dlp does not put in the error."""
    try:
        body = error.response.read(4096)  # type: ignore[attr-defined]
        text = body.decode("utf-8", "replace").strip()
    except Exception:  # the body may be closed or cut off, and it is only a hint
        return ""
    return text if text.startswith("{") else ""


def classify_error(exc: BaseException, logged_in: bool) -> common.EngineError:
    """Turn a yt-dlp failure into a stable code."""
    if isinstance(exc, common.EngineError):
        return exc
    message = _MESSAGE_PREFIX.sub("", _BUG_REPORT.sub("", str(exc))).strip() or type(exc).__name__
    # URLs, ids and byte counts can contain "404", "429" or "private", so they must not be classified.
    text = re.sub(r"https?://\S+|\d{4,}", " ", message).lower()
    login_code = common.LOGIN_EXPIRED if logged_in else common.LOGIN_REQUIRED

    if any(t in text for t in _NO_VIDEO_TEXTS):
        return common.EngineError(common.UNSUPPORTED, NO_VIDEO)
    if any(t in text for t in _UNSUPPORTED_TEXTS):
        return common.EngineError(common.UNSUPPORTED, message)

    chain = list(_error_chain(exc))
    http_error = next((e for e in chain if _is_a(e, "HTTPError") and isinstance(getattr(e, "status", None), int)), None)
    status_text = _HTTP_STATUS.search(text)
    status = http_error.status if http_error else int(status_text.group(1)) if status_text else None
    if status == 429:
        return common.EngineError(common.RATE_LIMITED, message)
    if http_error is not None and status in (400, 401, 403):
        api_message = _api_message(http_error)
        if api_message:
            code = common.classify_text(re.sub(r"\d{4,}", " ", api_message), logged_in)
            if code != common.UNKNOWN:
                return common.EngineError(code, message)
    if status == 401:
        return common.EngineError(login_code, message)
    if status in (404, 410):
        return common.EngineError(common.NOT_FOUND, message)

    # Before the OSError checks: a blocked socket is also an OSError, but not a storage problem.
    if any(_is_a(e, "TransportError") or _is_a(e, "ContentTooShortError") for e in chain) \
            or "content too short" in text:
        return common.EngineError(common.NETWORK, message)
    for error in chain:
        if isinstance(error, OSError) and error.errno == 28:
            return common.EngineError(common.STORAGE_FULL, message)
        if isinstance(error, PermissionError):
            return common.EngineError(common.FOLDER_UNAVAILABLE, message)

    if "checkpoint" in text or "challenge_required" in text:
        return common.EngineError(common.CHECKPOINT, message)
    if "you need to log in to access this content" in text:
        # yt-dlp says this whenever the story list is empty. With a working login that means the
        # account has no story now, or does not share it with this user.
        return common.EngineError(common.NOT_FOUND if logged_in else common.LOGIN_REQUIRED, message)
    if any(t in text for t in _LOGIN_TEXTS):
        return common.EngineError(login_code, message)
    if any(t in text for t in _MISSING_TEXTS):
        return common.EngineError(common.NOT_FOUND, message)
    return common.EngineError(common.classify_text(text, logged_in), message)


# -- yt-dlp ------------------------------------------------------------------

def _load_yt_dlp() -> Tuple[Any, Any]:
    from yt_dlp import YoutubeDL
    from yt_dlp.utils import DownloadCancelled
    return YoutubeDL, DownloadCancelled


class _Logger:
    """Keeps yt-dlp quiet. Its frequent status lines double as cancellation points, which is what
    stops a job between the requests and retries of an extraction."""

    def __init__(self, check_cancelled=None) -> None:
        self._check_cancelled = check_cancelled
        self.messages: collections.deque = collections.deque(maxlen=20)

    def debug(self, _message: str) -> None:
        if self._check_cancelled:
            self._check_cancelled()

    def warning(self, message: str) -> None:
        self.messages.append(message)

    def error(self, message: str) -> None:
        self.messages.append(message)


def build_params(logger: _Logger, cookie_file: Optional[str], user_agent: str, timeout: int,
                 attempts: int) -> Dict[str, Any]:
    """Options shared by run() and resolve()."""
    return {
        "logger": logger,
        "quiet": True,
        "no_warnings": True,
        "noprogress": True,
        "color": "never",
        "cachedir": False,
        "ignoreerrors": False,
        # Our own redirect check needs "generic"; everything else yt-dlp can do is out of scope.
        "allowed_extractors": ["instagram(:.+)?", "generic"],
        # Makes a link to one story return that story instead of all of the account's stories.
        "noplaylist": True,
        "cookiefile": cookie_file,
        "http_headers": {"User-Agent": user_agent or common.DEFAULT_USER_AGENT},
        "socket_timeout": timeout,
        "retries": attempts,
        "fragment_retries": attempts,
        "extractor_retries": attempts,
        "format": FORMAT,
        "fixup": "never",
    }


@contextlib.contextmanager
def _temp_dir(request: Dict[str, Any]) -> Iterator[str]:
    """Private directory for the cookie file, removed even when the job fails.

    Never inside output_dir: whatever is written there can end up in shared storage, where other
    apps could read the login.
    """
    path = tempfile.mkdtemp(prefix="ytdlp-", dir=request.get("temp_dir") or None)
    try:
        yield path
    finally:
        shutil.rmtree(path, ignore_errors=True)


def _extract(ydl: Any, url: str, logged_in: bool) -> Tuple[InstagramUrl, Optional[Dict[str, Any]]]:
    """Follow redirects to a supported page and extract it without downloading.

    The result is None when yt-dlp found the story page but not a video with the requested id.
    """
    for _ in range(_MAX_REDIRECTS):
        page = parse_instagram_url(url)
        if page.kind == "login":
            raise common.EngineError(common.LOGIN_EXPIRED if logged_in else common.LOGIN_REQUIRED,
                                     "Instagram redirected to its login page")
        if page.kind == "checkpoint":
            raise common.EngineError(common.CHECKPOINT, "Instagram redirected to a security check")
        if page.kind is not None and page.kind not in _DOWNLOADABLE_KINDS:
            raise _unsupported(page.kind)
        result = ydl.extract_info(page.url, download=False, process=False)
        if not result:
            return page, None
        if result.get("_type") in ("url", "url_transparent"):
            url = result["url"]
            continue
        if not str(result.get("extractor_key") or "").startswith("Instagram"):
            raise common.EngineError(common.UNSUPPORTED, "The link does not lead to an Instagram post")
        return page, result
    raise common.EngineError(common.UNSUPPORTED, "Too many redirects")


def _without_secrets(value: Any) -> Any:
    """yt-dlp stores request cookies and headers next to each format; they must not reach a file
    the user may share."""
    if isinstance(value, dict):
        return {k: _without_secrets(v) for k, v in value.items() if k not in ("cookies", "http_headers")}
    if isinstance(value, list):
        return [_without_secrets(v) for v in value]
    return value


class _Downloader:
    """Downloads single items and reports their files."""

    def __init__(self, job: common.Job, options: Dict[str, Any], logged_in: bool, cancel_type: type) -> None:
        self._job = job
        self._options = options
        self._logged_in = logged_in
        self._cancel_type = cancel_type
        self._media_id = ""
        self._paths: List[str] = []
        self.ydl: Any = None

    def check_cancelled(self) -> None:
        """yt-dlp lets its own DownloadCancelled pass through every handler."""
        if self._job.cancelled:
            raise self._cancel_type()

    def on_progress(self, status: Dict[str, Any]) -> None:
        self.check_cancelled()
        path = status.get("filename")
        if status.get("status") == "finished" and path and path not in self._paths:
            self._paths.append(path)
            self._job.file_saved(path, self._media_id, common.VIDEO)

    def fetch(self, item: Item, source: Dict[str, Any]) -> None:
        """Download one item. Raises EngineError when it could not be saved."""
        self._job.check_cancelled()
        self._media_id = item.media_id
        self._paths = []
        # The id names the file, so it has to be the unique one.
        info = {**item.info, "id": item.media_id}
        for key in ("extractor", "extractor_key", "webpage_url", "original_url",
                    "webpage_url_basename", "webpage_url_domain"):
            if source.get(key) is not None:
                info.setdefault(key, source[key])
        try:
            result = self.ydl.process_ie_result(info, download=True)
            if not self._paths:
                raise common.EngineError(common.UNKNOWN, "yt-dlp ended without writing a file")
            self._report_side_files(self._paths[-1], result or info)
        except Exception as exc:
            self._job.check_cancelled()
            raise classify_error(exc, self._logged_in) from exc

    def _report_side_files(self, video_path: str, info: Dict[str, Any]) -> None:
        folder, video_name = os.path.split(video_path)
        stem = os.path.splitext(video_name)[0]
        if self._options.get("metadata"):
            data = _without_secrets(self.ydl.sanitize_info(info, True))
            with open(os.path.join(folder, stem + ".info.json"), "w", encoding="utf-8") as handle:
                json.dump(data, handle, ensure_ascii=False)
        for name in sorted(os.listdir(folder)):
            if name == video_name or not name.startswith(stem + ".") or name.endswith(_UNFINISHED_SUFFIXES):
                continue
            path = os.path.join(folder, name)
            if name.endswith(".description"):
                # Android has no app for .description files.
                text_path = os.path.join(folder, stem + ".txt")
                os.replace(path, text_path)
                path = text_path
            self._job.side_file_saved(path, self._media_id)


# -- entry points ------------------------------------------------------------

def run(request: Dict[str, Any], job: common.Job) -> None:
    target = request["target"]
    options = request["options"]
    if target["type"] not in SUPPORTED_TARGETS:
        raise _unsupported(target["type"])
    if not options.get("videos", True):
        raise common.EngineError(common.UNSUPPORTED, VIDEOS_ONLY)
    job.check_cancelled()

    known = set(request.get("known_ids") or ())
    if target.get("shortcode") in known:
        job.started(target["type"], target.get("owner"), None, 1)
        job.item_skipped()
        job.finished()
        return

    session = request.get("session")
    logged_in = common.is_logged_in(session)
    youtube_dl, cancel_type = _load_yt_dlp()
    downloader = _Downloader(job, options, logged_in, cancel_type)
    with _temp_dir(request) as temp:
        params = build_params(
            logger=_Logger(downloader.check_cancelled),
            cookie_file=common.write_netscape_cookies(session, os.path.join(temp, "cookies.txt")),
            user_agent=options.get("user_agent") or "",
            timeout=int(options.get("timeout_seconds") or 60),
            attempts=int(options.get("max_attempts") or 3),
        )
        params["progress_hooks"] = [downloader.on_progress]
        params["writethumbnail"] = bool(options.get("video_thumbnails"))
        params["writedescription"] = bool(options.get("captions"))
        params["outtmpl"] = {"default": translate_template(options.get("file_template") or "")}
        try:
            with youtube_dl(params) as ydl:
                downloader.ydl = ydl
                page, result = _extract(ydl, target_url(target), logged_in)
                if result is None:
                    raise common.EngineError(common.UNSUPPORTED, NO_VIDEO_STORY)
                owner = owner_of(result) or page.owner
                # The folder depends on the owner, which is only known now.
                ydl.params["outtmpl"]["default"] = output_template(
                    common.target_folder(request, owner), options.get("file_template") or "")
                if page.kind == "story":
                    _run_story(downloader, request, job, result, owner, known)
                else:
                    _run_post(downloader, request, job, page.kind, result, owner, known)
        except common.Cancelled:
            raise
        except Exception as exc:
            job.check_cancelled()
            raise classify_error(exc, logged_in) from exc
    job.finished()


def _run_post(downloader: _Downloader, request: Dict[str, Any], job: common.Job, kind: Optional[str],
              result: Dict[str, Any], owner: Optional[str], known: Set[str]) -> None:
    # The user picked this very post, so the date chosen for profiles does not apply.
    items = plan_items("post", result)
    wanted = [i for i in items if not is_unwanted(i, known, None)]
    videos = [i for i in wanted if i.has_video]
    # Photos next to a video are reported so the user knows the post is not complete, unless they
    # asked for videos only.
    photos = [i for i in wanted if not i.has_video] if request["options"].get("photos", True) else []

    has_any_video = any(i.has_video for i in items)
    job.started(kind if kind in ("post", "reel") else "post", owner, title_of(result),
                1 + len(photos) if has_any_video else 1)
    if items and not wanted:
        job.item_skipped()
        return
    if not has_any_video:
        raise common.EngineError(common.UNSUPPORTED, NO_VIDEO)

    saved = False
    last_error: Optional[common.EngineError] = None
    for item in videos:
        try:
            downloader.fetch(item, result)
            saved = True
        except common.EngineError as error:
            if len(videos) == 1:
                raise
            last_error = error
            job.item_failed(item.media_id, error.code, error.detail)
    if saved:
        job.item_saved()
    elif last_error:
        raise last_error
    else:
        job.item_skipped()
    for item in photos:
        job.item_failed(item.media_id, common.UNSUPPORTED, NO_VIDEO)


def _run_story(downloader: _Downloader, request: Dict[str, Any], job: common.Job, result: Dict[str, Any],
               owner: Optional[str], known: Set[str]) -> None:
    # yt-dlp leaves photo stories out of the list, so they cannot be counted or reported.
    items = newest([i for i in plan_items("story", result) if i.has_video], None)
    job.started("story", owner, None, len(items))
    if not items:
        raise common.EngineError(common.UNSUPPORTED, NO_VIDEO_STORY)
    for item in items:
        job.check_cancelled()
        if is_unwanted(item, known, None):
            job.item_skipped()
            continue
        try:
            downloader.fetch(item, result)
        except common.EngineError as error:
            if len(items) == 1:
                raise
            job.item_failed(item.media_id, error.code, error.detail)
        else:
            job.item_saved()


def resolve(target: Dict[str, Any], session: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    if target["type"] not in ("post", "reel", "link"):
        return None
    try:
        youtube_dl, _ = _load_yt_dlp()
        with tempfile.TemporaryDirectory(prefix="ytdlp-") as temp:
            params = build_params(
                logger=_Logger(),
                cookie_file=common.write_netscape_cookies(session, os.path.join(temp, "cookies.txt")),
                user_agent="",
                timeout=_RESOLVE_TIMEOUT_SECONDS,
                attempts=0,
            )
            with youtube_dl(params) as ydl:
                page, result = _extract(ydl, target_url(target), common.is_logged_in(session))
        if not result:
            return None
        return {
            "type": page.kind or target["type"],
            "owner": owner_of(result) or page.owner,
            "title": title_of(result),
            "resolved_url": page.url,
        }
    except Exception:  # a preview is optional; the download reports the real problem
        return None


def version() -> str:
    from yt_dlp.version import __version__
    return __version__


def self_check() -> None:
    """Touch everything this adapter uses from the package, so that an incompatible update is found
    before a download needs it. Raises when something is missing."""
    youtube_dl, _ = _load_yt_dlp()
    from yt_dlp.extractor import instagram

    for name in ("InstagramIE", "InstagramStoryIE"):
        getattr(instagram, name)
    params = build_params(_Logger(), None, "", _RESOLVE_TIMEOUT_SECONDS, 1)
    params["outtmpl"] = {"default": "%(id)s.%(ext)s"}
    with youtube_dl(params) as ydl:
        for name in ("extract_info", "process_ie_result", "sanitize_info"):
            getattr(ydl, name)
