"""Walk the library folders, probe new/changed files, match them to TMDB."""
from __future__ import annotations

import logging
import os
import threading
import time
from collections import deque
from concurrent.futures import Future, ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable, Iterable, Iterator, TypeVar

from . import db, extras, naming, probe, store
from .tmdb import TMDB, client as tmdb_client

log = logging.getLogger("filmografo.scan")
RETRY_UNMATCHED_S = 7 * 24 * 3600
# ffprobe runs this many at a time. Measured on the NAS (4 cores, shared with Plex and Jellyfin): 2 halves the
# time of a full scan's probing; 3 or 4 are no faster.
PROBE_WORKERS = 2

T = TypeVar("T")


def probe_ahead(items: Iterable[T], path_of: Callable[[T], Path | None]) -> Iterator[tuple[T, Future | None]]:
    """Yield the items in order, each with its ffprobe already running on a worker thread (None when path_of
    says it needs no probe). Only a few run ahead of the consumer, which does all the database work."""
    with ThreadPoolExecutor(PROBE_WORKERS, thread_name_prefix="probe") as ex:
        window: deque[tuple[T, Future | None]] = deque()
        for item in items:
            path = path_of(item)
            window.append((item, ex.submit(probe.run_ffprobe, path) if path is not None else None))
            if len(window) > PROBE_WORKERS * 2:
                yield window.popleft()
        while window:
            yield window.popleft()


@dataclass
class ScanStatus:
    running: bool = False
    started_at: float | None = None
    finished_at: float | None = None
    files_seen: int = 0
    files_probed: int = 0
    errors: list[str] = field(default_factory=list)
    phase: str = "idle"
    scan_id: int = 0  # bumped when a scan starts
    # Items this scan added to the library (set when it finishes).
    new_movies: int = 0
    new_shows: int = 0
    new_episodes: int = 0
    files_total: int = 0  # video files found in discovery: files_seen / files_total is the progress
    full: bool = False
    library: str | None = None  # path, when only one folder is scanned
    next_at: float | None = None  # next automatic scan


status = ScanStatus()
_lock = threading.Lock()


# ---------------------------------------------------------------- discovery
def _walk_videos(folder: Path) -> list[Path]:
    out: list[Path] = []
    for dirpath, dirnames, filenames in os.walk(folder):
        dirnames[:] = [d for d in dirnames if not naming.is_hidden(d) and d.lower() not in naming.EXTRA_DIRS]
        for name in filenames:
            p = Path(dirpath) / name
            if not naming.is_hidden(name) and naming.is_video(p):
                out.append(p)
    return out


def discover_movies(root: Path) -> list[tuple[Path, Path | None]]:
    found: list[tuple[Path, Path | None]] = []
    for entry in sorted(root.iterdir()):
        if naming.is_hidden(entry.name):
            continue
        if entry.is_file() and naming.is_video(entry):
            found.append((entry, None))
        elif entry.is_dir():
            found.extend((v, entry) for v in _walk_videos(entry))
    return found


def discover_episodes(root: Path) -> list[tuple[Path, Path]]:
    found: list[tuple[Path, Path]] = []
    for entry in sorted(root.iterdir()):
        if naming.is_hidden(entry.name):
            continue
        if entry.is_dir():
            found.extend((v, entry) for v in _walk_videos(entry))
        elif entry.is_file() and naming.is_video(entry):
            found.append((entry, root))
    return found


def sidecars(video: Path) -> list[Path]:
    folder = video.parent
    siblings = [p for p in folder.iterdir() if p.is_file()]
    videos_here = [p for p in siblings if naming.is_video(p)]
    candidates = [p for p in siblings if p.suffix.lower() in naming.SUB_EXTS]
    for sub_dir in ("Subs", "subs", "Sub", "Sottotitoli"):
        d = folder / sub_dir
        if d.is_dir():
            nested = d / video.stem  # Subs/<episode name>/*.srt layout
            src = nested if nested.is_dir() else d
            candidates += [p for p in src.iterdir() if p.is_file() and p.suffix.lower() in naming.SUB_EXTS]
    if len(videos_here) <= 1:
        return candidates
    return [p for p in candidates if p.stem.startswith(video.stem)]


# ---------------------------------------------------------------- matching
class Matcher:
    """Caches TMDB lookups for the duration of one scan; `con` is set per file."""

    def __init__(self, tmdb: TMDB):
        self.con = None
        self.tmdb = tmdb
        self._search: dict[tuple, int | None] = {}
        self._seasons: dict[tuple[int, int], dict] = {}
        self._shows: dict[int, dict | None] = {}
        self._movies: dict[int, dict | None] = {}
        with db.connect() as con:
            self._overrides = {r["path"]: r["tmdb_id"] for r in con.execute("SELECT path, tmdb_id FROM override")}

    def _override(self, path: Path) -> int | None:
        for p in (path, *path.parents):
            if str(p) in self._overrides:
                return self._overrides[str(p)]
        return None

    def _find(self, kind: str, candidates: list[tuple[str, int | None]]) -> int | None:
        key = (kind, tuple((naming.normalize(t), y) for t, y in candidates))
        if key not in self._search:
            self._search[key] = self.tmdb.match(kind, candidates)
        return self._search[key]

    def _upsert(self, type_: str, key: str, fields: dict, parent_id: int | None = None) -> int:
        row = self.con.execute("SELECT id FROM item WHERE type=? AND match_key=?", (type_, key)).fetchone()
        cols = {k: v for k, v in fields.items() if v is not None}
        for k in ("genres", "directors"):
            if k in cols:
                cols[k] = db.dumps(cols[k])
        if "cast" in cols:
            cols["cast_json"] = db.dumps(cols.pop("cast"))
        if "crew" in cols:
            cols["crew_json"] = db.dumps(cols.pop("crew"))
        if "title" in cols:
            cols["sort_title"] = naming.sort_title(cols["title"])
        if row:
            if cols:
                sets = ", ".join(f"{k}=?" for k in cols)
                self.con.execute(f"UPDATE item SET {sets} WHERE id=?", (*cols.values(), row["id"]))
            return row["id"]
        cols.setdefault("title", key)
        cols.setdefault("sort_title", naming.sort_title(cols["title"]))
        cols.update(type=type_, match_key=key, parent_id=parent_id, added_at=time.time())
        names = ", ".join(cols)
        cur = self.con.execute(f"INSERT INTO item({names}) VALUES ({', '.join('?' * len(cols))})", tuple(cols.values()))
        return cur.lastrowid

    def movie(self, path: Path, folder: Path | None) -> int:
        parsed = naming.parse_movie(path, folder)
        tmdb_id = self._override(path) or self._find("movie", parsed.candidates)
        if tmdb_id and tmdb_id not in self._movies:
            self._movies[tmdb_id] = self.tmdb.movie(tmdb_id)
        meta = self._movies.get(tmdb_id) if tmdb_id else None
        if meta is None:
            tmdb_id = None
        key = f"tmdb:{tmdb_id}" if tmdb_id else f"name:{naming.normalize(parsed.title)}|{parsed.year or ''}"
        fields = dict(meta or {"title": parsed.title, "year": parsed.year})
        fields["meta_at"] = time.time() if self.tmdb.enabled else None
        item_id = self._upsert("movie", key, fields)
        if parsed.criterion:
            self.con.execute("UPDATE item SET criterion=1 WHERE id=?", (item_id,))
        return item_id

    def episode(self, path: Path, show_folder: Path) -> int | None:
        parsed = naming.parse_episode(path, show_folder)
        if parsed is None:
            return None
        tmdb_id = self._override(path) or self._find("show", [(parsed.title, parsed.year), (parsed.title, None)])
        if tmdb_id and tmdb_id not in self._shows:
            self._shows[tmdb_id] = self.tmdb.show(tmdb_id)
        meta = self._shows.get(tmdb_id) if tmdb_id else None
        if meta is None:
            tmdb_id = None
        show_key = f"tmdb:{tmdb_id}" if tmdb_id else f"name:{naming.normalize(parsed.title)}"
        show_fields = dict(meta or {"title": parsed.title})
        show_fields["meta_at"] = time.time() if self.tmdb.enabled else None
        show_id = self._upsert("show", show_key, show_fields)

        ep_fields: dict = {"title": f"Episodio {parsed.episode}", "season": parsed.season, "episode": parsed.episode}
        if tmdb_id:
            skey = (tmdb_id, parsed.season)
            if skey not in self._seasons:
                self._seasons[skey] = self.tmdb.season(tmdb_id, parsed.season)
            ep_meta = self._seasons[skey].get(parsed.episode)
            if ep_meta:
                ep_fields.update({k: v for k, v in ep_meta.items() if v})
        ep_fields["meta_at"] = show_fields["meta_at"]
        return self._upsert("episode", f"{show_id}:{parsed.season}:{parsed.episode}", ep_fields, parent_id=show_id)


# ---------------------------------------------------------------- scan
def scan(full: bool = False, library_id: str | None = None, trigger: str = "manual") -> None:
    """Scan every enabled folder, or just one (library_id). Returns at once if a scan is already running."""
    if not _lock.acquire(blocking=False):
        log.info("scan already running")
        return
    lib = store.library(library_id) if library_id else None
    try:
        status.running, status.started_at, status.errors = True, time.time(), []
        status.files_seen = status.files_probed = status.files_total = 0
        status.new_movies = status.new_shows = status.new_episodes = 0
        status.full, status.library = full, lib["path"] if lib else None
        status.scan_id += 1
        log.info("scan started (%s%s%s)", trigger, ", full" if full else "", f", {lib['path']}" if lib else "")
        _scan(full, [lib] if lib else None)
        _count_new(status.started_at)
    except Exception as e:  # keep the scheduler alive
        log.exception("scan failed")
        status.errors.append(f"scan: {e}")
    finally:
        status.running, status.finished_at, status.phase = False, time.time(), "idle"
        _log_scan(trigger)
        _lock.release()


def _log_scan(trigger: str) -> None:
    try:
        with db.connect() as con:
            con.execute(
                "INSERT INTO scan_log(started_at, finished_at, trigger, full, library, files_seen, files_probed, "
                "new_movies, new_shows, new_episodes, errors) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                (status.started_at, status.finished_at, trigger, int(status.full), status.library, status.files_seen,
                 status.files_probed, status.new_movies, status.new_shows, status.new_episodes,
                 db.dumps(status.errors[:50])))
            con.execute("DELETE FROM scan_log WHERE id NOT IN (SELECT id FROM scan_log ORDER BY id DESC LIMIT 200)")
    except Exception:
        log.exception("could not record the scan")


def _healthy(root: Path) -> bool:
    try:
        return root.is_dir() and any(True for _ in root.iterdir())
    except OSError:
        return False


def _scan(full: bool, only: list[dict] | None = None) -> None:
    tmdb = tmdb_client()
    work: list[tuple[str, Path, Path | None]] = []
    extra_work: list[tuple[Path, list[Path]]] = []
    extra_roots: list[Path] = []
    healthy_roots: list[Path] = []
    status.phase = "discovery"
    libs = only if only is not None else [lib for lib in store.libraries() if lib["enabled"]]
    for lib in libs:
        root = Path(lib["path"])
        if not _healthy(root):
            # A folder that is offline or empty (unmounted share, NAS still booting) must not hide the library.
            log.warning("folder %s missing or empty; skipping", root)
            continue
        healthy_roots.append(root)
        if lib["kind"] == "movies":
            # A season pack dropped into the movie folder is still a show.
            work += [("episode" if naming.looks_like_episode(p) else "movie", p, f) for p, f in discover_movies(root)]
        elif lib["kind"] == "shows":
            work += [("episode", p, f) for p, f in discover_episodes(root)]
        elif lib["kind"] == "extras":
            extra_roots.append(root)
            extra_work += extras.discover(root)
    status.files_total = len(work) + sum(len(files) for _, files in extra_work)

    status.phase = "probing"
    matcher = Matcher(tmdb)
    seen: set[str] = set()
    with db.connect() as con:
        known = {r["path"]: r for r in con.execute(
            "SELECT f.id, f.path, f.size, f.mtime, f.item_id, f.missing, f.info IS NOT NULL AS has_info, "
            "i.tmdb_id, i.meta_at FROM file f LEFT JOIN item i ON i.id = f.item_id")}
    # Decide first (stat only), so the files to probe can be probed ahead, a few at a time.
    todo: list[tuple[str, Path, Path | None, os.stat_result, object, bool]] = []
    back: list[int] = []  # unchanged files that were marked missing
    for kind, path, folder in work:
        spath = str(path)
        seen.add(spath)
        try:
            st = path.stat()
        except OSError as e:
            status.files_seen += 1
            status.errors.append(f"{path.name}: {e}")
            continue
        row = known.get(spath)
        changed = row is None or row["size"] != st.st_size or abs(row["mtime"] - st.st_mtime) > 1 or not row["has_info"]
        retry_match = row is not None and row["item_id"] is not None and row["tmdb_id"] is None and tmdb.enabled and (
            row["meta_at"] is None or time.time() - row["meta_at"] > RETRY_UNMATCHED_S)
        if not (full or changed or retry_match or row["item_id"] is None):
            status.files_seen += 1
            if row["missing"]:
                back.append(row["id"])
            continue
        todo.append((kind, path, folder, st, row, full or changed))
    if back:
        with db.connect() as con:
            con.executemany("UPDATE file SET missing=0 WHERE id=?", [(i,) for i in back])
    for (kind, path, folder, st, row, probe_needed), probing in probe_ahead(todo, lambda t: t[1] if t[5] else None):
        status.files_seen += 1
        try:
            _process(kind, path, folder, st, row, probe_needed=probe_needed, matcher=matcher, probing=probing)
        except Exception as e:
            log.exception("failed on %s", path)
            status.errors.append(f"{path.name}: {e}")

    # Bonus content last: it is matched to the films found above.
    status.phase = "extras"
    extras_seen = extras.scan(extras.Context(matcher, extra_roots), extra_work, full, status) if extra_work else set()

    status.phase = "cleanup"
    extras.cleanup(extras_seen, [r for r in healthy_roots if r in extra_roots],
                   store.roots("extras", enabled_only=True), everything=only is None)
    # A file under none of the enabled folders (reachable or not) belongs to a folder that was removed or
    # disabled, so its title disappears. Offline folders are still "configured": their titles stay.
    configured = [_prefix(p) for p in store.roots(enabled_only=True)]
    healthy = [_prefix(p) for p in healthy_roots]
    with db.connect() as con:
        for r in con.execute("SELECT id, path FROM file WHERE missing=0").fetchall():
            if r["path"] in seen:
                continue
            under_scanned = any(r["path"].startswith(p) for p in healthy)
            orphan = only is None and not any(r["path"].startswith(p) for p in configured)
            if under_scanned or orphan:
                con.execute("UPDATE file SET missing=1 WHERE id=?", (r["id"],))
    log.info("scan done: %d files, %d probed, %d errors", status.files_seen, status.files_probed, len(status.errors))


def _prefix(root: Path) -> str:
    return str(root).rstrip("/\\") + os.sep


def _count_new(since: float) -> None:
    with db.connect() as con:
        counts = {r["type"]: r["n"] for r in con.execute(
            "SELECT type, COUNT(*) AS n FROM item WHERE added_at >= ? GROUP BY type", (since,))}
    status.new_movies = counts.get("movie", 0)
    status.new_shows = counts.get("show", 0)
    status.new_episodes = counts.get("episode", 0)


def _process(kind: str, path: Path, folder: Path | None, st: os.stat_result, row, probe_needed: bool,
             matcher: Matcher, probing: Future | None = None) -> None:
    """probing: this file's ffprobe, already started by probe_ahead."""
    info_json = None
    if probe_needed:
        status.files_probed += 1
        data = probing.result() if probing is not None else probe.run_ffprobe(path)
        info_json = db.dumps(probe.summarize(data))
    with db.connect() as con:
        matcher.con = con
        item_id = matcher.movie(path, folder) if kind == "movie" else matcher.episode(path, folder or path.parent)
        now = time.time()
        if row is None:
            cur = con.execute(
                "INSERT INTO file(item_id, path, size, mtime, info, added_at) VALUES (?,?,?,?,?,?)",
                (item_id, str(path), st.st_size, st.st_mtime, info_json, now))
            file_id = cur.lastrowid
        else:
            file_id = row["id"]
            old_item = row["item_id"]
            con.execute(
                "UPDATE file SET item_id=?, size=?, mtime=?, info=COALESCE(?, info), missing=0 WHERE id=?",
                (item_id, st.st_size, st.st_mtime, info_json, file_id))
            if old_item and old_item != item_id:
                _migrate(con, old_item, item_id)
        _store_sidecars(con, file_id, path)


def _migrate(con, old_item: int, new_item: int) -> None:
    """A file moved to a better match: carry progress/lists over, drop the empty old item."""
    if con.execute("SELECT 1 FROM file WHERE item_id=?", (old_item,)).fetchone():
        return
    con.execute("UPDATE OR IGNORE progress SET item_id=? WHERE item_id=?", (new_item, old_item))
    con.execute("UPDATE OR IGNORE list_item SET item_id=? WHERE item_id=?", (new_item, old_item))
    parent = con.execute("SELECT parent_id FROM item WHERE id=?", (old_item,)).fetchone()
    con.execute("DELETE FROM item WHERE id=?", (old_item,))
    if parent and parent["parent_id"] and not con.execute(
            "SELECT 1 FROM item WHERE parent_id=?", (parent["parent_id"],)).fetchone():
        con.execute("DELETE FROM item WHERE id=?", (parent["parent_id"],))


def _store_sidecars(con, file_id: int, video: Path) -> None:
    # Only the files found next to the video: downloaded and uploaded subtitles live in the data folder.
    con.execute("DELETE FROM sub_file WHERE file_id=? AND source='sidecar'", (file_id,))
    for sub in sidecars(video):
        lang, forced, sdh = naming.sidecar_info(sub, video)
        con.execute(
            "INSERT OR REPLACE INTO sub_file(file_id, path, lang, forced, sdh, codec) VALUES (?,?,?,?,?,?)",
            (file_id, str(sub), lang, int(forced), int(sdh), sub.suffix.lower().lstrip(".")))


def item_paths(con, item_id: int) -> list[str]:
    """Every file of a film/episode, or of all the episodes of a series."""
    it = con.execute("SELECT type FROM item WHERE id=?", (item_id,)).fetchone()
    if not it:
        return []
    if it["type"] == "show":
        return [r["path"] for r in con.execute(
            "SELECT f.path FROM file f JOIN item e ON e.id=f.item_id WHERE e.parent_id=?", (item_id,))]
    return [r["path"] for r in con.execute("SELECT path FROM file WHERE item_id=?", (item_id,))]


def set_match(item_id: int, tmdb_id: int) -> int | None:
    """Fix a wrong TMDB match: pin every file of the item to the given TMDB id. None if the item doesn't exist."""
    with db.connect() as con:
        it = con.execute("SELECT type FROM item WHERE id=?", (item_id,)).fetchone()
        if not it:
            return None
        paths = item_paths(con, item_id)
        for p in paths:
            con.execute("INSERT OR REPLACE INTO override(path, type, tmdb_id) VALUES (?,?,?)",
                        (p, "show" if it["type"] in ("show", "episode") else "movie", tmdb_id))
    return rematch(paths)


def rematch(paths: list[str]) -> int:
    """Re-run matching (not probing) for specific files, e.g. after a manual override.

    Uses a fresh TMDB lookup, so it also refreshes the metadata of the items involved."""
    with _lock:
        matcher = Matcher(tmdb_client())
        with db.connect() as con:
            rows = {r["path"]: r for r in con.execute(
                f"SELECT id, path, item_id FROM file WHERE path IN ({','.join('?' * len(paths))})", paths)} if paths else {}
        movie_roots = [_prefix(r) for r in store.roots("movies", enabled_only=False)]
        show_roots = [_prefix(r) for r in store.roots("shows", enabled_only=False)]
        done = 0
        for p, row in rows.items():
            path = Path(p)
            try:
                st = path.stat()
            except OSError:
                continue  # file gone: nothing to match
            is_movie = any(p.startswith(r) for r in movie_roots)
            root = next((Path(r) for r in (movie_roots if is_movie else show_roots) if p.startswith(r)), path.parent)
            rel = path.relative_to(root).parts
            folder = root / rel[0] if len(rel) > 1 else (None if is_movie else root)
            kind = "movie" if is_movie and not naming.looks_like_episode(path) else "episode"
            _process(kind, path, folder, st, row, probe_needed=False, matcher=matcher)
            done += 1
        return done


# ---------------------------------------------------------------- credits backfill
def backfill_credits() -> int:
    """Titles matched before server 1.4.0 have no crew and no TMDB person ids: fetch their credits again.
    Only cast, crew and directors are rewritten; files, matches and images stay as they are."""
    tmdb = tmdb_client()
    if not tmdb.enabled:
        return 0
    with db.connect() as con:
        rows = con.execute("SELECT id, type, tmdb_id FROM item WHERE type IN ('movie','show') "
                           "AND tmdb_id IS NOT NULL AND crew_json IS NULL").fetchall()
    done = 0
    for r in rows:
        meta = tmdb.movie(r["tmdb_id"]) if r["type"] == "movie" else tmdb.show(r["tmdb_id"])
        if not meta:
            continue
        with db.connect() as con:
            con.execute("UPDATE item SET cast_json=?, crew_json=?, directors=? WHERE id=?",
                        (db.dumps(meta.get("cast") or []), db.dumps(meta.get("crew") or []),
                         db.dumps(meta.get("directors") or []), r["id"]))
        done += 1
    if rows:
        log.info("credits backfill: %d of %d titles updated", done, len(rows))
    return done


# ---------------------------------------------------------------- scheduler
def start_scheduler() -> None:
    """Scan at start, then every `scan_minutes` (0 = only on request). A changed interval applies at once."""
    def loop():
        try:
            backfill_credits()
        except Exception:
            log.exception("credits backfill failed")
        if store.scan_minutes() > 0:
            scan(trigger="auto")
        while True:
            store.changed.clear()
            minutes = store.scan_minutes()
            if minutes <= 0:
                status.next_at = None
                store.changed.wait()
                continue
            status.next_at = (status.finished_at or time.time()) + minutes * 60
            wait = status.next_at - time.time()
            if wait > 0 and store.changed.wait(wait):
                continue  # settings changed: work out the next time again
            scan(trigger="auto")

    threading.Thread(target=loop, name="scanner", daemon=True).start()
