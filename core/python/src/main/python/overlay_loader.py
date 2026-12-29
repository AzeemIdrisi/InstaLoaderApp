"""Puts engine packages downloaded from PyPI ahead of the ones shipped in the app.

Layout written by the Kotlin updater (EngineOverlayStore):

    <engines_dir>/<wire_name>/current            text file holding the active version
    <engines_dir>/<wire_name>/BAD                present when the active version failed to import
    <engines_dir>/<wire_name>/<version>/         an unpacked wheel; contains <wire_name>/__init__.py
    <engines_dir>/<wire_name>/<version>/overlay.json

This module must stay importable with nothing but the standard library, and must be imported
before any engine package so that sys.path is final by the time engines are loaded.
"""

from __future__ import annotations

import importlib
import os
import re
import sys
from typing import Callable, Dict, List, Optional, Tuple

#: Wire names double as the top-level package names of the engines.
KNOWN_ENGINES = ("instaloader", "gallery_dl", "yt_dlp")

POINTER_FILE = "current"
BAD_MARKER = "BAD"
MANIFEST_FILE = "overlay.json"

#: wire name -> overlay directory that install() put on sys.path in this process.
_loaded: Dict[str, str] = {}
#: Directory given to install().
_engines_dir: Optional[str] = None


def _read_pointer(engine_dir: str) -> Optional[str]:
    try:
        with open(os.path.join(engine_dir, POINTER_FILE), "r", encoding="utf-8") as handle:
            version = handle.read(200).strip()
    except (OSError, UnicodeDecodeError):
        return None
    if not version or version.startswith(".") or any(ch in version for ch in "/\\\0"):
        return None
    return version


def overlay_path(engines_dir: str, wire_name: str) -> Optional[str]:
    """Directory of the active overlay for one engine, or None when there is no usable one."""
    if wire_name not in KNOWN_ENGINES:
        return None
    engine_dir = os.path.join(engines_dir, wire_name)
    if os.path.exists(os.path.join(engine_dir, BAD_MARKER)):
        return None
    version = _read_pointer(engine_dir)
    if version is None:
        return None
    path = os.path.join(engine_dir, version)
    if not os.path.isfile(os.path.join(path, MANIFEST_FILE)):
        return None
    if not os.path.isfile(os.path.join(path, wire_name, "__init__.py")):
        return None
    return path


def _version_tuple(version: str) -> Optional[Tuple[Tuple[int, ...], int]]:
    """(release segments, post-release number) of a final version, or None for anything else."""
    release, post = version, 0
    match = re.fullmatch(r"(.+?)\.post(\d+)", version)
    if match:
        release, post = match[1], int(match[2]) + 1
    parts = release.split(".")
    if not all(part.isascii() and part.isdigit() for part in parts):
        return None
    numbers = [int(part) for part in parts]
    while numbers and numbers[-1] == 0:
        numbers.pop()
    return tuple(numbers), post


def _built_in_version(wire_name: str) -> Optional[str]:
    """Version shipped in the app. Only meaningful before any overlay is on sys.path."""
    try:
        from importlib import metadata
        return metadata.version(wire_name.replace("_", "-"))
    except Exception:
        return None


def _is_outdated(path: str, built_in: Optional[str]) -> bool:
    """True when an app update brought an engine at least as new as the downloaded one."""
    if not built_in:
        return False
    ours = _version_tuple(os.path.basename(path))
    theirs = _version_tuple(built_in)
    return ours is not None and theirs is not None and ours <= theirs


def install(engines_dir: str) -> List[str]:
    """Prepend every valid overlay to sys.path. Returns the wire names that were loaded.

    An overlay that is not newer than the copy in the app is switched off by removing its
    pointer; the Kotlin side deletes the files later.
    """
    global _engines_dir
    _engines_dir = engines_dir
    built_in = {name: _built_in_version(name) for name in KNOWN_ENGINES} if os.path.isdir(engines_dir) else {}
    loaded: List[str] = []
    for wire_name in KNOWN_ENGINES:
        try:
            path = overlay_path(engines_dir, wire_name)
        except Exception:
            path = None
        if path is None:
            continue
        if _is_outdated(path, built_in.get(wire_name)):
            try:
                os.remove(os.path.join(engines_dir, wire_name, POINTER_FILE))
            except OSError:
                pass
            continue
        if path in sys.path:
            sys.path.remove(path)
        sys.path.insert(0, path)
        _loaded[wire_name] = path
        loaded.append(wire_name)
    if loaded:
        importlib.invalidate_caches()
    return loaded


def _adapter_module(wire_name: str) -> Optional[str]:
    bridge = sys.modules.get("engine_bridge")
    modules = getattr(bridge, "_MODULES", None)
    return modules.get(wire_name) if isinstance(modules, dict) else None


def _forget_modules(wire_name: str) -> None:
    """Drop the engine package and its adapter so the next import starts from scratch."""
    names = [name for name in list(sys.modules) if name == wire_name or name.startswith(wire_name + ".")]
    adapter = _adapter_module(wire_name)
    if adapter:
        names.append(adapter)
    for name in names:
        sys.modules.pop(name, None)


def mark_bad(engines_dir: str, wire_name: str) -> bool:
    """Record that the active overlay of one engine does not work.

    The marker makes install() skip it from the next start on. The overlay is also taken off
    sys.path and its half-imported modules are dropped, so the built-in copy can be imported in
    this process. Returns True when the marker was written.
    """
    if wire_name not in KNOWN_ENGINES:
        return False
    engine_dir = os.path.join(engines_dir, wire_name)
    path = _loaded.pop(wire_name, None)
    active = _read_pointer(engine_dir)
    written = False
    # When another version was installed since Python started, the pointer is about that one, and
    # nothing is known about it yet.
    if active and (path is None or os.path.basename(path) == active):
        try:
            with open(os.path.join(engine_dir, BAD_MARKER), "w", encoding="utf-8") as handle:
                handle.write(active)
            written = True
        except OSError:
            written = False
    if path is not None:
        while path in sys.path:
            sys.path.remove(path)
        _forget_modules(wire_name)
        importlib.invalidate_caches()
    return written


def verify(engines_dir: str, wire_name: str) -> bool:
    """Import the overlay of one engine and the adapter that drives it.

    Returns True when the engine is usable as loaded (or has no overlay). On failure the overlay
    is marked bad and unloaded, and False is returned; the built-in copy is used from then on.
    """
    if wire_name not in _loaded:
        return True
    adapter = _adapter_module(wire_name)
    try:
        importlib.import_module(wire_name)
        if adapter:
            module = importlib.import_module(adapter)
            # The adapters import the engine inside functions, so importing them proves little.
            check = getattr(module, "self_check", None)
            if check is not None:
                check()
        return True
    except ModuleNotFoundError as exc:
        # A missing adapter is a fault of the app, not of the downloaded package.
        if adapter and exc.name == adapter:
            return True
    except Exception:
        pass
    mark_bad(engines_dir, wire_name)
    return False


def report_failure(wire_name: str, exc: BaseException) -> None:
    """Called when a job failed. Drops an overlay whose code does not match its adapter, so the next
    job runs on the built-in copy. Other errors come from Instagram and say nothing about it."""
    if _engines_dir is None or wire_name not in _loaded:
        return
    seen = 0
    current: Optional[BaseException] = exc
    while current is not None and seen < 10:
        mismatch = isinstance(current, ImportError) or (
            isinstance(current, AttributeError) and str(current).startswith(("module '", "type object '")))
        if mismatch:
            mark_bad(_engines_dir, wire_name)
            return
        current = current.__cause__ or current.__context__
        seen += 1


def is_overlay(wire_name: str) -> bool:
    """True when the engine package in use comes from an overlay rather than the app."""
    path = _loaded.get(wire_name)
    if not path:
        return False
    module = sys.modules.get(wire_name)
    if module is None:
        try:
            module = importlib.import_module(wire_name)
        except Exception:
            return False
    origin = getattr(module, "__file__", None)
    if not origin:
        return False
    try:
        return os.path.commonpath([os.path.abspath(origin), os.path.abspath(path)]) == os.path.abspath(path)
    except ValueError:
        return False


def callable_sink(sink) -> Callable[[str], None]:
    """Wrap a Java EventSink so Python code can call it like a function."""
    def emit(payload: str) -> None:
        sink.emit(payload)
    return emit
