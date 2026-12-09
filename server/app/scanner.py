"""Walk the library folders, probe new/changed files, match them to TMDB."""
from __future__ import annotations

import logging
import os
import threading
import time
from dataclasses import dataclass, field
from pathlib import Path

from . import db, naming, probe
from .config import settings
from .tmdb import TMDB, client as tmdb_client

log = logging.getLogger("filmografo.scan")
RETRY_UNMATCHED_S = 7 * 24 * 3600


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
def scan(full: bool = False) -> None:
    if not _lock.acquire(blocking=False):
        log.info("scan already running")
        return
    try:
        status.running, status.started_at, status.errors = True, time.time(), []
        status.files_seen = status.files_probed = 0
        status.new_movies = status.new_shows = status.new_episodes = 0
        status.scan_id += 1
        _scan(full)
        _count_new(status.started_at)
    except Exception as e:  # keep the scheduler alive
        log.exception("scan failed")
        status.errors.append(f"scan: {e}")
    finally:
        status.running, status.finished_at, status.phase = False, time.time(), "idle"
        _lock.release()


def _scan(full: bool) -> None:
    tmdb = tmdb_client()
    work: list[tuple[str, Path, Path | None]] = []
    healthy_roots: list[Path] = []
    status.phase = "discovery"
    for root in settings.movie_roots:
        if root.is_dir() and any(True for _ in root.iterdir()):
            healthy_roots.append(root)
            # A season pack dropped into the movie folder is still a show.
            work += [("episode" if naming.looks_like_episode(p) else "movie", p, f) for p, f in discover_movies(root)]
        else:
            log.warning("movie root %s missing or empty; skipping", root)
    for root in settings.show_roots:
        if root.is_dir() and any(True for _ in root.iterdir()):
            healthy_roots.append(root)
            work += [("episode", p, f) for p, f in discover_episodes(root)]
        else:
            log.warning("show root %s missing or empty; skipping", root)

    status.phase = "probing"
    matcher = Matcher(tmdb)
    seen: set[str] = set()
    with db.connect() as con:
        known = {r["path"]: r for r in con.execute(
            "SELECT f.id, f.path, f.size, f.mtime, f.item_id, f.info IS NOT NULL AS has_info, "
            "i.tmdb_id, i.meta_at FROM file f LEFT JOIN item i ON i.id = f.item_id")}
    for kind, path, folder in work:
        spath = str(path)
        seen.add(spath)
        status.files_seen += 1
        try:
            st = path.stat()
        except OSError as e:
            status.errors.append(f"{path.name}: {e}")
            continue
        row = known.get(spath)
        changed = row is None or row["size"] != st.st_size or abs(row["mtime"] - st.st_mtime) > 1 or not row["has_info"]
        retry_match = row is not None and row["item_id"] is not None and row["tmdb_id"] is None and tmdb.enabled and (
            row["meta_at"] is None or time.time() - row["meta_at"] > RETRY_UNMATCHED_S)
        if not (full or changed or retry_match or row["item_id"] is None):
            with db.connect() as con:
                con.execute("UPDATE file SET missing=0 WHERE id=?", (row["id"],))
            continue
        try:
            _process(kind, path, folder, st, row, probe_needed=full or changed, matcher=matcher)
        except Exception as e:
            log.exception("failed on %s", path)
            status.errors.append(f"{path.name}: {e}")

    status.phase = "cleanup"
    with db.connect() as con:
        for r in con.execute("SELECT id, path FROM file WHERE missing=0").fetchall():
            if r["path"] not in seen and any(r["path"].startswith(str(root)) for root in healthy_roots):
                con.execute("UPDATE file SET missing=1 WHERE id=?", (r["id"],))
    log.info("scan done: %d files, %d probed, %d errors", status.files_seen, status.files_probed, len(status.errors))


def _count_new(since: float) -> None:
    with db.connect() as con:
        counts = {r["type"]: r["n"] for r in con.execute(
            "SELECT type, COUNT(*) AS n FROM item WHERE added_at >= ? GROUP BY type", (since,))}
    status.new_movies = counts.get("movie", 0)
    status.new_shows = counts.get("show", 0)
    status.new_episodes = counts.get("episode", 0)


def _process(kind: str, path: Path, folder: Path | None, st: os.stat_result, row, probe_needed: bool,
             matcher: Matcher) -> None:
    info_json = None
    if probe_needed:
        status.files_probed += 1
        info_json = db.dumps(probe.summarize(probe.run_ffprobe(path)))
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
    con.execute("DELETE FROM sub_file WHERE file_id=?", (file_id,))
    for sub in sidecars(video):
        lang, forced, sdh = naming.sidecar_info(sub, video)
        con.execute(
            "INSERT OR REPLACE INTO sub_file(file_id, path, lang, forced, sdh, codec) VALUES (?,?,?,?,?,?)",
            (file_id, str(sub), lang, int(forced), int(sdh), sub.suffix.lower().lstrip(".")))


def rematch(paths: list[str]) -> int:
    """Re-run matching (not probing) for specific files, e.g. after a manual override."""
    with _lock:
        matcher = Matcher(tmdb_client())
        with db.connect() as con:
            rows = {r["path"]: r for r in con.execute(
                f"SELECT id, path, item_id FROM file WHERE path IN ({','.join('?' * len(paths))})", paths)} if paths else {}
        movie_roots = [str(r) for r in settings.movie_roots]
        done = 0
        for p, row in rows.items():
            path = Path(p)
            is_movie = any(p.startswith(r) for r in movie_roots)
            root = next((Path(r) for r in (movie_roots if is_movie else map(str, settings.show_roots))
                         if p.startswith(r)), path.parent)
            rel = path.relative_to(root).parts
            folder = root / rel[0] if len(rel) > 1 else (None if is_movie else root)
            kind = "movie" if is_movie and not naming.looks_like_episode(path) else "episode"
            _process(kind, path, folder, path.stat(), row, probe_needed=False, matcher=matcher)
            done += 1
        return done


# ---------------------------------------------------------------- scheduler
def start_scheduler() -> None:
    def loop():
        while True:
            scan()
            time.sleep(max(1, settings.scan_interval_min) * 60)

    threading.Thread(target=loop, name="scanner", daemon=True).start()
