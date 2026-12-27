"""Shared protocol between Kotlin and the Python download engines.

Every engine module in this package exposes three functions:

    run(request: dict, job: Job) -> None
        Performs the download described by `request` (the JSON form of the Kotlin
        DownloadRequest). Reports through `job` and returns normally when done. It must
        end by calling job.finished(), or raise EngineError / Cancelled. Any other
        exception is classified by classify_exception().

    resolve(target: dict, session: dict | None) -> dict | None
        Best-effort lookup. Returns the JSON form of the Kotlin TargetPreview, or None.

    version() -> str
        The engine package's version string.

Request shape (all keys always present unless marked optional):

    job_id: int
    target: {"type": "profile", "username": str}
          | {"type": "post" | "reel", "shortcode": str, "owner": str | None}
          | {"type": "story", "username": str, "storyId": str | None}
          | {"type": "highlight", "highlightId": str}
          | {"type": "hashtag", "tag": str}
          | {"type": "link", "url": str}
    choices: {"sections": ["posts" | "reels" | "stories" | "highlights" | "tagged", ...],
              "limit": int | None, "since_epoch_day": int | None}
    options: {"photos", "videos", "video_thumbnails", "profile_picture", "captions",
              "metadata", "comments", "geotags", "stop_at_saved": bool,
              "folder_template", "file_template", "post_filter", "story_filter": str,
              "max_attempts", "timeout_seconds": int, "user_agent": str}
    output_dir: str            absolute directory to write into (exists)
    temp_dir: str              app-private directory for secrets such as cookie files (exists);
                               never write those below output_dir
    known_ids: [str]           media ids already saved for this target; skip these
    session: None | {"username": str | None, "user_id": str | None,
                     "cookies": [{"name", "value", "domain", "path": str,
                                  "expires": int, "secure": bool}]}

Events (one JSON object per emit call, "type" discriminates):

    {"type": "started", "target_type": str, "owner": str|None, "title": str|None, "total": int|None}
    {"type": "progress", "counts": {...}, "section": str}
    {"type": "file", "path": str, "media_id": str, "media_type": "photo"|"video"|"other", "bytes": int}
    {"type": "problem", "problem": {"item": str, "code": str, "detail": str}}
    {"type": "finished", "counts": {...}}
    {"type": "failed", "code": str, "detail": str, "counts": {...}}

Media ids must be stable for the same media across runs and engines where possible: use
the post shortcode, with "_<n>" appended for the n-th item of a carousel (1-based), the
numeric story item id for stories and highlights, and "profile_pic" for the avatar.

A media id says "this photo or video is saved", and later runs skip it. Files that merely
accompany it (captions, metadata, comments, video covers) go through Job.side_file_saved(), which
gives them an id of their own, "<media id>#<kind>". Report the media first.
"""

from __future__ import annotations

import datetime
import json
import os
import threading
from typing import Any, Callable, Dict, Iterable, List, Optional

# Error codes: must match the Kotlin ErrorCode serial names.
LOGIN_REQUIRED = "login_required"
LOGIN_EXPIRED = "login_expired"
CHECKPOINT = "checkpoint"
PRIVATE = "private"
RATE_LIMITED = "rate_limited"
NETWORK = "network"
NOT_FOUND = "not_found"
UNSUPPORTED = "unsupported"
INVALID_FILTER = "invalid_filter"
CANCELLED = "cancelled"
STORAGE_FULL = "storage_full"
FOLDER_UNAVAILABLE = "folder_unavailable"
UNKNOWN = "unknown"

#: Codes that end the whole job as soon as they are seen for one item.
FATAL_CODES = frozenset({LOGIN_REQUIRED, LOGIN_EXPIRED, CHECKPOINT, RATE_LIMITED, STORAGE_FULL, FOLDER_UNAVAILABLE})

#: Separates a media id from the kind of a file that accompanies it. No Instagram id contains it.
SIDE_FILE_MARK = "#"

PHOTO = "photo"
VIDEO = "video"
OTHER = "other"

DEFAULT_USER_AGENT = (
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/131.0.0.0 Mobile Safari/537.36"
)

PHOTO_EXTENSIONS = (".jpg", ".jpeg", ".png", ".webp", ".heic")
VIDEO_EXTENSIONS = (".mp4", ".mov", ".webm", ".m4v")


class EngineError(Exception):
    """A download failure with a stable code. Ends the job."""

    def __init__(self, code: str, detail: str = "") -> None:
        super().__init__(detail or code)
        self.code = code
        self.detail = detail


class Cancelled(Exception):
    """Raised inside an engine when the user cancelled the job."""


class Job:
    """Handle an engine uses to report progress and observe cancellation.

    Counters are kept here so every engine reports them the same way.
    """

    def __init__(self, emit: Callable[[str], None], cancel_event: threading.Event) -> None:
        self._emit = emit
        self._cancel = cancel_event
        self.saved = 0
        self.skipped = 0
        self.failed = 0
        self.total: Optional[int] = None
        self.section = ""
        self._terminal = False
        self._lock = threading.Lock()

    # -- cancellation -----------------------------------------------------

    @property
    def cancelled(self) -> bool:
        return self._cancel.is_set()

    def check_cancelled(self) -> None:
        """Call between items and inside long loops."""
        if self._cancel.is_set():
            raise Cancelled()

    # -- events -----------------------------------------------------------

    def _send(self, payload: Dict[str, Any]) -> None:
        with self._lock:
            if self._terminal:
                return
            if payload["type"] in ("finished", "failed"):
                self._terminal = True
        self._emit(json.dumps(payload))

    def counts(self) -> Dict[str, Any]:
        return {"saved": self.saved, "skipped": self.skipped, "failed": self.failed, "total": self.total}

    def started(self, target_type: str, owner: Optional[str] = None, title: Optional[str] = None,
                total: Optional[int] = None) -> None:
        self.total = total
        self._send({"type": "started", "target_type": target_type, "owner": owner, "title": title, "total": total})

    def set_total(self, total: Optional[int]) -> None:
        self.total = total
        self.progress()

    def set_section(self, section: str) -> None:
        self.section = section
        self.progress()

    def progress(self) -> None:
        self._send({"type": "progress", "counts": self.counts(), "section": self.section})

    def file_saved(self, path: str, media_id: str, media_type: Optional[str] = None) -> None:
        """Report one file written to disk. Does not change the counters."""
        try:
            size = os.path.getsize(path)
        except OSError:
            size = 0
        self._send({
            "type": "file",
            "path": path,
            "media_id": media_id,
            "media_type": media_type or media_type_for(path),
            "bytes": size,
        })

    def side_file_saved(self, path: str, media_id: str) -> None:
        """Report a file that accompanies `media_id` without being the media itself."""
        lower = path.lower()
        if lower.endswith(".txt"):
            kind = "caption"
        elif media_type_for(path) == PHOTO:
            kind = "cover"
        else:
            kind = "data"
        self.file_saved(path, f"{media_id}{SIDE_FILE_MARK}{kind}")

    def item_saved(self) -> None:
        """One post/story/item finished with at least one new file."""
        self.saved += 1
        self.progress()

    def item_skipped(self) -> None:
        """One item was already saved or filtered out."""
        self.skipped += 1
        self.progress()

    def item_failed(self, item: str, code: str, detail: str = "", fatal: bool = True) -> None:
        """One item could not be saved; the job continues unless the code is fatal.

        Pass fatal=False when the code is known to concern this item only.
        """
        self.failed += 1
        self._send({"type": "problem", "problem": {"item": item, "code": code, "detail": detail[:500]}})
        self.progress()
        if fatal and code in FATAL_CODES:
            raise EngineError(code, detail)

    def finished(self) -> None:
        self._send({"type": "finished", "counts": self.counts()})

    def failed_with(self, code: str, detail: str = "") -> None:
        self._send({"type": "failed", "code": code, "detail": detail[:2000], "counts": self.counts()})


# -- helpers ---------------------------------------------------------------

def media_type_for(path: str) -> str:
    lower = path.lower()
    if lower.endswith(PHOTO_EXTENSIONS):
        return PHOTO
    if lower.endswith(VIDEO_EXTENSIONS):
        return VIDEO
    return OTHER


def since_datetime(choices: Dict[str, Any]) -> Optional[datetime.datetime]:
    """Earliest allowed post time (naive UTC), or None for any date."""
    day = choices.get("since_epoch_day")
    if day is None:
        return None
    return datetime.datetime(1970, 1, 1) + datetime.timedelta(days=int(day))


def cookie_dict(session: Optional[Dict[str, Any]]) -> Dict[str, str]:
    """Name -> value for the session's cookies."""
    if not session:
        return {}
    return {c["name"]: c["value"] for c in session.get("cookies", []) if c.get("value")}


def is_logged_in(session: Optional[Dict[str, Any]]) -> bool:
    return bool(cookie_dict(session).get("sessionid"))


def write_netscape_cookies(session: Optional[Dict[str, Any]], path: str) -> Optional[str]:
    """Write the session as a Netscape cookies.txt for engines that read one. Returns the path or None."""
    cookies = (session or {}).get("cookies") or []
    if not cookies:
        return None
    far_future = int(datetime.datetime(2099, 1, 1).timestamp())
    lines = ["# Netscape HTTP Cookie File"]
    for c in cookies:
        domain = c.get("domain") or ".instagram.com"
        lines.append("\t".join([
            domain,
            "TRUE" if domain.startswith(".") else "FALSE",
            c.get("path") or "/",
            "TRUE" if c.get("secure", True) else "FALSE",
            str(int(c.get("expires") or 0) or far_future),
            c["name"],
            c["value"],
        ]))
    with open(path, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
    os.chmod(path, 0o600)
    return path


def classify_text(text: str, logged_in: bool) -> str:
    """Map an engine's error message to a code. Engines should prefer exception types and
    use this only for messages they cannot type-match."""
    lower = text.lower()
    if "checkpoint" in lower or "challenge_required" in lower or "challenge required" in lower:
        return CHECKPOINT
    if "429" in lower or "too many requests" in lower or "please wait a few minutes" in lower or "rate limit" in lower:
        return RATE_LIMITED
    if "login_required" in lower or "login required" in lower or "not logged in" in lower \
            or "redirected to login" in lower or "requires authentication" in lower \
            or "empty media response" in lower or "401" in lower:
        return LOGIN_EXPIRED if logged_in else LOGIN_REQUIRED
    if "private" in lower:
        return PRIVATE
    if "no space left" in lower or "errno 28" in lower:
        return STORAGE_FULL
    if "does not exist" in lower or "not found" in lower or "404" in lower or "unavailable" in lower:
        return NOT_FOUND
    if any(word in lower for word in ("timed out", "timeout", "connection", "name resolution", "unreachable",
                                      "network", "ssl", "temporary failure", "max retries")):
        return NETWORK
    return UNKNOWN


def classify_exception(exc: BaseException, logged_in: bool) -> EngineError:
    """Turn any exception into an EngineError."""
    if isinstance(exc, EngineError):
        return exc
    if isinstance(exc, OSError) and getattr(exc, "errno", None) == 28:
        return EngineError(STORAGE_FULL, str(exc))
    if isinstance(exc, PermissionError):
        return EngineError(FOLDER_UNAVAILABLE, str(exc))
    detail = f"{type(exc).__name__}: {exc}"
    return EngineError(classify_text(detail, logged_in), detail)


def safe_name(value: str, fallback: str = "item") -> str:
    """A file or folder name that is valid on Android shared storage."""
    cleaned = "".join("_" if ch in '\\/:*?"<>|\n\r\t' else ch for ch in value).strip(" .")
    return cleaned[:120] or fallback


def target_folder(request: Dict[str, Any], owner: Optional[str]) -> str:
    """Directory for this job's files, honouring the folder template. Created if missing.

    The template may contain {target} (account name, "#tag", or "posts" when unknown).
    An empty template means everything goes directly in output_dir.
    """
    template = (request.get("options") or {}).get("folder_template") or ""
    base = request["output_dir"]
    target = request["target"]
    if target["type"] == "hashtag":
        name = "#" + target["tag"]
    else:
        name = owner or target.get("username") or target.get("owner") or "posts"
    relative = template.replace("{target}", safe_name(name)).strip("/")
    path = os.path.normpath(os.path.join(base, relative)) if relative else base
    if not (path == base or path.startswith(base.rstrip("/") + "/")):
        path = base
    os.makedirs(path, exist_ok=True)
    return path


def list_new_files(directory: str, before: Iterable[str]) -> List[str]:
    """Files under `directory` that are not in `before` (a set of absolute paths)."""
    known = set(before)
    found: List[str] = []
    for root, _dirs, files in os.walk(directory):
        for name in files:
            path = os.path.join(root, name)
            if path not in known and not name.endswith((".part", ".ytdl", ".tmp")):
                found.append(path)
    return sorted(found)


def snapshot_files(directory: str) -> set:
    return set(list_new_files(directory, ()))
