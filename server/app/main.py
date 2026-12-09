"""HTTP API. Media is only ever sent as the original file bytes (HTTP range requests)."""
from __future__ import annotations

import hmac
import logging
import mimetypes
import threading
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import Depends, FastAPI, HTTPException, Query, Request
from fastapi.responses import FileResponse, Response
from pydantic import BaseModel

from . import db, library, scanner
from .config import settings
from .streaming import range_response
from .tmdb import cached_image

log = logging.getLogger("filmografo")
VERSION = "1.0.0"

MEDIA_TYPES = {
    ".mkv": "video/x-matroska", ".mp4": "video/mp4", ".m4v": "video/mp4", ".mov": "video/quicktime",
    ".avi": "video/x-msvideo", ".ts": "video/mp2t", ".m2ts": "video/mp2t", ".webm": "video/webm",
    ".mpg": "video/mpeg", ".mpeg": "video/mpeg",
}
SUB_TYPES = {"srt": "application/x-subrip", "ass": "text/x-ssa", "ssa": "text/x-ssa", "vtt": "text/vtt",
             "sup": "application/pgs"}


@asynccontextmanager
async def lifespan(app: FastAPI):
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    db.init(settings.db_path)
    if not settings.token:
        log.warning("FILMOGRAFO_TOKEN is empty: the API is open to the whole LAN")
    if settings.scan_interval_min > 0:
        scanner.start_scheduler()
    yield


app = FastAPI(title="Filmografo", version=VERSION, lifespan=lifespan)


def auth(request: Request, t: str | None = Query(default=None)) -> None:
    if not settings.token:
        return
    header = request.headers.get("authorization", "")
    given = header[7:] if header.lower().startswith("bearer ") else (t or "")
    if not hmac.compare_digest(given.encode(), settings.token.encode()):
        raise HTTPException(401, "token non valido")


api = Depends(auth)


@app.get("/api/ping")
def ping():
    return {"name": "Filmografo", "version": VERSION}


# ------------------------------------------------------------------ browse
@app.get("/api/home", dependencies=[api])
def home():
    with db.connect() as con:
        return {"rows": library.home(con)}


@app.get("/api/movies", dependencies=[api])
def movies(sort: str = "title", reverse: bool = False):
    with db.connect() as con:
        return library.movies(con, sort, reverse)


@app.get("/api/shows", dependencies=[api])
def shows(sort: str = "title", reverse: bool = False):
    with db.connect() as con:
        return library.shows(con, sort, reverse)


@app.get("/api/items/{item_id}", dependencies=[api])
def item(item_id: int):
    with db.connect() as con:
        d = library.detail(con, item_id)
    if d is None:
        raise HTTPException(404, "non trovato")
    return d


@app.get("/api/shows/{show_id}/seasons/{season}", dependencies=[api])
def season(show_id: int, season: int):
    with db.connect() as con:
        return library.episodes(con, show_id, season)


@app.get("/api/next/{episode_id}", dependencies=[api])
def next_episode(episode_id: int):
    with db.connect() as con:
        return {"next": library.next_episode(con, episode_id)}


@app.get("/api/search", dependencies=[api])
def search(q: str = Query(min_length=1)):
    with db.connect() as con:
        return library.search(con, q)


@app.get("/api/collections", dependencies=[api])
def collections():
    with db.connect() as con:
        return library.collections(con)


@app.get("/api/collections/{cid:path}", dependencies=[api])
def collection(cid: str):
    with db.connect() as con:
        return library.collection_items(con, cid)


# ------------------------------------------------------------------ media
@app.api_route("/api/stream/{file_id}", methods=["GET", "HEAD"], dependencies=[api])
def stream(file_id: int, request: Request):
    """Original bytes, with HTTP Range support. No decoding, no remuxing, no transcoding."""
    with db.connect() as con:
        r = con.execute("SELECT path FROM file WHERE id=? AND missing=0", (file_id,)).fetchone()
    if not r or not Path(r["path"]).is_file():
        raise HTTPException(404, "file non trovato")
    path = Path(r["path"])
    return range_response(request, path, MEDIA_TYPES.get(path.suffix.lower(), "application/octet-stream"))


@app.get("/api/subs/{sub_id}", dependencies=[api])
def subtitle(sub_id: int):
    with db.connect() as con:
        r = con.execute("SELECT path, codec FROM sub_file WHERE id=?", (sub_id,)).fetchone()
    if not r or not Path(r["path"]).is_file():
        raise HTTPException(404, "sottotitolo non trovato")
    path = Path(r["path"])
    if r["codec"] == "sup":
        return FileResponse(path, media_type=SUB_TYPES["sup"])
    # Text subtitles: the player expects UTF-8, many Italian .srt files are Windows-1252.
    raw = path.read_bytes()
    for enc in ("utf-8-sig", "utf-16"):
        try:
            text = raw.decode(enc)
            if enc == "utf-16" and not raw.startswith((b"\xff\xfe", b"\xfe\xff")):
                raise UnicodeDecodeError(enc, raw, 0, 1, "no bom")
            break
        except UnicodeDecodeError:
            continue
    else:
        text = raw.decode("cp1252", errors="replace")
    return Response(text.encode("utf-8"), media_type=f"{SUB_TYPES.get(r['codec'], 'text/plain')}; charset=utf-8")


@app.get("/api/img/{kind}/{path:path}", dependencies=[api])
def image(kind: str, path: str):
    f = cached_image(kind, "/" + path)
    if f is None:
        raise HTTPException(404, "immagine non disponibile")
    return FileResponse(f, media_type=mimetypes.guess_type(f.name)[0] or "image/jpeg",
                        headers={"Cache-Control": "public, max-age=31536000, immutable"})


# ------------------------------------------------------------------ state
class ProgressIn(BaseModel):
    position_ms: int
    duration_ms: int
    file_id: int | None = None
    audio: str | None = None
    sub: str | None = None


@app.put("/api/progress/{item_id}", dependencies=[api])
def progress(item_id: int, body: ProgressIn):
    with db.connect() as con:
        if not con.execute("SELECT 1 FROM item WHERE id=? AND type IN ('movie','episode')", (item_id,)).fetchone():
            raise HTTPException(404, "non trovato")
        return library.save_progress(con, item_id, max(0, body.position_ms), max(0, body.duration_ms),
                                     body.file_id, body.audio, body.sub)


class WatchedIn(BaseModel):
    watched: bool = True
    season: int | None = None


@app.post("/api/watched/{item_id}", dependencies=[api])
def watched(item_id: int, body: WatchedIn):
    with db.connect() as con:
        if body.season is not None:
            n = library.set_season_watched(con, item_id, body.season, body.watched)
        else:
            n = library.set_watched(con, item_id, body.watched)
    return {"updated": n}


# ------------------------------------------------------------------ lists
class ListIn(BaseModel):
    name: str


@app.get("/api/lists", dependencies=[api])
def lists():
    with db.connect() as con:
        return [dict(r) for r in con.execute(
            "SELECT l.id, l.name, COUNT(li.item_id) AS count FROM list l LEFT JOIN list_item li ON li.list_id=l.id "
            "GROUP BY l.id ORDER BY l.id = 1 DESC, l.name")]


@app.post("/api/lists", dependencies=[api])
def create_list(body: ListIn):
    import time
    name = body.name.strip()
    if not name:
        raise HTTPException(400, "nome vuoto")
    with db.connect() as con:
        cur = con.execute("INSERT OR IGNORE INTO list(name, created_at) VALUES (?, ?)", (name, time.time()))
        lid = cur.lastrowid or con.execute("SELECT id FROM list WHERE name=?", (name,)).fetchone()["id"]
    return {"id": lid, "name": name}


@app.delete("/api/lists/{list_id}", dependencies=[api])
def delete_list(list_id: int):
    if list_id == db.WATCHLIST_ID:
        raise HTTPException(400, "la lista 'Da vedere' non si può eliminare")
    with db.connect() as con:
        con.execute("DELETE FROM list WHERE id=?", (list_id,))
    return {"ok": True}


@app.get("/api/lists/{list_id}", dependencies=[api])
def list_detail(list_id: int):
    with db.connect() as con:
        return library.list_items(con, list_id)


@app.put("/api/lists/{list_id}/items/{item_id}", dependencies=[api])
def list_add(list_id: int, item_id: int):
    import time
    with db.connect() as con:
        con.execute("INSERT OR IGNORE INTO list_item(list_id, item_id, added_at) VALUES (?,?,?)",
                    (list_id, item_id, time.time()))
    return {"ok": True}


@app.delete("/api/lists/{list_id}/items/{item_id}", dependencies=[api])
def list_remove(list_id: int, item_id: int):
    with db.connect() as con:
        con.execute("DELETE FROM list_item WHERE list_id=? AND item_id=?", (list_id, item_id))
    return {"ok": True}


# ------------------------------------------------------------------ admin
@app.post("/api/scan", dependencies=[api])
def scan(full: bool = False):
    s = scanner.status
    # A scan already under way covers this request; otherwise the next one does. Clients wait until
    # GET /api/scan reports this scan_id finished, then read its new_* counts.
    scan_id = s.scan_id if s.running else s.scan_id + 1
    threading.Thread(target=scanner.scan, kwargs={"full": full}, daemon=True).start()
    return {"started": True, "scan_id": scan_id}


@app.get("/api/scan", dependencies=[api])
def scan_status():
    s = scanner.status
    return {"running": s.running, "phase": s.phase, "files_seen": s.files_seen, "files_probed": s.files_probed,
            "scan_id": s.scan_id, "new_movies": s.new_movies, "new_shows": s.new_shows,
            "new_episodes": s.new_episodes,
            "started_at": s.started_at, "finished_at": s.finished_at, "errors": s.errors[-50:]}


class MatchIn(BaseModel):
    tmdb_id: int


@app.post("/api/items/{item_id}/match", dependencies=[api])
def rematch(item_id: int, body: MatchIn):
    """Fix a wrong TMDB match: pin every file of the item to the given TMDB id."""
    with db.connect() as con:
        it = con.execute("SELECT type FROM item WHERE id=?", (item_id,)).fetchone()
        if not it:
            raise HTTPException(404, "non trovato")
        if it["type"] == "show":
            paths = [r["path"] for r in con.execute(
                "SELECT f.path FROM file f JOIN item e ON e.id=f.item_id WHERE e.parent_id=?", (item_id,))]
        else:
            paths = [r["path"] for r in con.execute("SELECT path FROM file WHERE item_id=?", (item_id,))]
        for p in paths:
            con.execute("INSERT OR REPLACE INTO override(path, type, tmdb_id) VALUES (?,?,?)",
                        (p, "show" if it["type"] in ("show", "episode") else "movie", body.tmdb_id))
    n = scanner.rematch(paths)
    return {"rematched": n}
