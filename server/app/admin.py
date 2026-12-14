"""Control panel API (/api/admin/*). Served to the browser at http://<nas>:8484/.

Login: a password set on the first visit, then an HMAC-signed session cookie (30 days). The app token as a
Bearer header works too, so everything here can also be scripted with curl.
"""
from __future__ import annotations

import hmac
import logging
import os
import shutil
import sqlite3
import tempfile
import threading
import time
from collections import defaultdict, deque
from datetime import datetime
from pathlib import Path

from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException, Query, Request, Response
from fastapi.responses import FileResponse
from pydantic import BaseModel

from . import db, extras, library, logbuffer, naming, scanner, store, subsources
from .config import settings
from . import i18n
from .i18n import t
from .store import SESSION_COOKIE
from .tmdb import TMDB, client as tmdb_client
from .version import VERSION

log = logging.getLogger("filmografo.admin")
STARTED_AT = time.time()
NOW_PLAYING_S = 30  # the Shield reports progress every 10 s while a title plays
HIDDEN_DIRS = {"#recycle", "#snapshot", "lost+found"}
HIDDEN_TOP = {"docker", "web_packages"}  # system shares at the top of /volume1


# ---------------------------------------------------------------- auth
def _bearer_ok(request: Request) -> bool:
    token = store.app_token()
    header = request.headers.get("authorization", "")
    given = header[7:] if header.lower().startswith("bearer ") else ""
    return bool(token and given and hmac.compare_digest(given.encode(), token.encode()))


def require_admin(request: Request) -> None:
    if store.valid_session(request.cookies.get(SESSION_COOKIE)) or _bearer_ok(request):
        return
    raise HTTPException(401, "setup" if not store.has_password() else t("accesso richiesto"))


router = APIRouter(prefix="/api/admin")
admin = Depends(require_admin)


def _set_cookie(response: Response) -> None:
    value, max_age = store.new_session()
    response.set_cookie(SESSION_COOKIE, value, max_age=max_age, httponly=True, samesite="strict", path="/")


class PasswordIn(BaseModel):
    password: str


class ChangePasswordIn(BaseModel):
    current: str
    new: str


_failures: dict[str, deque] = defaultdict(deque)
MAX_FAILURES, FAILURE_WINDOW_S = 5, 300


def _check_rate(ip: str) -> None:
    q = _failures[ip]
    while q and q[0] < time.time() - FAILURE_WINDOW_S:
        q.popleft()
    if len(q) >= MAX_FAILURES:
        raise HTTPException(429, t("troppi tentativi: riprova tra qualche minuto"))


def _validate_password(pw: str) -> None:
    if len(pw) < 6:
        raise HTTPException(400, t("la password deve avere almeno 6 caratteri"))


@router.get("/session")
def session(request: Request):
    return {"setup": not store.has_password(),
            "logged_in": store.valid_session(request.cookies.get(SESSION_COOKIE)) or _bearer_ok(request),
            "version": VERSION, "panel_language": store.panel_language()}


@router.post("/setup")
def setup(body: PasswordIn, response: Response):
    if store.has_password():
        raise HTTPException(409, t("la password è già impostata"))
    _validate_password(body.password)
    store.set_password(body.password)
    _set_cookie(response)
    log.info("control panel password set")
    return {"ok": True}


@router.post("/login")
def login(body: PasswordIn, request: Request, response: Response):
    ip = request.client.host if request.client else "?"
    _check_rate(ip)
    if not store.check_password(body.password):
        _failures[ip].append(time.time())
        log.warning("control panel: wrong password from %s", ip)
        raise HTTPException(401, t("password errata"))
    _failures.pop(ip, None)
    _set_cookie(response)
    return {"ok": True}


@router.post("/logout")
def logout(response: Response):
    response.delete_cookie(SESSION_COOKIE, path="/")
    return {"ok": True}


@router.post("/password", dependencies=[admin])
def change_password(body: ChangePasswordIn, response: Response):
    if not store.check_password(body.current):
        raise HTTPException(400, t("la password attuale non è corretta"))
    _validate_password(body.new)
    store.set_password(body.new)  # signs every other browser out
    _set_cookie(response)
    return {"ok": True}


# ---------------------------------------------------------------- overview
def _dir_size(path: Path) -> tuple[int, int]:
    total = count = 0
    for dirpath, _, files in os.walk(path):
        for f in files:
            try:
                total += os.path.getsize(os.path.join(dirpath, f))
                count += 1
            except OSError:
                pass
    return total, count


def _scan_status() -> dict:
    s = scanner.status
    return {"running": s.running, "phase": s.phase, "files_seen": s.files_seen, "files_total": s.files_total,
            "files_probed": s.files_probed, "full": s.full, "library": s.library, "scan_id": s.scan_id,
            "new_movies": s.new_movies, "new_shows": s.new_shows, "new_episodes": s.new_episodes,
            "started_at": s.started_at, "finished_at": s.finished_at, "next_at": s.next_at,
            "errors": s.errors[-50:]}


def _playing_title(r) -> str:
    if r["type"] == "episode":
        return f"{r['show_title'] or ''} · S{r['season'] or 0:02d}E{r['episode'] or 0:02d} · {r['title']}"
    return r["title"]


@router.get("/overview", dependencies=[admin])
def overview():
    now = time.time()
    with db.connect() as con:
        one = lambda q, *a: con.execute(q, a).fetchone()[0]  # noqa: E731
        counts = {
            "movies": one(f"SELECT COUNT(*) FROM item i WHERE type='movie' AND {library.VISIBLE_FILE.format(a='i')}"),
            "shows": one(f"SELECT COUNT(*) FROM item i WHERE type='show' AND {library.VISIBLE_SHOW.format(a='i')}"),
            "episodes": one(f"SELECT COUNT(*) FROM item i WHERE type='episode' AND {library.VISIBLE_FILE.format(a='i')}"),
            "files": one("SELECT COUNT(*) FROM file WHERE missing=0"),
            "size": one("SELECT COALESCE(SUM(size),0) FROM file WHERE missing=0"),
            "missing_files": one("SELECT COUNT(*) FROM file WHERE missing=1"),
            "unmatched": one(f"SELECT COUNT(*) FROM item i WHERE type IN ('movie','show') AND tmdb_id IS NULL AND "
                             f"({library.VISIBLE_FILE.format(a='i')} OR {library.VISIBLE_SHOW.format(a='i')})"),
            "lists": one("SELECT COUNT(*) FROM list"),
        }
        q = ("SELECT p.*, i.type, i.title, i.season, i.episode, i.poster, i.still, i.backdrop, s.title AS show_title, "
             "s.poster AS show_poster FROM progress p JOIN item i ON i.id=p.item_id LEFT JOIN item s ON s.id=i.parent_id ")
        playing = [{
            "id": r["item_id"], "title": _playing_title(r), "position_ms": r["position_ms"],
            "duration_ms": r["duration_ms"], "updated_at": r["updated_at"],
            "image": library.img("still", r["still"]) or library.img("backdrop", r["backdrop"])
                     or library.img("poster", r["show_poster"] or r["poster"]),
        } for r in con.execute(q + "WHERE p.updated_at > ? AND p.watched = 0 ORDER BY p.updated_at DESC",
                               (now - NOW_PLAYING_S,))]
        watched = [{
            "id": r["item_id"], "title": _playing_title(r), "watched": bool(r["watched"]),
            "position_ms": r["position_ms"], "duration_ms": r["duration_ms"], "updated_at": r["updated_at"],
            "poster": library.img("poster", r["show_poster"] or r["poster"]),
        } for r in con.execute(q + "ORDER BY p.updated_at DESC LIMIT 10")]
        added = library.recently_added(con, 10)
        last = con.execute("SELECT * FROM scan_log ORDER BY id DESC LIMIT 1").fetchone()
    disk = None
    try:
        du = shutil.disk_usage(settings.browse_root)
        disk = {"path": str(settings.browse_root), "total": du.total, "used": du.used, "free": du.free}
    except OSError:
        pass
    images, _ = _dir_size(settings.image_dir)
    db_size = sum(p.stat().st_size for p in settings.data_dir.glob("filmografo.db*") if p.is_file())
    return {
        "version": VERSION, "started_at": STARTED_AT, "now": now, "counts": counts, "now_playing": playing,
        "recently_watched": watched, "recently_added": added, "scan": _scan_status(),
        "last_scan": _scan_row(last) if last else None, "disk": disk,
        "storage": {"database": db_size, "images": images},
        "libraries": len(store.libraries()), "tmdb": bool(store.tmdb_token()),
    }


# ---------------------------------------------------------------- library folders
def _inside_root(path: Path) -> Path:
    root = settings.browse_root.resolve()
    try:
        p = path.resolve()
    except OSError:
        raise HTTPException(400, t("percorso non valido"))
    if p != root and root not in p.parents:
        raise HTTPException(400, t("la cartella deve trovarsi dentro {root}", root=root))
    return p


def _hidden(name: str, top: bool) -> bool:
    return (name.startswith((".", "@")) or name in HIDDEN_DIRS or (top and name in HIDDEN_TOP))


def _count_videos(path: Path, cap: int = 999) -> int:
    n = 0
    try:
        for e in os.scandir(path):
            if e.is_file() and naming.is_video(Path(e.name)) and not naming.is_hidden(e.name):
                n += 1
                if n >= cap:
                    break
    except OSError:
        pass
    return n


def _library_stats(lib: dict) -> dict:
    root = Path(lib["path"])
    prefix = str(root).rstrip("/\\") + os.sep
    table = "extra" if lib["kind"] == "extras" else "file"
    with db.connect() as con:
        r = con.execute(f"SELECT COUNT(*) AS n, COALESCE(SUM(size),0) AS size, "
                        f"COALESCE(SUM(missing=1),0) AS missing FROM {table} WHERE substr(path, 1, ?) = ?",
                        (len(prefix), prefix)).fetchone()
    exists = root.is_dir()
    healthy = scanner._healthy(root) if exists else False
    return {**lib, "exists": exists, "healthy": healthy, "files": r["n"] - r["missing"], "missing": r["missing"],
            "size": r["size"]}


@router.get("/libraries", dependencies=[admin])
def libraries():
    return {"libraries": [_library_stats(lib) for lib in store.libraries()], "browse_root": str(settings.browse_root)}


class LibraryIn(BaseModel):
    path: str
    kind: str


class LibraryPatch(BaseModel):
    kind: str | None = None
    enabled: bool | None = None


def _background_scan(full: bool = False, library_id: str | None = None) -> None:
    threading.Thread(target=scanner.scan, kwargs={"full": full, "library_id": library_id, "trigger": "manual"},
                     daemon=True).start()


@router.post("/libraries", dependencies=[admin])
def add_library(body: LibraryIn):
    p = _inside_root(Path(body.path))
    if not p.is_dir():
        raise HTTPException(400, t("la cartella non esiste"))
    try:
        lib = store.add_library(str(p), body.kind)
    except ValueError as e:
        raise HTTPException(400, str(e))
    log.info("folder added: %s (%s)", lib["path"], lib["kind"])
    _background_scan(library_id=lib["id"])
    return _library_stats(lib)


@router.patch("/libraries/{lib_id}", dependencies=[admin])
def update_library(lib_id: str, body: LibraryPatch):
    before = store.library(lib_id)
    if before is None:
        raise HTTPException(404, t("cartella non trovata"))
    try:
        lib = store.update_library(lib_id, kind=body.kind, enabled=body.enabled)
    except ValueError as e:
        raise HTTPException(400, str(e))
    log.info("folder updated: %s (%s, %s)", lib["path"], lib["kind"], "on" if lib["enabled"] else "off")
    if "extras" in (lib["kind"], before["kind"]) and lib["kind"] != before["kind"]:
        _background_scan(full=True)  # bonus content is kept apart from titles: scan everything again
    elif lib["kind"] != before["kind"]:
        # Films became series or the other way round: match every file again.
        prefix = lib["path"].rstrip("/\\") + os.sep
        with db.connect() as con:
            paths = [r["path"] for r in con.execute("SELECT path FROM file WHERE substr(path, 1, ?) = ?",
                                                    (len(prefix), prefix))]
        threading.Thread(target=scanner.rematch, args=(paths,), daemon=True).start()
    elif lib["enabled"] != before["enabled"]:
        _background_scan()  # a full pass hides (or brings back) the folder's titles
    return _library_stats(lib)


@router.delete("/libraries/{lib_id}", dependencies=[admin])
def remove_library(lib_id: str):
    lib = store.library(lib_id)
    if lib is None:
        raise HTTPException(404, t("cartella non trovata"))
    store.remove_library(lib_id)
    log.info("folder removed: %s", lib["path"])
    _background_scan()  # its titles disappear; progress and lists stay in the database
    return {"ok": True}


@router.get("/browse", dependencies=[admin])
def browse(path: str | None = None):
    root = settings.browse_root.resolve()
    if not root.is_dir():
        raise HTTPException(404, t("{root} non è accessibile dal server", root=root))
    target = _inside_root(Path(path) if path else root)
    if not target.is_dir():
        raise HTTPException(404, t("cartella non trovata"))
    dirs = []
    try:
        entries = sorted(os.scandir(target), key=lambda e: e.name.lower())
    except OSError as e:
        raise HTTPException(403, t("impossibile leggere la cartella: {error}", error=e.strerror))
    for e in entries:
        try:
            if not e.is_dir() or _hidden(e.name, target == root):
                continue
        except OSError:
            continue
        dirs.append({"name": e.name, "path": str(Path(e.path)), "videos": _count_videos(Path(e.path))})
    libs = {lib["path"]: lib for lib in store.libraries()}
    crumbs, cur = [], root
    for part in target.relative_to(root).parts:
        cur = cur / part
        crumbs.append({"name": part, "path": str(cur)})
    return {
        "root": str(root), "path": str(target), "parent": str(target.parent) if target != root else None,
        "videos": _count_videos(target), "dirs": dirs, "library": libs.get(str(target)), "crumbs": crumbs,
    }


# ---------------------------------------------------------------- scans
class ScanIn(BaseModel):
    full: bool = False
    library_id: str | None = None


@router.post("/scan", dependencies=[admin])
def start_scan(body: ScanIn):
    if body.library_id and store.library(body.library_id) is None:
        raise HTTPException(404, t("cartella non trovata"))
    s = scanner.status
    already = s.running
    if not already:
        _background_scan(body.full, body.library_id)
    return {"started": not already, "running": True}


@router.get("/scan", dependencies=[admin])
def scan_status():
    return _scan_status()


def _scan_row(r) -> dict:
    d = dict(r)
    d["errors"] = db.loads(r["errors"], [])
    d["full"] = bool(r["full"])
    return d


@router.get("/scans", dependencies=[admin])
def scans(limit: int = Query(50, ge=1, le=200)):
    with db.connect() as con:
        return [_scan_row(r) for r in con.execute("SELECT * FROM scan_log ORDER BY id DESC LIMIT ?", (limit,))]


# ---------------------------------------------------------------- library items
@router.get("/items", dependencies=[admin])
def items(type: str = "titles", q: str = "", filter: str = "all", offset: int = 0,
          limit: int = Query(60, ge=1, le=500)):
    where, args = [], []
    types = {"titles": ("movie", "show"), "movie": ("movie",), "show": ("show",), "episode": ("episode",)}
    t = types.get(type, types["titles"])
    where.append(f"i.type IN ({','.join('?' * len(t))})")
    args += t
    if q.strip():
        like = f"%{q.strip()}%"
        where.append("(i.title LIKE ? OR i.original_title LIKE ? OR s.title LIKE ? OR EXISTS "
                     "(SELECT 1 FROM file f WHERE f.item_id=i.id AND f.path LIKE ?))")
        args += [like, like, like, like]
    any_file = ("EXISTS (SELECT 1 FROM file f WHERE f.item_id=i.id) OR "
                "EXISTS (SELECT 1 FROM item e JOIN file f ON f.item_id=e.id WHERE e.parent_id=i.id)")
    missing = ("EXISTS (SELECT 1 FROM file f WHERE f.item_id=i.id AND f.missing=1) OR "
               "EXISTS (SELECT 1 FROM item e JOIN file f ON f.item_id=e.id WHERE e.parent_id=i.id AND f.missing=1)")
    if filter == "unmatched":
        where.append("COALESCE(i.tmdb_id, s.tmdb_id) IS NULL")
    elif filter == "missing":
        where.append(f"({missing})")
    where.append(f"({any_file})")
    sql_where = " AND ".join(where)
    base = f"FROM item i LEFT JOIN item s ON s.id = i.parent_id WHERE {sql_where}"
    with db.connect() as con:
        total = con.execute(f"SELECT COUNT(*) {base}", args).fetchone()[0]
        rows = con.execute(
            f"SELECT i.*, s.title AS show_title, s.poster AS show_poster, "
            f"(SELECT COUNT(*) FROM file f WHERE f.item_id=i.id AND f.missing=0) AS files, "
            f"(SELECT COUNT(*) FROM file f WHERE f.item_id=i.id AND f.missing=1) AS missing_files, "
            f"(SELECT COUNT(*) FROM item e WHERE e.parent_id=i.id) AS episodes, "
            f"({missing}) AS has_missing "
            f"{base} ORDER BY COALESCE(s.sort_title, i.sort_title), i.season, i.episode LIMIT ? OFFSET ?",
            [*args, limit, offset]).fetchall()
    return {"total": total, "items": [{
        "id": r["id"], "type": r["type"], "title": r["title"], "year": r["year"], "tmdb_id": r["tmdb_id"],
        "show_title": r["show_title"], "season": r["season"], "episode": r["episode"],
        "poster": library.img("poster", r["show_poster"] or r["poster"]), "added_at": r["added_at"],
        "files": r["files"], "missing_files": r["missing_files"], "episodes": r["episodes"],
        "has_missing": bool(r["has_missing"]),
    } for r in rows]}


@router.get("/items/{item_id}", dependencies=[admin])
def item_detail(item_id: int):
    with db.connect() as con:
        d = library.detail(con, item_id)
        if d is None:
            raise HTTPException(404, t("non trovato"))
        r = con.execute("SELECT i.*, s.title AS show_title FROM item i LEFT JOIN item s ON s.id=i.parent_id "
                        "WHERE i.id=?", (item_id,)).fetchone()
        files = []
        for f in con.execute("SELECT * FROM file WHERE item_id=? ORDER BY missing, path", (item_id,)):
            info = db.loads(f["info"], {}) or {}
            files.append({
                "id": f["id"], "path": f["path"], "size": f["size"], "missing": bool(f["missing"]),
                "added_at": f["added_at"], "mtime": f["mtime"], "info": info, "label": library.version_label(info),
                "subs": [{**subsources.sub_json(s), "path": s["path"], "added_at": s["added_at"]}
                         for s in con.execute("SELECT * FROM sub_file WHERE file_id=? "
                                              "ORDER BY source='sidecar' DESC, lang, id", (f["id"],))],
            })
        episodes = []
        if r["type"] == "show":
            episodes = [{
                "id": e["id"], "season": e["season"], "episode": e["episode"], "title": e["title"],
                "files": e["files"], "missing_files": e["missing_files"], "watched": bool(e["watched"]),
            } for e in con.execute(
                "SELECT e.*, (SELECT COUNT(*) FROM file f WHERE f.item_id=e.id AND f.missing=0) AS files, "
                "(SELECT COUNT(*) FROM file f WHERE f.item_id=e.id AND f.missing=1) AS missing_files, "
                "COALESCE(p.watched, 0) AS watched FROM item e LEFT JOIN progress p ON p.item_id=e.id "
                "WHERE e.parent_id=? ORDER BY e.season, e.episode", (item_id,))]
        paths = scanner.item_paths(con, item_id)
        overrides = [dict(o) for o in con.execute(
            f"SELECT * FROM override WHERE path IN ({','.join('?' * len(paths))})", paths)] if paths else []
        lists = [{"id": x["id"], "name": library.list_name(x["id"], x["name"])} for x in con.execute(
            "SELECT l.id, l.name FROM list_item li JOIN list l ON l.id=li.list_id WHERE li.item_id=?", (item_id,))]
    d.update(files_all=files, episodes=episodes, overrides=overrides, lists=lists, show_title=r["show_title"],
             added_at=r["added_at"], meta_at=r["meta_at"], parent_id=r["parent_id"])
    return d


class MatchIn(BaseModel):
    tmdb_id: int


@router.post("/items/{item_id}/match", dependencies=[admin])
def match(item_id: int, body: MatchIn):
    with db.connect() as con:
        r = con.execute("SELECT type, parent_id FROM item WHERE id=?", (item_id,)).fetchone()
    if r is None:
        raise HTTPException(404, t("non trovato"))
    # An episode is matched through its series.
    target = r["parent_id"] if r["type"] == "episode" and r["parent_id"] else item_id
    with db.connect() as con:
        paths = scanner.item_paths(con, target)
    n = scanner.set_match(target, body.tmdb_id)
    log.info("match fixed: item %s -> TMDB %s (%s files)", target, body.tmdb_id, n)
    new = None
    if paths:  # the files may now belong to another (new or existing) title: send the panel there
        with db.connect() as con:
            new = con.execute("SELECT COALESCE(e.parent_id, e.id) AS id FROM file f JOIN item e ON e.id=f.item_id "
                              "WHERE f.path=?", (paths[0],)).fetchone()
    return {"rematched": n, "item_id": new["id"] if new else target}


@router.post("/items/{item_id}/refresh", dependencies=[admin])
def refresh(item_id: int):
    with db.connect() as con:
        paths = scanner.item_paths(con, item_id)
    if not paths:
        raise HTTPException(404, t("nessun file per questo titolo"))
    n = scanner.rematch(paths)
    return {"refreshed": n}


@router.post("/items/{item_id}/progress/reset", dependencies=[admin])
def reset_progress(item_id: int):
    with db.connect() as con:
        ids = [item_id] + [e["id"] for e in con.execute("SELECT id FROM item WHERE parent_id=?", (item_id,))]
        n = con.execute(f"DELETE FROM progress WHERE item_id IN ({','.join('?' * len(ids))})", ids).rowcount
    return {"reset": n}


@router.post("/files/cleanup", dependencies=[admin])
def cleanup_missing(item_id: int | None = None):
    """Forget files that are gone from the NAS; titles left without files go too (with their progress)."""
    with db.connect() as con:
        if item_id is None:
            files = con.execute("DELETE FROM file WHERE missing=1").rowcount
        else:
            ids = [item_id] + [e["id"] for e in con.execute("SELECT id FROM item WHERE parent_id=?", (item_id,))]
            files = con.execute(f"DELETE FROM file WHERE missing=1 AND item_id IN ({','.join('?' * len(ids))})",
                                ids).rowcount
        items_gone = con.execute("DELETE FROM item WHERE type IN ('movie','episode') AND NOT EXISTS "
                                 "(SELECT 1 FROM file f WHERE f.item_id=item.id)").rowcount
        items_gone += con.execute("DELETE FROM item WHERE type='show' AND NOT EXISTS "
                                  "(SELECT 1 FROM item e WHERE e.parent_id=item.id)").rowcount
        if item_id is None:  # bonus content gone from the NAS too, and folders left empty
            files += con.execute("DELETE FROM extra WHERE missing=1").rowcount
            con.execute("DELETE FROM extra_group WHERE NOT EXISTS (SELECT 1 FROM extra e WHERE e.group_path=path)")
    subsources.sweep_orphans()  # their downloaded / uploaded subtitles
    log.info("cleanup: %d missing files and %d titles removed", files, items_gone)
    return {"files": files, "items": items_gone}


# ---------------------------------------------------------------- bonus content
@router.get("/extras", dependencies=[admin])
def extras_list(item_id: int | None = None, unassigned: bool = False):
    """Folders of bonus content with their film and every clip (hidden ones too)."""
    roots = store.roots("extras", enabled_only=False)
    with db.connect() as con:
        return {"groups": extras.groups(con, roots, item_id, unassigned), "folders": len(roots)}


class ExtraPatch(BaseModel):
    title: str | None = None  # "" = back to the automatic title
    hidden: bool | None = None


@router.patch("/extras/{extra_id}", dependencies=[admin])
def extra_update(extra_id: int, body: ExtraPatch):
    with db.connect() as con:
        if not extras.update_clip(con, extra_id, body.title, body.hidden):
            raise HTTPException(404, t("non trovato"))
        c = extras.get(con, extra_id)
    return {"id": extra_id, "display_title": c["display_title"] if c else None}


class ExtraAssignIn(BaseModel):
    path: str
    item_id: int | None = None  # None = automatic


@router.put("/extras/assign", dependencies=[admin])
def extra_assign(body: ExtraAssignIn):
    try:
        item_id = extras.assign(body.path, body.item_id, store.roots("extras", enabled_only=False))
    except KeyError:
        raise HTTPException(404, t("non trovato"))
    log.info("extras folder %s -> %s", body.path, f"item {item_id}" if item_id else "no film")
    return {"item_id": item_id}


# ---------------------------------------------------------------- subtitles
@router.put("/files/{file_id}/subs", dependencies=[admin])
async def upload_sub(file_id: int, request: Request, name: str = Query(min_length=1), lang: str | None = None,
                     forced: bool = False, sdh: bool = False):
    """A subtitle file of your own, sent as the raw request body (no multipart)."""
    ext = name.rsplit(".", 1)[-1].lower() if "." in name else ""
    if ext not in subsources.UPLOAD_EXTS:
        raise HTTPException(400, t("formato non supportato (.srt, .ass, .ssa, .vtt, .sup)"))
    data = bytearray()
    async for chunk in request.stream():
        data += chunk
        if len(data) > subsources.MAX_UPLOAD:
            raise HTTPException(413, t("sottotitolo troppo grande"))
    if not data.strip():
        raise HTTPException(400, t("il file è vuoto"))
    with db.connect() as con:
        if not con.execute("SELECT 1 FROM file WHERE id=?", (file_id,)).fetchone():
            raise HTTPException(404, t("file non trovato"))
        sub = subsources.save_sub(con, file_id, bytes(data), ext, lang=subsources.lang3(lang), forced=forced,
                                  sdh=sdh, source="upload", label=name[:200])
    log.info("subtitle uploaded for file %s: %s", file_id, name)
    return sub


@router.delete("/subs/{sub_id}", dependencies=[admin])
def delete_sub(sub_id: int):
    with db.connect() as con:
        try:
            ok = subsources.delete_sub(con, sub_id)
        except KeyError:
            raise HTTPException(404, t("sottotitolo non trovato"))
    if not ok:
        raise HTTPException(400, t("i file sul NAS non si possono eliminare da qui (cartella in sola lettura)"))
    return {"ok": True}


@router.post("/subsources/test", dependencies=[admin])
def test_subsources():
    """Check the keys and the OpenSubtitles account saved in the settings."""
    out = []
    os_ = subsources.OpenSubtitles(store.get("opensubtitles_api_key") or "", store.get("opensubtitles_user") or "",
                                   store.get("opensubtitles_password") or "")
    sd = subsources.SubDL(store.get("subdl_api_key") or "")
    for p in (os_, sd):
        if not p.enabled:
            continue
        try:
            out.append({"provider": p.name, "ok": True, "message": p.test()})
        except subsources.SubError as e:
            out.append({"provider": p.name, "ok": False, "message": str(e)})
        except Exception as e:
            log.warning("subtitle source test %s failed: %s", p.name, e)
            out.append({"provider": p.name, "ok": False,
                        "message": t("{name}: non raggiungibile", name=subsources.PROVIDER_NAMES[p.name])})
    return out


# ---------------------------------------------------------------- TMDB
@router.get("/tmdb/search", dependencies=[admin])
def tmdb_search(q: str = Query(min_length=1), kind: str = "movie", year: int | None = None):
    c = tmdb_client()
    if not c.enabled:
        raise HTTPException(400, t("imposta prima il token TMDB"))
    return c.search("movie" if kind == "movie" else "show", q, year)


class TmdbTestIn(BaseModel):
    token: str | None = None


@router.post("/tmdb/test", dependencies=[admin])
def tmdb_test(body: TmdbTestIn):
    c = TMDB(body.token, store.language()) if body.token else tmdb_client()
    ok, message = c.test()
    return {"ok": ok, "message": message}


# ---------------------------------------------------------------- settings
LANGUAGES = {"it-IT": "Italiano", "en-US": "English", "fr-FR": "Français", "de-DE": "Deutsch", "es-ES": "Español"}


@router.get("/settings", dependencies=[admin])
def get_settings():
    tok = store.tmdb_token()
    return {"tmdb_token_set": bool(tok), "tmdb_token_hint": tok[-4:] if len(tok) > 8 else "",
            "language": store.language(), "languages": LANGUAGES, "scan_minutes": store.scan_minutes(),
            "app_token": store.app_token(), "browse_root": str(settings.browse_root), "version": VERSION,
            "panel_language": store.panel_language(), **_subsource_settings()}


SECRET_SETTINGS = ("opensubtitles_api_key", "opensubtitles_password", "subdl_api_key")


def _subsource_settings() -> dict:
    """Keys and passwords are never sent back: only whether they are set, and the key's last 4 characters."""
    out = {"opensubtitles_user": store.get("opensubtitles_user") or ""}
    for k in SECRET_SETTINGS:
        v = store.get(k) or ""
        out[f"{k}_set"] = bool(v)
        if not k.endswith("password"):
            out[f"{k}_hint"] = v[-4:] if len(v) > 8 else ""
    return out


class SettingsIn(BaseModel):
    tmdb_token: str | None = None
    language: str | None = None
    scan_minutes: int | None = None
    panel_language: str | None = None
    opensubtitles_api_key: str | None = None
    opensubtitles_user: str | None = None
    opensubtitles_password: str | None = None
    subdl_api_key: str | None = None


@router.put("/settings", dependencies=[admin])
def put_settings(body: SettingsIn):
    if body.language is not None:
        if body.language not in LANGUAGES:
            raise HTTPException(400, t("lingua non supportata"))
        store.put("language", body.language)
    if body.panel_language is not None:
        if body.panel_language not in i18n.LANGS:
            raise HTTPException(400, t("lingua non supportata"))
        store.put("panel_language", body.panel_language)
    if body.scan_minutes is not None:
        if not 0 <= body.scan_minutes <= 24 * 60:
            raise HTTPException(400, t("intervallo non valido (0–1440 minuti)"))
        store.put("scan_minutes", body.scan_minutes)
    if body.tmdb_token is not None:
        store.put("tmdb_token", body.tmdb_token.strip())
    for k in (*SECRET_SETTINGS, "opensubtitles_user"):
        v = getattr(body, k)
        if v is not None:
            store.put(k, v if k.endswith("password") else v.strip())
    log.info("settings updated: %s", ", ".join(k for k, v in body.model_dump().items() if v is not None))
    return get_settings()


@router.post("/token/regenerate", dependencies=[admin])
def regenerate_token():
    token = store.regenerate_app_token()
    log.warning("app token regenerated: the Shield must be set up again")
    return {"app_token": token}


# ---------------------------------------------------------------- maintenance
@router.get("/logs", dependencies=[admin])
def logs(after: int = 0, level: str = "INFO", limit: int = Query(500, ge=1, le=2000)):
    return logbuffer.handler.since(after, level, limit)


@router.get("/backup", dependencies=[admin])
def backup(background: BackgroundTasks):
    fd, tmp = tempfile.mkstemp(suffix=".db", dir=settings.data_dir)
    os.close(fd)
    src = sqlite3.connect(settings.db_path)
    dst = sqlite3.connect(tmp)
    try:
        src.backup(dst)
    finally:
        dst.close()
        src.close()
    background.add_task(os.remove, tmp)
    name = f"filmografo-{datetime.now():%Y%m%d-%H%M}.db"
    return FileResponse(tmp, filename=name, media_type="application/vnd.sqlite3")


@router.get("/cache/images", dependencies=[admin])
def image_cache():
    size, count = _dir_size(settings.image_dir)
    return {"size": size, "files": count}


@router.delete("/cache/images", dependencies=[admin])
def clear_image_cache():
    size, count = _dir_size(settings.image_dir)
    if settings.image_dir.is_dir():
        shutil.rmtree(settings.image_dir, ignore_errors=True)
    log.info("image cache emptied (%d files)", count)
    return {"size": size, "files": count}


@router.post("/restart", dependencies=[admin])
def restart():
    """Exit; Docker's restart policy (always) starts the container again within seconds."""
    log.warning("restart requested from the control panel")
    threading.Timer(1.0, lambda: os._exit(0)).start()
    return {"ok": True}
