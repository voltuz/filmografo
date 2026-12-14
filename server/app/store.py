"""Settings the control panel can change, kept in SQLite (table `setting`, JSON values).

On the first start they are seeded from the environment (config.settings); after that the panel owns them.
"""
from __future__ import annotations

import hashlib
import hmac
import json
import secrets
import threading
import time
from pathlib import Path

from . import db
from .i18n import t
from .config import settings

KINDS = ("movies", "shows", "extras")  # extras: bonus content, attached to the films (see extras.py)
# Before the control panel, the library folders were mounted at these fixed paths.
LEGACY_ROOTS = {"movies": "/media/movies", "shows": "/media/tv"}
SESSION_DAYS = 30
SESSION_COOKIE = "fg_session"

# Set on every change: the scan scheduler wakes up and re-reads the interval.
changed = threading.Event()

_values: dict = {}
_lock = threading.Lock()


# ---------------------------------------------------------------- storage
def init() -> None:
    """Load the settings (seeding them on first start) and move old /media/* paths to the real NAS paths."""
    global _values
    with db.connect() as con:
        _values = {r["key"]: json.loads(r["value"]) for r in con.execute("SELECT key, value FROM setting")}
    seed = {
        "libraries": [_new_library(str(p), "movies") for p in settings.movie_roots]
                     + [_new_library(str(p), "shows") for p in settings.show_roots],
        "app_token": settings.token,
        "tmdb_token": settings.tmdb_token,
        "language": settings.language,
        "scan_minutes": settings.scan_interval_min,
        "session_secret": secrets.token_hex(32),
        "panel_hash": None,
    }
    for k, v in seed.items():
        if k not in _values:
            put(k, v)
    _migrate_legacy_paths()
    _write_token_file()


def get(key: str, default=None):
    return _values.get(key, default)


def put(key: str, value) -> None:
    with _lock:
        with db.connect() as con:
            con.execute("INSERT INTO setting(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",
                        (key, json.dumps(value)))
        _values[key] = value
    changed.set()


# ---------------------------------------------------------------- simple values
def app_token() -> str:
    return get("app_token") or ""


def tmdb_token() -> str:
    return get("tmdb_token") or ""


def language() -> str:
    return get("language") or "it-IT"


def panel_language() -> str:
    """Language of the control panel's interface ("it" or "en"); the TV app has its own setting."""
    return get("panel_language") or "it"


def scan_minutes() -> int:
    return int(get("scan_minutes") or 0)


def regenerate_app_token() -> str:
    token = secrets.token_hex(24)
    put("app_token", token)
    _write_token_file()
    return token


def _write_token_file() -> None:
    """deploy/install-shield.sh reads the current token from here (the .env copy goes stale after a change)."""
    try:
        f = settings.data_dir / "app_token"
        f.write_text(app_token())
        f.chmod(0o600)
    except OSError:
        pass


# ---------------------------------------------------------------- library folders
def _new_library(path: str, kind: str, enabled: bool = True) -> dict:
    return {"id": secrets.token_hex(4), "path": path.rstrip("/\\") or "/", "kind": kind, "enabled": enabled}


def libraries() -> list[dict]:
    return [dict(lib) for lib in get("libraries", [])]


def library(lib_id: str) -> dict | None:
    return next((lib for lib in libraries() if lib["id"] == lib_id), None)


def roots(kind: str | None = None, enabled_only: bool = True) -> list[Path]:
    return [Path(lib["path"]) for lib in libraries()
            if (kind is None or lib["kind"] == kind) and (lib["enabled"] or not enabled_only)]


def add_library(path: str, kind: str) -> dict:
    if kind not in KINDS:
        raise ValueError(t("tipo non valido"))
    libs = libraries()
    for lib in libs:
        if _overlaps(lib["path"], path):
            raise ValueError(t("si sovrappone a una cartella già presente: {path}", path=lib["path"]))
    lib = _new_library(path, kind)
    put("libraries", libs + [lib])
    return lib


def update_library(lib_id: str, **changes) -> dict:
    libs = libraries()
    lib = next((x for x in libs if x["id"] == lib_id), None)
    if lib is None:
        raise KeyError(lib_id)
    if changes.get("kind") is not None and changes["kind"] not in KINDS:
        raise ValueError(t("tipo non valido"))
    lib.update({k: v for k, v in changes.items() if k in ("kind", "enabled") and v is not None})
    put("libraries", libs)
    return lib


def remove_library(lib_id: str) -> None:
    libs = libraries()
    if not any(x["id"] == lib_id for x in libs):
        raise KeyError(lib_id)
    put("libraries", [x for x in libs if x["id"] != lib_id])


def _overlaps(a: str, b: str) -> bool:
    """One folder inside the other (or the same): its files would be scanned twice."""
    a, b = (x.replace("\\", "/").rstrip("/") + "/" for x in (a, b))
    return a.startswith(b) or b.startswith(a)


def _migrate_legacy_paths() -> None:
    """Rewrite /media/movies/... and /media/tv/... to the real NAS folders, keeping every id (and so progress,
    chosen versions, lists and match fixes). Runs on every start; does nothing once migrated."""
    libs = libraries()
    for kind, old in LEGACY_ROOTS.items():
        new = next((lib["path"] for lib in libs if lib["kind"] == kind and lib["path"] != old), None)
        if new is None:
            continue
        with db.connect() as con:
            for table in ("file", "sub_file", "override"):
                con.execute(f"UPDATE OR IGNORE {table} SET path = ? || substr(path, ?) WHERE path LIKE ?",
                            (new, len(old) + 1, old + "/%"))
        for lib in libs:  # a folder still stored under the old mount point
            if lib["path"] == old:
                lib["path"] = new
    if libs != libraries():
        # Duplicates appear if the old mount was stored next to the new one; keep the first of each path.
        seen: set[str] = set()
        put("libraries", [lib for lib in libs if not (lib["path"] in seen or seen.add(lib["path"]))])


# ---------------------------------------------------------------- panel password + sessions
def has_password() -> bool:
    return bool(get("panel_hash"))


def set_password(password: str) -> None:
    salt = secrets.token_bytes(16)
    rounds = 200_000
    digest = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, rounds)
    put("panel_hash", f"pbkdf2_sha256${rounds}${salt.hex()}${digest.hex()}")


def check_password(password: str) -> bool:
    stored = get("panel_hash")
    if not stored:
        return False
    try:
        _, rounds, salt, digest = stored.split("$")
        got = hashlib.pbkdf2_hmac("sha256", password.encode(), bytes.fromhex(salt), int(rounds))
    except ValueError:
        return False
    return hmac.compare_digest(got.hex(), digest)


def _sign(expires: int) -> str:
    # The password hash is part of the message: changing the password logs every browser out.
    msg = f"{expires}|{get('panel_hash')}".encode()
    return hmac.new(bytes.fromhex(get("session_secret")), msg, hashlib.sha256).hexdigest()


def new_session() -> tuple[str, int]:
    expires = int(time.time()) + SESSION_DAYS * 86400
    return f"{expires}.{_sign(expires)}", SESSION_DAYS * 86400


def valid_session(cookie: str | None) -> bool:
    if not cookie or not has_password():
        return False
    try:
        expires_s, sig = cookie.split(".", 1)
        expires = int(expires_s)
    except ValueError:
        return False
    return expires > time.time() and hmac.compare_digest(sig, _sign(expires))
