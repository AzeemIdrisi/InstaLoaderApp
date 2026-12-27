"""Entry points called from Kotlin (PythonEngineRunner). Thin dispatch only."""

from __future__ import annotations

import importlib
import json
import threading
from typing import Any, Callable, Optional

import overlay_loader
from engines import common

_MODULES = {
    "instaloader": "engines.instaloader_engine",
    "gallery_dl": "engines.gallerydl_engine",
    "yt_dlp": "engines.ytdlp_engine",
}


def _engine(engine_id: str):
    return importlib.import_module(_MODULES[engine_id])


def new_cancel_token() -> threading.Event:
    return threading.Event()


def cancel(token: threading.Event) -> None:
    token.set()


def run(engine_id: str, request_json: str, emit: Callable[[str], None], token: threading.Event) -> None:
    """Run one job to completion. Always ends with exactly one terminal event; never raises."""
    job = common.Job(emit, token)
    logged_in = False
    try:
        request = json.loads(request_json)
        logged_in = common.is_logged_in(request.get("session"))
        module = _engine(engine_id)
    except Exception as exc:  # engine package broken or request malformed
        job.failed_with("engine_start_failed", f"{type(exc).__name__}: {exc}")
        return
    try:
        module.run(request, job)
        job.finished()
    except common.Cancelled:
        job.failed_with(common.CANCELLED)
    except BaseException as exc:  # noqa: BLE001 - every failure must become an event
        if job.cancelled:
            job.failed_with(common.CANCELLED)
            return
        overlay_loader.report_failure(engine_id, exc)
        error = common.classify_exception(exc, logged_in)
        job.failed_with(error.code, error.detail)


def resolve(engine_id: str, target_json: str, session_json: Optional[str]) -> str:
    """Best-effort preview as JSON, or an empty string."""
    try:
        session = json.loads(session_json) if session_json else None
        preview = _engine(engine_id).resolve(json.loads(target_json), session)
        return json.dumps(preview) if preview else ""
    except Exception:
        return ""


def version(engine_id: str) -> str:
    """Engine version, or an empty string when the package cannot be imported."""
    try:
        return str(_engine(engine_id).version())
    except Exception:
        return ""


def validate_filter(expression: str, story: bool) -> str:
    """Empty string when the filter is valid, otherwise a short message."""
    try:
        from engines import instaloader_engine
        return instaloader_engine.validate_filter(expression, story) or ""
    except Exception as exc:
        return f"{type(exc).__name__}: {exc}"


def who_am_i(session_json: str) -> str:
    """JSON {"status": "valid"|"invalid"|"unknown", "username": ..., "avatar_url": ...}."""
    try:
        from engines import account
        return json.dumps(account.who_am_i(json.loads(session_json)))
    except Exception:
        return json.dumps({"status": "unknown"})
