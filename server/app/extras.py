"""Bonus content: folders of Blu-ray extras (featurettes, documentaries, trailers) attached to library films.

An extras folder (a library folder of kind "extras") holds one folder per film, named roughly like the film's own
folder ("Heat", "La Cosa", "Apocalypse Now - UHD"), or a pack folder with one subfolder per film (a trilogy's
appendices). Each of those is a *group*: it is matched to one film as a whole, and can be reassigned in the control
panel. Files are only ever served as their original bytes, like everything else.
"""
from __future__ import annotations

import logging
import os
import re
import time
from collections import Counter
from pathlib import Path

from . import db, naming, probe
from .i18n import t
from .library import WATCHED_RATIO, img, version_label

log = logging.getLogger("filmografo.extras")
RETRY_UNMATCHED_S = 7 * 24 * 3600
_SEP = re.compile(r"[\\/]")
_TITLE_SPLIT = re.compile(r"\s*[:–—]\s*|\s+-\s+")


def _prefix(root: Path | str) -> str:
    return str(root).rstrip("/\\") + os.sep


def _sorted(paths, base: Path | None = None) -> list[Path]:
    return sorted(paths, key=lambda p: naming.natural_key(str(p.relative_to(base)) if base else p.name))


# ---------------------------------------------------------------- discovery
def _videos(folder: Path) -> list[Path]:
    out: list[Path] = []
    for dirpath, dirnames, filenames in os.walk(folder):
        dirnames[:] = [d for d in dirnames if not naming.is_hidden(d)]
        out += [Path(dirpath) / n for n in filenames if not naming.is_hidden(n) and naming.is_video(Path(n))]
    return out


def discover(root: Path) -> list[tuple[Path, list[Path]]]:
    """(group folder, its videos) for every film folder under an extras root.

    A top-level folder is one group, subfolders included ('Apocalypse Now - Final Cut/Apocalypse Now - extra'),
    unless it has no videos of its own and two or more subfolders with videos: then it is a pack and each of those
    subfolders is a group ('LOTR Appendices/1. The Fellowship Of The Ring'). Loose files at the root are ignored."""
    groups: list[tuple[Path, list[Path]]] = []
    try:
        entries = _sorted(e for e in root.iterdir() if e.is_dir() and not naming.is_hidden(e.name))
    except OSError as e:
        log.warning("cannot read %s: %s", root, e)
        return groups
    for top in entries:
        try:
            children = list(top.iterdir())
        except OSError as e:
            log.warning("cannot read %s: %s", top, e)
            continue
        direct = [p for p in children if p.is_file() and not naming.is_hidden(p.name) and naming.is_video(p)]
        subs = [(d, _videos(d)) for d in _sorted(c for c in children if c.is_dir() and not naming.is_hidden(c.name))]
        subs = [(d, v) for d, v in subs if v]
        if direct or len(subs) <= 1:
            files = direct + [v for _, vs in subs for v in vs]
            if files:
                groups.append((top, _sorted(files, top)))
        else:
            groups += [(d, _sorted(v, d)) for d, v in subs]
    return groups


# ---------------------------------------------------------------- scan
class Context:
    """What matching needs, loaded once per scan: the film folders and the films' titles."""

    def __init__(self, matcher, roots: list[Path]):
        from . import store
        self.matcher = matcher
        self.roots = roots
        self.folders: dict[str, int] = {}
        self.movies: list[tuple[int, int | None, set[str]]] = []
        movie_roots = [_prefix(r) for r in store.roots("movies", enabled_only=False)]
        with db.connect() as con:
            for r in con.execute("SELECT f.path, f.item_id FROM file f JOIN item i ON i.id=f.item_id "
                                 "WHERE i.type='movie' AND f.missing=0 ORDER BY f.id"):
                root = next((p for p in movie_roots if r["path"].startswith(p)), None)
                parts = _SEP.split(r["path"][len(root):]) if root else []
                if len(parts) > 1:  # the file sits in a film folder ('Heat/Heat_t00.mkv')
                    self.folders.setdefault(naming.folder_key(parts[0]), r["item_id"])
            for r in con.execute("SELECT id, title, original_title, year FROM item i WHERE type='movie' AND "
                                 "EXISTS (SELECT 1 FROM file f WHERE f.item_id=i.id AND f.missing=0)"):
                keys: set[str] = set()
                for title in (r["title"], r["original_title"]):
                    if title:
                        parts = _TITLE_SPLIT.split(title)
                        keys.add(naming.normalize(title))
                        keys.update(naming.normalize(p) for p in parts[1:])  # 'The Lord of the Rings: The Two Towers'
                self.movies.append((r["id"], r["year"], {k for k in keys if k}))
        self.folders.pop("", None)


def scan(ctx: Context, work: list[tuple[Path, list[Path]]], full: bool, status) -> set[str]:
    """Probe new and changed extras, title them and match their groups to films. Returns the paths seen."""
    from .scanner import probe_ahead
    seen: set[str] = set()
    with db.connect() as con:
        known = {r["path"]: r for r in con.execute(
            "SELECT id, path, group_path, section, size, mtime, missing, info IS NOT NULL AS has_info FROM extra")}

    def to_probe(path: Path) -> Path | None:
        try:
            st = path.stat()
        except OSError:
            return None  # _store_file reports it
        return path if full or _changed(known.get(str(path)), st) else None

    # One stream over every group, in order: the next files' probes run while this one is stored.
    probes = probe_ahead([p for _, files in work for p in files], to_probe)
    for group, files in work:
        changed = full
        for path in files:
            _, probing = next(probes)
            status.files_seen += 1
            seen.add(str(path))
            try:
                changed = _store_file(path, group, known.get(str(path)), full, status, probing) or changed
            except Exception as e:
                log.exception("failed on %s", path)
                status.errors.append(f"{path.name}: {e}")
        try:
            if changed:  # a new or changed file can turn a name into a shared disc name, or back
                with db.connect() as con:
                    _retitle(con, str(group))
            match_group(ctx, group, full)
        except Exception as e:
            log.exception("failed on %s", group)
            status.errors.append(f"{group.name}: {e}")
    probes.close()  # every item was taken: this only shuts the workers down
    return seen


def _changed(row, st: os.stat_result) -> bool:
    return row is None or row["size"] != st.st_size or abs(row["mtime"] - st.st_mtime) > 1 or not row["has_info"]


def _store_file(path: Path, group: Path, row, full: bool, status, probing=None) -> bool:
    """Record one file, probing it if it is new or changed. True if it was. probing: its ffprobe, already started."""
    st = path.stat()
    changed = _changed(row, st)
    section = path.parent.relative_to(group).as_posix()
    section = "" if section == "." else section
    if not (full or changed) and row["group_path"] == str(group) and row["section"] == section and not row["missing"]:
        return False  # nothing to write
    info_json = None
    if full or changed:
        status.files_probed += 1
        data = probing.result() if probing is not None else probe.run_ffprobe(path)
        info = probe.summarize(data)
        tags = {k.lower(): v for k, v in ((data.get("format") or {}).get("tags") or {}).items()}
        info["disc_title"] = tags.get("title")  # MakeMKV writes the disc's name here
        info_json = db.dumps(info)
    with db.connect() as con:
        if row is None:
            con.execute("INSERT INTO extra(group_path, path, section, size, mtime, info, added_at) VALUES (?,?,?,?,?,?,?)",
                        (str(group), str(path), section, st.st_size, st.st_mtime, info_json, time.time()))
        else:
            con.execute("UPDATE extra SET group_path=?, section=?, size=?, mtime=?, info=COALESCE(?, info), missing=0 "
                        "WHERE id=?", (str(group), section, st.st_size, st.st_mtime, info_json, row["id"]))
    return row is None or changed


def _retitle(con, group_path: str) -> None:
    """Titles from the file names. A name that several files share is the disc's name, not the extra's."""
    rows = con.execute("SELECT id, path, info FROM extra WHERE group_path=? AND missing=0", (group_path,)).fetchall()
    counts = Counter(naming.normalize(naming.extra_base(Path(r["path"]).stem)) for r in rows)
    shared = {k for k, n in counts.items() if n >= 2}
    for r in rows:
        p = Path(r["path"])
        disc = (db.loads(r["info"], {}) or {}).get("disc_title")
        title = naming.extra_title(p.stem, shared, [disc, Path(group_path).name, p.parent.name])
        con.execute("UPDATE extra SET auto_title=? WHERE id=?", (title, r["id"]))


def cleanup(seen: set[str], healthy: list[Path], configured: list[Path], everything: bool) -> None:
    """Extras gone from a scanned folder, or under no extras folder any more, are marked missing."""
    healthy_p = [_prefix(p) for p in healthy]
    configured_p = [_prefix(p) for p in configured]
    with db.connect() as con:
        for r in con.execute("SELECT id, path FROM extra WHERE missing=0").fetchall():
            if r["path"] in seen:
                continue
            under = any(r["path"].startswith(p) for p in healthy_p)
            orphan = everything and not any(r["path"].startswith(p) for p in configured_p)
            if under or orphan:
                con.execute("UPDATE extra SET missing=1 WHERE id=?", (r["id"],))


# ---------------------------------------------------------------- matching
def _movie_by_tmdb(con, tmdb_id: int | None) -> int | None:
    if not tmdb_id:
        return None
    r = con.execute("SELECT id FROM item i WHERE type='movie' AND tmdb_id=? ORDER BY EXISTS "
                    "(SELECT 1 FROM file f WHERE f.item_id=i.id AND f.missing=0) DESC, id LIMIT 1", (tmdb_id,)).fetchone()
    return r["id"] if r else None


def _names(ctx: Context, group: Path) -> list[str]:
    """The group's folder name, then (for a pack's subfolder) the pack's: 'Heat/Disc 2' is still Heat."""
    names = [group.name]
    if not any(_prefix(group.parent) == _prefix(r) for r in ctx.roots):
        names.append(group.parent.name)
    return names


def _candidates(name: str) -> list[tuple[str, int | None]]:
    return naming.parse_movie(Path(naming.strip_number(name) + ".mkv")).candidates


def _by_title(ctx: Context, name: str) -> int | None:
    cands = _candidates(name)
    keys = {naming.folder_key(name)} | {naming.normalize(c) for c, _ in cands}
    keys.discard("")
    hits = [(mid, year) for mid, year, mkeys in ctx.movies if keys & mkeys]
    if len(hits) > 1:
        years = {y for _, y in cands if y}
        hits = [h for h in hits if h[1] in years] or hits[:0]  # several films with that title: only a year decides
    return hits[0][0] if hits else None


def match_group(ctx: Context, group: Path, full: bool = False) -> int | None:
    """Pair a group with a film: same folder name as the film's folder, else TMDB, else the film's title.

    A choice made in the control panel is kept. Returns the film's item id (None: not matched)."""
    gpath = str(group)
    with db.connect() as con:
        con.execute("INSERT OR IGNORE INTO extra_group(path) VALUES (?)", (gpath,))
        g = con.execute("SELECT * FROM extra_group WHERE path=?", (gpath,)).fetchone()
        if g["manual"]:
            if g["item_id"] is None:  # the film's item was rebuilt (new match): find it again by TMDB id
                item_id = _movie_by_tmdb(con, g["tmdb_id"])
                if item_id:
                    con.execute("UPDATE extra_group SET item_id=? WHERE path=?", (item_id, gpath))
                return item_id
            return g["item_id"]
        if g["item_id"] is not None and not full:
            return g["item_id"]
    names = _names(ctx, group)
    item_id = next((ctx.folders[k] for k in map(naming.folder_key, names) if k in ctx.folders), None)
    searched = False
    tmdb = ctx.matcher.tmdb
    if item_id is None and tmdb.enabled and (full or g["matched_at"] is None
                                             or time.time() - g["matched_at"] > RETRY_UNMATCHED_S):
        searched = True
        for name in names:
            tmdb_id = ctx.matcher._find("movie", _candidates(name))
            with db.connect() as con:
                item_id = _movie_by_tmdb(con, tmdb_id)
            if item_id:
                break
    if item_id is None:
        item_id = next((i for i in map(lambda n: _by_title(ctx, n), names) if i), None)
    with db.connect() as con:
        con.execute("UPDATE extra_group SET item_id=?, tmdb_id=(SELECT tmdb_id FROM item WHERE id=?), "
                    "matched_at=CASE WHEN ? THEN ? ELSE matched_at END WHERE path=? AND manual=0",
                    (item_id, item_id, searched, time.time(), gpath))
    if item_id is None:
        log.info("extras folder not matched to a film: %s", gpath)
    return item_id


# ---------------------------------------------------------------- read side
def _quality(info: dict) -> str | None:
    v = info.get("video") or {}
    return probe.resolution_label(v.get("width"), v.get("height"))


def _ordered(con, where: str, args: tuple, include_missing: bool = False) -> list[dict]:
    """Clips in display order (group, then subfolder, then file name), each with its display title.

    Clips without a name are numbered within their subfolder, hidden ones included, so 'Extra 7' is the same
    clip on the TV and in the control panel."""
    rows = con.execute(
        f"SELECT e.*, g.item_id FROM extra e JOIN extra_group g ON g.path=e.group_path WHERE {where}"
        + ("" if include_missing else " AND e.missing=0"), args).fetchall()
    rows.sort(key=lambda r: (naming.natural_key(r["group_path"]), r["section"] != "", naming.natural_key(r["section"]),
                             naming.natural_key(Path(r["path"]).name)))
    out, counter = [], Counter()
    for r in rows:
        key = (r["group_path"], r["section"])
        counter[key] += 1
        d = dict(r)
        d["info"] = db.loads(r["info"], {}) or {}
        d["number"] = counter[key]
        d["display_title"] = r["title"] or r["auto_title"] or t("Extra {n}", n=counter[key])
        out.append(d)
    return out


def _card(c: dict) -> dict:
    duration = c["info"].get("duration_ms") or c["duration_ms"] or 0
    progress = 0.0
    if c["duration_ms"] and not c["watched"]:
        progress = round(c["position_ms"] / c["duration_ms"], 4)
    return {
        "id": c["id"], "title": c["display_title"], "duration_ms": duration, "quality": _quality(c["info"]),
        "badges": c["info"].get("badges", []), "progress": progress,
        "position_ms": 0 if c["watched"] else c["position_ms"], "watched": bool(c["watched"]),
    }


def for_item(con, item_id: int) -> dict | None:
    """A film's extras in sections: one per folder, titled only when there is more than one."""
    film = con.execute("SELECT * FROM item WHERE id=? AND type='movie'", (item_id,)).fetchone()
    if film is None:
        return None
    sections: dict[tuple[str, str], list[dict]] = {}
    for c in _ordered(con, "g.item_id=?", (item_id,)):
        if not c["hidden"]:
            sections.setdefault((c["group_path"], c["section"]), []).append(_card(c))
    multi = len(sections) > 1
    return {
        "item_id": item_id, "title": film["title"], "year": film["year"],
        "backdrop": img("backdrop", film["backdrop"]), "poster": img("poster", film["poster"]),
        "sections": [{
            "title": (" › ".join([Path(g).name, *([s.replace("/", " › ")] if s else [])]) if multi else None),
            "items": items,
        } for (g, s), items in sections.items()],
    }


def get(con, extra_id: int) -> dict | None:
    r = con.execute("SELECT group_path FROM extra WHERE id=? AND missing=0", (extra_id,)).fetchone()
    if r is None:
        return None
    return next((c for c in _ordered(con, "e.group_path=?", (r["group_path"],)) if c["id"] == extra_id), None)


def detail(con, extra_id: int) -> dict | None:
    """One extra, shaped like a film's detail so the TV player can play it the same way."""
    c = get(con, extra_id)
    if c is None:
        return None
    film = con.execute("SELECT * FROM item WHERE id=?", (c["item_id"],)).fetchone() if c["item_id"] else None
    name = Path(c["path"]).name
    return {
        "id": c["id"], "type": "extra", "title": c["display_title"],
        "show_title": film["title"] if film else None, "parent_id": film["id"] if film else None,
        "year": film["year"] if film else None,
        "backdrop": img("backdrop", film["backdrop"]) if film else None,
        "poster": img("poster", film["poster"]) if film else None,
        "original_language": film["original_language"] if film else None,
        "badges": c["info"].get("badges", []), "watched": bool(c["watched"]),
        "resume": ({"position_ms": 0 if c["watched"] else c["position_ms"], "file_id": c["id"],
                    "audio": c["audio"], "sub": c["sub"]} if c["updated_at"] else None),
        "files": [{"id": c["id"], "name": name, "size": c["size"], "url": f"/api/extras/{c['id']}/stream",
                   "edition": None, "label": version_label(c["info"]), "info": c["info"], "external_subs": []}],
    }


def save_progress(con, extra_id: int, position_ms: int, duration_ms: int, audio: str | None,
                  sub: str | None) -> dict | None:
    """Same rules as a film's progress: finished at 92%; watching it again from the start keeps it watched
    for the first minute."""
    r = con.execute("SELECT watched FROM extra WHERE id=?", (extra_id,)).fetchone()
    if r is None:
        return None
    now = time.time()
    finished = duration_ms > 0 and position_ms >= duration_ms * WATCHED_RATIO
    watched = finished or (bool(r["watched"]) and position_ms < 60_000)
    con.execute("UPDATE extra SET position_ms=?, duration_ms=?, watched=?, watched_at=CASE WHEN ? THEN ? "
                "ELSE watched_at END, updated_at=?, audio=COALESCE(?, audio), sub=COALESCE(?, sub) WHERE id=?",
                (0 if finished else position_ms, duration_ms, int(watched), finished, now, now, audio, sub, extra_id))
    return {"watched": watched}


# ---------------------------------------------------------------- control panel
def _relative(path: str, roots: list[Path]) -> str:
    root = next((p for p in map(_prefix, roots) if path.startswith(p)), None)
    return path[len(root):].replace("\\", "/") if root else path


def groups(con, roots: list[Path], item_id: int | None = None, unassigned: bool = False) -> list[dict]:
    """Every group with its film and all its clips (hidden ones too), for the control panel."""
    where, args = "1=1", ()
    if item_id is not None:
        where, args = "g.item_id=?", (item_id,)
    elif unassigned:
        where = "g.item_id IS NULL"
    clips: dict[str, list[dict]] = {}
    for c in _ordered(con, where, args):
        clips.setdefault(c["group_path"], []).append({
            "id": c["id"], "name": Path(c["path"]).name, "section": c["section"], "title": c["title"],
            "auto_title": c["auto_title"] or t("Extra {n}", n=c["number"]), "display_title": c["display_title"],
            "hidden": bool(c["hidden"]), "duration_ms": c["info"].get("duration_ms") or 0,
            "quality": _quality(c["info"]), "badges": c["info"].get("badges", []), "size": c["size"],
            "watched": bool(c["watched"]),
        })
    out = []
    for g in con.execute("SELECT g.*, i.title, i.year, i.poster FROM extra_group g LEFT JOIN item i ON i.id=g.item_id"):
        if g["path"] not in clips:
            continue  # nothing left in it
        out.append({
            "path": g["path"], "name": _relative(g["path"], roots), "manual": bool(g["manual"]),
            "film": ({"id": g["item_id"], "title": g["title"], "year": g["year"], "poster": img("poster", g["poster"])}
                     if g["item_id"] else None),
            "clips": clips[g["path"]],
        })
    out.sort(key=lambda g: naming.natural_key(g["name"]))
    return out


def update_clip(con, extra_id: int, title: str | None = None, hidden: bool | None = None) -> bool:
    """title: '' goes back to the automatic one; None leaves it as it is."""
    if not con.execute("SELECT 1 FROM extra WHERE id=?", (extra_id,)).fetchone():
        return False
    if title is not None:
        con.execute("UPDATE extra SET title=? WHERE id=?", (title.strip() or None, extra_id))
    if hidden is not None:
        con.execute("UPDATE extra SET hidden=? WHERE id=?", (int(hidden), extra_id))
    return True


def assign(path: str, item_id: int | None, roots: list[Path]) -> int | None:
    """Give a group to a film by hand, or (item_id None) go back to automatic matching, which runs at once.
    Raises KeyError for an unknown group or film."""
    with db.connect() as con:
        if not con.execute("SELECT 1 FROM extra_group WHERE path=?", (path,)).fetchone():
            raise KeyError(path)
        if item_id is not None:
            film = con.execute("SELECT tmdb_id FROM item WHERE id=? AND type='movie'", (item_id,)).fetchone()
            if film is None:
                raise KeyError(item_id)
            con.execute("UPDATE extra_group SET item_id=?, tmdb_id=?, manual=1 WHERE path=?",
                        (item_id, film["tmdb_id"], path))
            return item_id
        con.execute("UPDATE extra_group SET item_id=NULL, tmdb_id=NULL, manual=0, matched_at=NULL WHERE path=?", (path,))
    from .scanner import Matcher
    from .tmdb import client as tmdb_client
    return match_group(Context(Matcher(tmdb_client()), roots), Path(path), full=True)
