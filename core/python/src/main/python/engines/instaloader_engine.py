"""Instaloader adapter. See engines/common.py for the protocol.

The adapter iterates items itself instead of calling Instaloader's download_profile() and friends:
those swallow errors, report no progress and cannot be cancelled. The `instaloader` package is only
imported inside functions so the item loop and error mapping can be tested without it.
"""

from __future__ import annotations

import base64
import binascii
import contextlib
import datetime
import html
import os
import random
import re
import string
import threading
import time
from typing import Any, Callable, Dict, Iterable, Iterator, List, Optional, Set, Tuple
from urllib.parse import parse_qs, unquote, urljoin, urlsplit

from engines import common, ig_filters, ig_profile

#: Sections Instagram only shows to logged-in accounts.
_LOGIN_SECTIONS = frozenset({"stories", "highlights", "tagged"})
_LOGIN_TARGETS = frozenset({"story", "highlight", "hashtag"})
#: Download order. Stories come right after posts and reels because they expire.
_SECTION_ORDER = ("posts", "reels", "stories", "highlights", "tagged")

#: Instagram puts up to three pinned posts first and does not always say which ones they are.
_MAX_PINNED = 3
#: Hashtag feeds are only roughly newest first, so one old post does not mean the rest are older.
_HASHTAG_PATIENCE = 12
#: This many failures in a row mean something is wrong with more than the individual items.
_MAX_CONSECUTIVE_FAILURES = 5
_MAX_CAROUSEL = 20

_CHUNK_BYTES = 64 * 1024
_WAIT_SLICE_SECONDS = 0.2
_RESOLVE_TIMEOUT_SECONDS = 15


# -- errors ------------------------------------------------------------------

def classify(exc: BaseException, logged_in: bool) -> common.EngineError:
    """Map an exception from Instaloader, requests or the file system to an EngineError."""
    if isinstance(exc, common.EngineError):
        return exc
    detail = f"{type(exc).__name__}: {exc}"
    login_code = common.LOGIN_EXPIRED if logged_in else common.LOGIN_REQUIRED
    chain = list(ig_profile.error_chain(exc))
    names: Set[str] = set()
    for error in chain:
        names |= ig_profile.type_names(error)
    # URLs and ids contain words and digits that look like error text.
    text = re.sub(r"https?://\S+|\d+", " ", " ".join(str(error) for error in chain)).lower()
    status = ig_profile.http_status(exc)

    if any(isinstance(e, PermissionError) or getattr(e, "errno", None) == 28 for e in chain):
        return common.classify_exception(
            next(e for e in chain if isinstance(e, PermissionError) or getattr(e, "errno", None) == 28), logged_in)
    if "checkpoint" in text or "challenge_required" in text:
        return common.EngineError(common.CHECKPOINT, detail)
    if "TooManyRequestsException" in names or status == 429 \
            or "please wait a few minutes" in text or "feedback_required" in text:
        return common.EngineError(common.RATE_LIMITED, detail)
    if "PrivateProfileNotFollowedException" in names:
        return common.EngineError(common.PRIVATE, detail)
    if "LoginRequiredException" in names or "redirected to login" in text:
        return common.EngineError(login_code, detail)
    if "AbortDownloadException" in names:
        # Raised when Instagram demands an action from the account; stop sending requests.
        return common.EngineError(common.CHECKPOINT, detail)
    if names & {"ProfileNotExistsException", "QueryReturnedNotFoundException"}:
        return common.EngineError(common.NOT_FOUND, detail)
    if "BadResponseException" in names:
        # Logged out, Instagram serves pages without their data instead of an error.
        if not logged_in or "fb_dtsg" in text:
            return common.EngineError(login_code, detail)
        if "metadata failed" in text:
            return common.EngineError(common.NOT_FOUND, detail)
        return common.EngineError(common.UNKNOWN, detail)
    if ig_profile.is_network_failure(exc):
        return common.EngineError(common.NETWORK, detail)
    if "ConnectionException" in names and status in (401, 403):
        return common.EngineError(login_code, detail)
    return common.EngineError(common.UNKNOWN, detail)


# -- loader ------------------------------------------------------------------

def _wait(job: common.Job, seconds: float) -> None:
    """Sleep that ends early with Cancelled when the user cancels."""
    deadline = time.monotonic() + seconds
    while True:
        job.check_cancelled()
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            return
        time.sleep(min(_WAIT_SLICE_SECONDS, remaining))


def _rate_controller(job: common.Job) -> Callable[[Any], Any]:
    from instaloader import RateController

    class _JobRateController(RateController):
        def sleep(self, secs: float) -> None:
            _wait(job, secs)

        def handle_429(self, query_type: str) -> None:
            # The default waits for up to half an hour and then retries.
            raise common.EngineError(common.RATE_LIMITED, "Instagram answered 429 Too Many Requests")

    return _JobRateController


def make_cancellable(loader: Any, job: common.Job, written: List[str]) -> None:
    """Make the loader's pauses and file writes observe cancellation.

    Files that were completely written are appended to `written`.
    """
    context = loader.context

    def do_sleep() -> None:
        if context.sleep:
            # Same pacing as InstaloaderContext.do_sleep, but interruptible.
            _wait(job, min(random.expovariate(0.6), 15.0))

    def write_raw(resp: Any, filename: str) -> None:
        part = filename + ".part"
        try:
            with open(part, "wb") as file:
                if isinstance(resp, (bytes, bytearray)):
                    file.write(resp)
                else:
                    while True:
                        job.check_cancelled()
                        chunk = resp.raw.read(_CHUNK_BYTES)
                        if not chunk:
                            break
                        file.write(chunk)
            os.replace(part, filename)
        except BaseException:
            _remove(part)
            raise
        finally:
            close = getattr(resp, "close", None)
            if close is not None:
                close()
        written.append(filename)

    context.do_sleep = do_sleep
    context.write_raw = write_raw


def _remove(path: str) -> None:
    try:
        os.remove(path)
    except OSError:
        pass


def safe_file_template(template: str) -> Optional[str]:
    """The template without parts that would leave the target folder. None for the default name."""
    parts = [part.strip() for part in (template or "").split("/")]
    return "/".join(part for part in parts if part not in ("", ".", "..")) or None


def _check_file_template(template: Optional[str]) -> None:
    from instaloader import Post, StoryItem

    try:
        fields = [field for _, field, _, _ in string.Formatter().parse(template or "") if field is not None]
    except ValueError as exc:
        raise common.EngineError(common.UNSUPPORTED, f"File name template: {exc}") from None
    for field in fields:
        name = re.split(r"[.\[]", field)[0]
        if name not in ("target", "filename") and not (name and (hasattr(Post, name) or hasattr(StoryItem, name))):
            raise common.EngineError(common.UNSUPPORTED, f"File name template: unknown field {{{field}}}")


def build_loader(options: Dict[str, Any], job: common.Job, logged_in: bool) -> Any:
    import instaloader

    template = safe_file_template(options.get("file_template") or "")
    _check_file_template(template)
    photos = bool(options.get("photos", True))
    videos = bool(options.get("videos", True))
    captions = "{caption}" if options.get("captions") else ""
    return instaloader.Instaloader(
        quiet=True,
        user_agent=options.get("user_agent") or common.DEFAULT_USER_AGENT,
        filename_pattern=template,
        title_pattern="{target}_{date_utc}_UTC_{typename}",
        download_pictures=photos,
        download_videos=videos,
        # A cover goes with its video. Instaloader ignores download_pictures for story thumbnails;
        # keep both kinds consistent.
        download_video_thumbnails=photos and videos and bool(options.get("video_thumbnails")),
        download_geotags=bool(options.get("geotags")),
        # Instagram only lists comments for logged-in accounts, and asking fails the whole post.
        download_comments=bool(options.get("comments")) and logged_in,
        save_metadata=bool(options.get("metadata")),
        compress_json=True,
        post_metadata_txt_pattern=captions,
        storyitem_metadata_txt_pattern=captions,
        max_connection_attempts=max(1, int(options.get("max_attempts") or 3)),
        request_timeout=float(options.get("timeout_seconds") or 60),
        rate_controller=_rate_controller(job),
        resume_prefix=None,
        sanitize_paths=True,
    )


def apply_session(loader: Any, session: Optional[Dict[str, Any]]) -> None:
    """Log the loader in with the app's cookies. Does nothing without a sessionid."""
    if not common.is_logged_in(session):
        return
    from requests.cookies import RequestsCookieJar

    assert session is not None
    context = loader.context
    cookies = common.cookie_dict(session)
    context.load_session(session.get("username"), {**cookies, "csrftoken": cookies.get("csrftoken", "")})
    # load_session() creates cookies without a domain, which requests would send to any host.
    jar = RequestsCookieJar()
    for cookie in session["cookies"]:
        domain = cookie.get("domain") or ".instagram.com"
        if cookie.get("value") and _is_instagram_domain(domain):
            jar.set(cookie["name"], cookie["value"], domain=domain, path=cookie.get("path") or "/",
                    secure=bool(cookie.get("secure", True)))
    context._session.cookies = jar
    if not context.username:
        context.username = loader.test_login()
        if not context.username:
            # test_login() also returns None on connection problems, which it only logs.
            reason = context.error_log[-1] if context.error_log else "not logged in"
            raise common.EngineError(common.classify_text(re.sub(r"https?://\S+", "", reason), True), reason)


def _is_instagram_domain(domain: str) -> bool:
    domain = domain.lstrip(".").lower()
    return domain == "instagram.com" or domain.endswith(".instagram.com")


# -- links -------------------------------------------------------------------

_USERNAME = re.compile(r"[A-Za-z0-9._]{1,30}")
_SHORTCODE = re.compile(r"[A-Za-z0-9_-]{5,}")
_REEL_PATHS = frozenset({"reel", "reels", "tv"})
_RESERVED_PATHS = frozenset({
    "p", "reel", "reels", "tv", "stories", "explore", "accounts", "direct", "about", "legal", "api", "s",
    "developer", "privacy", "share", "challenge", "web", "emails", "graphql", "static",
})
_CANONICAL = re.compile(
    r"""(?:property="og:url"\s+content|rel="canonical"\s+href)="([^"]+)\"""", re.IGNORECASE)


def _is_instagram_host(url: str) -> bool:
    host = (urlsplit(url).hostname or "").lower()
    return _is_instagram_domain(host) or host == "instagr.am" or host.endswith(".instagr.am")


def parse_instagram_url(url: str) -> Optional[Dict[str, Any]]:
    """The target a canonical Instagram URL points to, or None (also for share links)."""
    if not _is_instagram_host(url):
        return None
    parts = urlsplit(url)
    path = [unquote(segment) for segment in parts.path.split("/") if segment]
    if not path:
        return None
    first = path[0].lower()
    second = path[1] if len(path) > 1 else ""
    third = path[2] if len(path) > 2 else ""

    if first == "accounts" and second == "login":
        # Logged out, Instagram redirects to the login page and names the real page in `next`.
        following = parse_qs(parts.query).get("next", [""])[0]
        return parse_instagram_url(urljoin("https://www.instagram.com/", following)) if following else None
    if first == "s" and second:
        try:
            decoded = base64.urlsafe_b64decode(second + "=" * (-len(second) % 4)).decode("ascii")
        except (binascii.Error, ValueError):
            return None
        kind, _, identifier = decoded.partition(":")
        return {"type": "highlight", "highlightId": identifier} if kind == "highlight" and identifier.isdigit() \
            else None
    if first == "p" and _SHORTCODE.fullmatch(second):
        return {"type": "post", "shortcode": second, "owner": None}
    if first in _REEL_PATHS and _SHORTCODE.fullmatch(second):
        return {"type": "reel", "shortcode": second, "owner": None}
    if first == "explore" and second == "tags" and third:
        return {"type": "hashtag", "tag": third.lower()}
    if first == "stories" and second == "highlights":
        return {"type": "highlight", "highlightId": third} if third.isdigit() else None
    if first == "stories" and _USERNAME.fullmatch(second):
        return {"type": "story", "username": second.lower(), "storyId": third if third.isdigit() else None}
    if first in _RESERVED_PATHS or not _USERNAME.fullmatch(first):
        return None
    if second == "p" and _SHORTCODE.fullmatch(third):
        return {"type": "post", "shortcode": third, "owner": first}
    if second in _REEL_PATHS and _SHORTCODE.fullmatch(third):
        return {"type": "reel", "shortcode": third, "owner": first}
    return {"type": "profile", "username": first}


def target_url(target: Dict[str, Any]) -> str:
    """Canonical URL, in the same form as the Kotlin DownloadTarget.url."""
    kind = target["type"]
    if kind == "profile":
        path = target["username"]
    elif kind in ("post", "reel"):
        path = ("p/" if kind == "post" else "reel/") + target["shortcode"]
    elif kind == "story":
        path = f"stories/{target['username']}" + (f"/{target['storyId']}" if target.get("storyId") else "")
    elif kind == "highlight":
        path = f"stories/highlights/{target['highlightId']}"
    else:
        path = f"explore/tags/{target['tag']}"
    return f"https://www.instagram.com/{path}/"


def follow_link(session: Any, url: str, job: common.Job, logged_in: bool = False) -> Dict[str, Any]:
    """Follow a share link until it names a target. Raises EngineError(NOT_FOUND) if it never does.

    Redirects are followed by hand so that the walk never leaves Instagram and can stop as soon as
    the address says enough, without loading the target page.
    """
    # Look like a page visit; the session's headers are made for API calls to www.instagram.com.
    headers = {"Accept": "text/html", "Host": None, "Origin": None, "Referer": None, "Content-Length": None,
               "X-Requested-With": None, "X-Instagram-AJAX": None, "X-CSRFToken": None, "x-ig-app-id": None,
               "Sec-Fetch-Dest": "document", "Sec-Fetch-Mode": "navigate", "Sec-Fetch-Site": "none"}
    current = url
    for _ in range(8):
        job.check_cancelled()
        target = parse_instagram_url(current)
        if target is not None:
            return target
        if not _is_instagram_host(current):
            break
        place = urlsplit(current).path
        if place.startswith("/challenge"):
            raise common.EngineError(common.CHECKPOINT, "Instagram redirected to a security check")
        if place.startswith("/accounts/login"):
            raise common.EngineError(common.LOGIN_EXPIRED if logged_in else common.LOGIN_REQUIRED,
                                     "Instagram redirected to its login page")
        response = session.get("https://" + current.split("://", 1)[-1], headers=headers, allow_redirects=False)
        status = response.status_code
        if status == 429:
            raise common.EngineError(common.RATE_LIMITED, f"429 for {url}")
        location = response.headers.get("location")
        if 300 <= status < 400 and location:
            current = urljoin(current, location)
            continue
        match = _CANONICAL.search(response.text) if status == 200 else None
        target = parse_instagram_url(html.unescape(match.group(1))) if match else None
        if target is not None:
            return target
        break
    raise common.EngineError(common.NOT_FOUND, f"The link does not lead to a post or account: {url}")


# -- item loop ---------------------------------------------------------------

class _KnownPost:
    """Stands in for a post that is already saved, so its details are never requested."""

    def __init__(self, shortcode: str) -> None:
        self.shortcode = shortcode


def _pinned(item: Any) -> Optional[bool]:
    """Whether a post is pinned to its profile, or None when Instagram did not say."""
    if getattr(item, "is_pinned", False):
        return True
    for source in (getattr(item, "_iphone_struct_", None), getattr(item, "_node", None)):
        if not isinstance(source, dict):
            continue
        for key in ("timeline_pinned_user_ids", "clips_tab_pinned_user_ids"):
            if source.get(key):
                return True
            if source.get(key) is not None:
                return False
    return None


class ItemDownloader:
    """Downloads items one by one, applying the choices and reporting each outcome to the job.

    `loader` needs download_post(), download_storyitem(), format_filename(), filename_pattern and the
    download_* flags of instaloader.Instaloader; the tests pass a fake.
    """

    def __init__(self, loader: Any, job: common.Job, options: Dict[str, Any], known_ids: Iterable[str],
                 folder: str, target_name: str, logged_in: bool, written: Optional[List[str]] = None,
                 listing: bool = False) -> None:
        self.loader = loader
        self.job = job
        self.folder = folder
        self.target_name = target_name
        self.logged_in = logged_in
        self.stop_at_saved = bool(options.get("stop_at_saved"))
        self.known = frozenset(known_ids)
        self.written = written if written is not None else []
        self.last_error: Optional[common.EngineError] = None
        #: Many items, of which a few may be closed to this visitor without saying much about the rest.
        self.listing = listing
        self._seen: Set[str] = set()
        #: File name stems used in this job. The folder cannot tell: files are moved away meanwhile.
        self._names: Set[str] = set()
        self._consecutive_failures = 0

    # -- loop --

    def download(self, items: Iterable[Any], *, story: bool = False, limit: Optional[int] = None,
                 since: Optional[datetime.datetime] = None, accept: Optional[Callable[[Any], bool]] = None,
                 newest_first: bool = True, pinned: int = 0, patience: int = 1) -> None:
        """Process one section.

        :param limit: Items to take; items rejected by date, type or filter do not count.
        :param since: Oldest allowed time (naive UTC).
        :param newest_first: The section may end at the first item that is too old or already saved.
        :param pinned: Leading items that may be pinned, and so do not end the section.
        :param patience: Consecutive too-old items that end the section.
        """
        iterator = iter(items)
        taken = index = too_old = 0
        while limit is None or taken < limit:
            self.job.check_cancelled()
            position = getattr(iterator, "total_index", None)
            try:
                item = next(iterator)
            except StopIteration:
                return
            except (common.Cancelled, common.EngineError):
                raise
            except Exception as exc:
                # NodeIterator moves on before it loads an item's details, so one bad item can be
                # passed over. If it did not move, the page itself failed and would fail forever.
                if position is None or getattr(iterator, "total_index", None) == position:
                    raise
                index += 1
                taken += 1
                self.fail(f"#{index}", exc)
                continue
            index += 1

            if isinstance(item, _KnownPost):
                taken += 1
                self.job.item_skipped()
                if self.stop_at_saved and newest_first and index > pinned:
                    return
                continue

            key = str(item.mediaid) if story else item.shortcode
            try:
                pin = None if story else _pinned(item)
                may_be_pinned = pin if pin is not None else index <= pinned
                if since is not None and item.date_utc < since:
                    if newest_first and not may_be_pinned:
                        too_old += 1
                        if too_old >= patience:
                            return
                    self.job.item_skipped()
                    continue
                too_old = 0
                if not self._has_wanted_media(item, story) or (accept is not None and not accept(item)):
                    self.job.item_skipped()
                    continue
                taken += 1
                known = self._is_known(item, key, story)
            except (common.Cancelled, common.EngineError):
                raise
            except Exception as exc:
                self.fail(key, exc)
                continue

            if known or key in self._seen:
                self.job.item_skipped()
                if known and self.stop_at_saved and newest_first and not may_be_pinned:
                    return
                continue
            self._save(item, key, story)

    def fail(self, item: str, exc: BaseException) -> None:
        """Record a failed item. Raises when the job cannot usefully go on."""
        error = classify(exc, self.logged_in)
        self.last_error = error
        self._consecutive_failures += 1
        # Logged out, Instagram hides single posts of a public profile; the rest may still work.
        only_this_item = self.listing and not self.logged_in and error.code == common.LOGIN_REQUIRED
        self.job.item_failed(item, error.code, error.detail, fatal=not only_this_item)
        if self._consecutive_failures >= _MAX_CONSECUTIVE_FAILURES:
            raise common.EngineError(error.code, error.detail)

    def raise_if_nothing_saved(self) -> None:
        """A job in which everything failed is a failed job, not a finished one with problems."""
        if self.last_error is not None and self.job.saved == 0 and self.job.skipped == 0:
            raise self.last_error

    # -- one item --

    def _save(self, item: Any, key: str, story: bool) -> None:
        before = common.snapshot_files(self.folder)
        self.written.clear()
        with self._unique_name(item, story):
            try:
                self._fetch(item, story)
            except common.Cancelled:
                self._discard(before, keep=())
                raise
            except Exception as exc:
                reported, _missing = self._report(item, key, story, before, complete=False)
                self._discard(before, keep=reported)
                self.fail(key, exc)
                return
            reported, missing = self._report(item, key, story, before, complete=True)
        if missing:
            # Instaloader falls back to the cover, or to nothing, when a video has no address.
            self._discard(before, keep=reported)
            self.fail(key, common.EngineError(common.UNKNOWN, "Instagram did not provide " + ", ".join(missing)))
            return
        self._seen.add(key)
        self._consecutive_failures = 0
        if reported:
            self.job.item_saved()
        else:
            self.job.item_skipped()

    @contextlib.contextmanager
    def _unique_name(self, item: Any, story: bool) -> Iterator[None]:
        """Add the item's id to its file name when another item of this job already has that name.

        The default name is a time in seconds, which two story photos can share.
        """
        pattern = self.loader.filename_pattern
        name = self.loader.format_filename(item, target=self.target_name)
        # A name taken from the file's address is only known, and only unique, per file.
        taken = name in self._names and "{filename}" not in name
        self._names.add(name)
        if taken:
            self.loader.filename_pattern = pattern + ("_{mediaid}" if story else "_{shortcode}")
        try:
            yield
        finally:
            self.loader.filename_pattern = pattern

    def _fetch(self, item: Any, story: bool) -> None:
        if story:
            self.loader.download_storyitem(item, self.target_name)
            return
        for attempt in range(3):
            try:
                self.loader.download_post(item, self.target_name)
                return
            except Exception as exc:
                # The post got a new shortcode; Instaloader updated the object and expects a retry.
                if attempt == 2 or "PostChangedException" not in ig_profile.type_names(exc):
                    raise

    def _wanted_media(self, item: Any, key: str, story: bool) -> Dict[str, bool]:
        """Media id -> whether it is a video, for everything this item should leave behind."""
        if story or item.typename != "GraphSidecar":
            return {key: item.is_video} if self._wants(item.is_video) else {}
        return {f"{key}_{number}": is_video for number, is_video in enumerate(item.get_is_videos(), start=1)
                if self._wants(is_video)}

    def _report(self, item: Any, key: str, story: bool, before: Set[str],
                complete: bool) -> Tuple[List[str], List[str]]:
        """Report the item's new files, media first. Returns the reported paths and the ids of the
        media that should be there but are not.

        A reported media id is skipped by later runs, so it is only used for the photo or video
        itself, and after a failure nothing else is reported.
        """
        new = common.list_new_files(self.folder, before)
        carousel = not story and item.typename == "GraphSidecar"
        indexes = self._carousel_indexes(item, new) if carousel else {}
        wanted = self._wanted_media(item, key, story)
        media: List[Tuple[str, str]] = []
        side: List[Tuple[str, str]] = []
        for path in new:
            media_id = f"{key}_{indexes[path]}" if path in indexes else key
            if media_id in self.known and path in indexes:
                # Saved by an earlier run that did not finish this carousel.
                if path in self.written:
                    _remove(path)
                continue
            expected = wanted.get(media_id)
            kind = common.VIDEO if expected else common.PHOTO
            if expected is not None and common.media_type_for(path) == kind:
                media.append((path, media_id))
            else:
                side.append((path, media_id))
        present = {media_id for _, media_id in media}
        missing = [media_id for media_id in wanted if media_id not in present and media_id not in self.known]
        reported = []
        for path, media_id in media:
            self.job.file_saved(path, media_id)
            reported.append(path)
        if complete:
            for path, media_id in side:
                if media_id not in missing:
                    self.job.side_file_saved(path, media_id)
                    reported.append(path)
        return reported, missing

    def _carousel_indexes(self, post: Any, paths: List[str]) -> Dict[str, int]:
        """Media file path -> 1-based position in the carousel."""
        base = os.path.basename(self.loader.format_filename(post, target=self.target_name))
        by_stem: Dict[str, int] = {}
        if "{filename}" in base:
            # Such files are named after their URL instead of being numbered.
            for number, node in enumerate(post.get_sidecar_nodes(), start=1):
                for url in (node.display_url, node.video_url):
                    if url:
                        name = os.path.splitext(os.path.basename(urlsplit(url).path))[0]
                        by_stem[base.replace("{filename}", name)] = number
        else:
            by_stem = {f"{base}_{number}": number for number in range(1, post.mediacount + 1)}
        found = {}
        for path in paths:
            stem = os.path.splitext(os.path.basename(path))[0]
            if common.media_type_for(path) != common.OTHER and stem in by_stem:
                found[path] = by_stem[stem]
        return found

    def _discard(self, before: Set[str], keep: Iterable[str]) -> None:
        """Delete media of an unfinished item. Only touches files this loader wrote."""
        for path in self.written:
            if path not in before and path not in keep:
                _remove(path)

    # -- decisions --

    def _wants(self, is_video: bool) -> bool:
        return bool(self.loader.download_videos if is_video else self.loader.download_pictures)

    def _has_wanted_media(self, item: Any, story: bool) -> bool:
        if self.loader.download_pictures and self.loader.download_videos:
            return True  # listing a carousel's media can cost a request
        if story:
            return self._wants(item.is_video)
        return any(self._wants(is_video) for is_video in item.get_is_videos())

    def _is_known(self, item: Any, key: str, story: bool) -> bool:
        if story or item.typename != "GraphSidecar":
            return key in self.known
        wanted = self._wanted_media(item, key, story)
        return bool(wanted) and wanted.keys() <= self.known


def skip_known_lookups(iterator: Any, known: frozenset) -> Any:
    """Let a NodeIterator pass over saved posts without requesting each one's details.

    Reels, and all posts when logged out, cost one request each just to be listed, so repeating a
    download of a large profile would run into the rate limit before reaching anything new.
    """
    wrap = getattr(iterator, "_node_wrapper", None)
    if wrap is None or not known:
        return iterator

    def wrapper(node: Dict[str, Any]) -> Any:
        code = node.get("code") or node.get("shortcode") or (node.get("media") or {}).get("code")
        if code in known and not any(f"{code}_{n}" in known for n in range(1, _MAX_CAROUSEL + 1)):
            return _KnownPost(code)
        return wrap(node)

    iterator._node_wrapper = wrapper
    iterator._is_first = None  # compares dates, which _KnownPost lacks; only used to resume an iterator
    return iterator


# -- targets -----------------------------------------------------------------

class _Run:
    """State shared by the target handlers of one job."""

    def __init__(self, request: Dict[str, Any], job: common.Job, loader: Any, written: List[str],
                 logged_in: bool, post_filter: Optional[Callable[[Any], bool]],
                 story_filter: Optional[Callable[[Any], bool]]) -> None:
        self.request = request
        self.target = request["target"]
        self.options = request["options"]
        self.limit: Optional[int] = request["choices"].get("limit")
        self.since = common.since_datetime(request["choices"])
        self.job = job
        self.loader = loader
        self.written = written
        self.logged_in = logged_in
        self.post_filter = post_filter
        self.story_filter = story_filter

    def downloader(self, owner: Optional[str], target_name: str) -> ItemDownloader:
        """Prepare the target folder and return the downloader that fills it."""
        folder = common.target_folder(self.request, owner)
        # The pattern is a format string.
        self.loader.dirname_pattern = folder.replace("{", "{{").replace("}", "}}")
        kind = self.target["type"]
        # Only a profile's sections are in a strict order that makes stopping early safe.
        options = {**self.options, "stop_at_saved": self.options.get("stop_at_saved") and kind == "profile"}
        return ItemDownloader(self.loader, self.job, options, self.request.get("known_ids") or (), folder,
                              target_name, self.logged_in, self.written, listing=kind in ("profile", "hashtag"))

    # -- profile --

    def profile(self) -> None:
        requested = self.request["choices"].get("sections") or ()
        sections = [name for name in _SECTION_ORDER if name in requested]
        profile = ig_profile.fetch_profile(self.loader, self.target["username"])
        username = profile.username
        self._require_access(profile)
        total = None
        # With a date or filter there is no telling how many posts will match.
        if "posts" in sections and self.since is None and self.post_filter is None:
            total = _expected_posts(profile, self.limit)
        self.job.started("profile", username, None, total)
        downloader = self.downloader(username, username)
        if self.options.get("profile_picture"):
            self._profile_picture(profile, downloader)
        for section in sections:
            self.job.check_cancelled()
            self.job.set_section(section)
            if section in _LOGIN_SECTIONS and not self.logged_in:
                self.job.item_failed(section, common.UNSUPPORTED, "Needs login")
                continue
            try:
                getattr(self, "_section_" + section)(profile, downloader)
            except (common.Cancelled, common.EngineError):
                raise
            except Exception as exc:
                downloader.fail(section, exc)
        downloader.raise_if_nothing_saved()

    def _require_access(self, profile: Any) -> None:
        """Instagram answers with empty lists, not errors, for private accounts one does not follow."""
        own = self.logged_in and profile.username == (self.loader.context.username or "").lower()
        if profile.is_private and not own and not profile.followed_by_viewer:
            raise common.EngineError(common.PRIVATE, f"{profile.username} is private and not followed")

    def _profile_picture(self, profile: Any, downloader: ItemDownloader) -> None:
        if "profile_pic" in downloader.known:
            return
        before = common.snapshot_files(downloader.folder)
        try:
            self.loader.download_profilepic(profile)
        except common.Cancelled:
            raise
        except Exception as exc:
            error = classify(exc, self.logged_in)
            self.job.item_failed("profile_pic", error.code, error.detail)
            return
        for path in common.list_new_files(downloader.folder, before):
            self.job.file_saved(path, "profile_pic")

    def _countable(self, posts: Any, downloader: ItemDownloader, pinned: int, patience: int = 1) -> None:
        if self.since is None and self.post_filter is None:
            posts = skip_known_lookups(posts, downloader.known)
        downloader.download(posts, limit=self.limit, since=self.since, accept=self.post_filter, pinned=pinned,
                            patience=patience)

    def _section_posts(self, profile: Any, downloader: ItemDownloader) -> None:
        self._countable(profile.get_posts(), downloader, _MAX_PINNED)

    def _section_reels(self, profile: Any, downloader: ItemDownloader) -> None:
        self._countable(profile.get_reels(), downloader, _MAX_PINNED)

    def _section_tagged(self, profile: Any, downloader: ItemDownloader) -> None:
        self._countable(profile.get_tagged_posts(), downloader, 0)

    def _section_stories(self, profile: Any, downloader: ItemDownloader) -> None:
        for story in self.loader.get_stories([profile.userid]):
            items = list(story.get_items())
            self._add_to_total(len(items))
            downloader.download(items, story=True, since=self.since, accept=self.story_filter)

    def _section_highlights(self, profile: Any, downloader: ItemDownloader) -> None:
        for highlight in self.loader.get_highlights(profile):
            self.job.check_cancelled()
            try:
                items = list(highlight.get_items())
            except (common.Cancelled, common.EngineError):
                raise
            except Exception as exc:
                downloader.fail(highlight.title or "highlight", exc)
                continue
            self._add_to_total(len(items))
            downloader.download(items, story=True, since=self.since, accept=self.story_filter, newest_first=False)

    def _add_to_total(self, count: int) -> None:
        if self.job.total is not None:
            self.job.set_total(self.job.total + count)

    # -- other targets --

    def post(self) -> None:
        from instaloader import Post

        post = Post.from_shortcode(self.loader.context, self.target["shortcode"])
        owner = post.owner_username.lower() or self.target.get("owner")
        self.job.started(self.target["type"], owner, _title(post.caption), 1)
        downloader = self.downloader(owner, owner or "posts")
        # The user picked this very post, so the choices and filters for profiles do not apply.
        downloader.download([post])
        downloader.raise_if_nothing_saved()

    reel = post

    def story(self) -> None:
        profile = ig_profile.fetch_profile(self.loader, self.target["username"])
        self._require_access(profile)
        username = profile.username
        items = [item for story in self.loader.get_stories([profile.userid]) for item in story.get_items()]
        story_id = self.target.get("storyId")
        if story_id:
            items = [item for item in items if str(item.mediaid) == str(story_id)]
        if not items:
            raise common.EngineError(common.NOT_FOUND, f"No current story of {username}")
        self.job.started("story", username, None, len(items))
        self.job.set_section("stories")
        downloader = self.downloader(username, username)
        downloader.download(items, story=True, accept=None if story_id else self.story_filter)
        downloader.raise_if_nothing_saved()

    def highlight(self) -> None:
        highlight = load_highlight(self.loader.context, self.target["highlightId"])
        username = highlight.owner_username
        items = list(highlight.get_items())
        self.job.started("highlight", username, highlight.title or None, len(items))
        self.job.set_section("highlights")
        downloader = self.downloader(username, username)
        downloader.download(items, story=True, accept=self.story_filter, newest_first=False)
        downloader.raise_if_nothing_saved()

    def hashtag(self) -> None:
        from instaloader import Hashtag
        from instaloader.exceptions import QueryReturnedBadRequestException, QueryReturnedNotFoundException

        hashtag = Hashtag.from_name(self.loader.context, self.target["tag"])
        try:
            posts: Iterator[Any] = hashtag.get_posts_resumable()
        except (KeyError, TypeError, QueryReturnedBadRequestException, QueryReturnedNotFoundException):
            # The GraphQL listing is not available for every tag; this one uses the app's API.
            posts = hashtag.get_posts()
        name = "#" + self.target["tag"]
        self.job.started("hashtag", None, name, self.limit if self.since is None and self.post_filter is None
                         else None)
        self.job.set_section("posts")
        downloader = self.downloader(None, name)
        self._countable(posts, downloader, pinned=0, patience=_HASHTAG_PATIENCE)
        downloader.raise_if_nothing_saved()


def _expected_posts(profile: Any, limit: Optional[int]) -> Optional[int]:
    try:
        count = profile.mediacount
    except (KeyError, TypeError):
        return None
    if count is None:
        return None
    return count if limit is None else min(count, limit)


def _title(caption: Optional[str]) -> Optional[str]:
    return " ".join((caption or "").split())[:80] or None


def load_highlight(context: Any, highlight_id: str) -> Any:
    """A Highlight from its id alone; Instaloader can only list the highlights of a profile."""
    from instaloader import Highlight, Profile

    highlight = Highlight(context, {"id": highlight_id, "title": ""})
    try:
        highlight._fetch_iphone_struct()
        struct = highlight._iphone_struct_ or {}
        user = struct["user"]
        owner = {"id": str(user["pk"]), "username": user["username"]}
    except (KeyError, TypeError):
        raise common.EngineError(common.NOT_FOUND, f"Highlight {highlight_id} is not available") from None
    highlight._node["title"] = struct.get("title") or ""
    highlight._owner_profile = Profile(context, owner)
    return highlight


# -- protocol ----------------------------------------------------------------

def _require_login(target: Dict[str, Any], choices: Dict[str, Any], logged_in: bool) -> None:
    if logged_in:
        return
    sections = choices.get("sections") or ()
    if target["type"] in _LOGIN_TARGETS or (
            target["type"] == "profile" and sections and all(section in _LOGIN_SECTIONS for section in sections)):
        raise common.EngineError(common.LOGIN_REQUIRED, "Instagram only shows this to logged-in accounts")


def _compile_filter(expression: Optional[str], item_type: type) -> Optional[Callable[[Any], bool]]:
    try:
        return ig_filters.compile_filter(expression, item_type)
    except ig_filters.FilterError as exc:
        raise common.EngineError(common.INVALID_FILTER, str(exc)) from None


def _run(request: Dict[str, Any], job: common.Job, logged_in: bool) -> None:
    from instaloader import Post, StoryItem

    options = request["options"]
    _require_login(request["target"], request["choices"], logged_in)
    post_filter = _compile_filter(options.get("post_filter"), Post)
    story_filter = _compile_filter(options.get("story_filter"), StoryItem)
    loader = build_loader(options, job, logged_in)
    written: List[str] = []
    try:
        make_cancellable(loader, job, written)
        apply_session(loader, request.get("session"))
        if request["target"]["type"] == "link":
            target = follow_link(loader.context._session, request["target"]["url"], job, logged_in)
            _require_login(target, request["choices"], logged_in)
            request = {**request, "target": target}
        kind = request["target"]["type"]
        if kind not in ("profile", "post", "reel", "story", "highlight", "hashtag"):
            raise common.EngineError(common.UNSUPPORTED, f"Unknown target type {kind}")
        getattr(_Run(request, job, loader, written, logged_in, post_filter, story_filter), kind)()
    finally:
        loader.close()
    done = job.saved + job.skipped + job.failed
    if job.total is not None and job.total != done:
        job.set_total(done)  # the section ended early, or listed fewer items than announced


def run(request: Dict[str, Any], job: common.Job) -> None:
    logged_in = common.is_logged_in(request.get("session"))
    try:
        _run(request, job, logged_in)
    except (common.Cancelled, common.EngineError):
        raise
    except Exception as exc:
        raise classify(exc, logged_in) from exc
    job.finished()


def resolve(target: Dict[str, Any], session: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    try:
        return _resolve(target, session)
    except Exception:  # best effort by contract
        return None


def _resolve(target: Dict[str, Any], session: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    kind = target["type"]
    logged_in = common.is_logged_in(session)
    if kind == "story":
        return {"type": "story", "owner": target["username"]}
    if kind == "hashtag" or (kind == "highlight" and not logged_in):
        return None
    job = common.Job(lambda _event: None, threading.Event())
    loader = build_loader({"max_attempts": 1, "timeout_seconds": _RESOLVE_TIMEOUT_SECONDS}, job, logged_in)
    try:
        loader.context.sleep = False
        # Otherwise a better avatar costs an extra request.
        loader.context.iphone_support = kind == "highlight"
        apply_session(loader, session)
        if kind == "link":
            resolved = follow_link(loader.context._session, target["url"], job)
            preview = None
            if resolved["type"] in ("profile", "post", "reel"):
                try:
                    preview = _preview(loader, resolved)
                except Exception:  # the resolved address alone is already useful
                    preview = None
            preview = preview or {"type": resolved["type"],
                                  "owner": resolved.get("owner") or resolved.get("username")}
            return {**preview, "resolved_url": target_url(resolved)}
        return _preview(loader, target)
    finally:
        loader.close()


def _preview(loader: Any, target: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    kind = target["type"]
    if kind == "profile":
        return ig_profile.profile_preview(loader, target["username"])
    if kind in ("post", "reel"):
        from instaloader import Post

        post = Post.from_shortcode(loader.context, target["shortcode"])
        return {"type": kind, "owner": post.owner_username or target.get("owner"), "title": _title(post.caption)}
    if kind == "highlight":
        highlight = load_highlight(loader.context, target["highlightId"])
        return {"type": kind, "owner": highlight.owner_username, "title": highlight.title or None}
    return None


def version() -> str:
    import instaloader

    return instaloader.__version__


def validate_filter(expression: str, story: bool) -> Optional[str]:
    if not (expression or "").strip():
        return None
    from instaloader import Post, StoryItem

    return ig_filters.validate(expression, StoryItem if story else Post)


def self_check() -> None:
    """Touch everything this adapter uses from the package, so that an incompatible update is found
    before a download needs it. Raises when something is missing."""
    import instaloader
    from instaloader import Hashtag, Highlight, Post, Profile, StoryItem, exceptions
    from instaloader.instaloadercontext import InstaloaderContext

    for owner, names in (
        (instaloader.Instaloader, ("download_post", "download_storyitem", "download_profilepic", "format_filename",
                                   "get_stories", "get_highlights", "test_login")),
        (instaloader.RateController, ("sleep", "handle_429", "wait_before_query")),
        (InstaloaderContext, ("load_session", "write_raw", "do_sleep")),
        (Post, ("from_shortcode", "get_is_videos", "get_sidecar_nodes", "typename", "mediacount")),
        (Profile, ("from_username", "get_posts", "get_reels", "get_tagged_posts", "_normalize_profile_data")),
        (StoryItem, ("mediaid", "is_video")),
        (Hashtag, ("from_name", "get_posts_resumable")),
        (Highlight, ("get_items", "_fetch_iphone_struct")),
        (exceptions, ("QueryReturnedNotFoundException", "QueryReturnedBadRequestException")),
    ):
        for name in names:
            getattr(owner, name)
