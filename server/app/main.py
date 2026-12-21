"""HTTP API. Media is only ever sent as the original file bytes (HTTP range requests)."""
from __future__ import annotations

import logging
import mimetypes
import threading
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, HTTPException, Query, Request
from fastapi.responses import FileResponse, Response
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from . import admin, db, extras, i18n, library, logbuffer, scanner, speedtest, store, subsources
from .auth import api
from .i18n import t
from .config import settings
from .streaming import range_response
from .tmdb import cached_image
from .version import VERSION

log = logging.getLogger("filmografo")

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
    logbuffer.install()
    db.init(settings.db_path)
    store.init()
    if not store.app_token():
        log.warning("no app token set: the API is open to the whole LAN")
    # FILMOGRAFO_SCAN_MINUTES=0 in the environment turns the scheduler off entirely (tests); otherwise the
    # interval comes from the control panel's settings.
    if settings.scan_interval_min > 0:
        scanner.start_scheduler()
    udp = await speedtest.start_udp_echo()
    log.info("Filmografo %s started", VERSION)
    yield
    if udp is not None:
        udp.close()


app = FastAPI(title="Filmografo", version=VERSION, lifespan=lifespan)
app.add_middleware(i18n.Middleware)  # language of server-made text, from each request's Accept-Language
app.include_router(speedtest.router)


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
        raise HTTPException(404, t("non trovato"))
    return d


@app.get("/api/items/{item_id}/extras", dependencies=[api])
def item_extras(item_id: int):
    """A film's bonus content, in sections (one per folder of the extras library)."""
    with db.connect() as con:
        d = extras.for_item(con, item_id)
    if d is None:
        raise HTTPException(404, t("non trovato"))
    return d


@app.get("/api/extras/{extra_id}", dependencies=[api])
def extra(extra_id: int):
    """One bonus clip, shaped like a title's detail (type "extra") so the player handles it the same way."""
    with db.connect() as con:
        d = extras.detail(con, extra_id)
    if d is None:
        raise HTTPException(404, t("non trovato"))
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


@app.get("/api/person", dependencies=[api])
def person(name: str = Query(min_length=1), id: int | None = None):
    with db.connect() as con:
        return library.person(con, id, name)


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
        raise HTTPException(404, t("file non trovato"))
    path = Path(r["path"])
    return range_response(request, path, MEDIA_TYPES.get(path.suffix.lower(), "application/octet-stream"))


@app.api_route("/api/extras/{extra_id}/stream", methods=["GET", "HEAD"], dependencies=[api])
def extra_stream(extra_id: int, request: Request):
    """A bonus clip's original bytes, exactly like /api/stream."""
    with db.connect() as con:
        r = con.execute("SELECT path FROM extra WHERE id=? AND missing=0", (extra_id,)).fetchone()
    if not r or not Path(r["path"]).is_file():
        raise HTTPException(404, t("file non trovato"))
    path = Path(r["path"])
    return range_response(request, path, MEDIA_TYPES.get(path.suffix.lower(), "application/octet-stream"))


@app.get("/api/subs/{sub_id}", dependencies=[api])
def subtitle(sub_id: int):
    with db.connect() as con:
        r = con.execute("SELECT path, codec FROM sub_file WHERE id=?", (sub_id,)).fetchone()
    if not r or not Path(r["path"]).is_file():
        raise HTTPException(404, t("sottotitolo non trovato"))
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


def _search_langs(langs: str | None) -> list[str]:
    """'ita,eng' from the client; by default the client's language first, then English."""
    codes = [c for c in (subsources.lang3(x.strip()) for x in (langs or "").split(",")) if c]
    if not codes:
        codes = ["eng"] if i18n.lang() == "en" else ["ita", "eng"]
    return list(dict.fromkeys(codes))[:4]


def _sub_context(file_id: int, langs: str | None, q: str | None = None) -> subsources.SearchContext:
    with db.connect() as con:
        try:
            return subsources.context_for(con, file_id, _search_langs(langs), q)
        except KeyError:
            raise HTTPException(404, t("file non trovato"))


@app.get("/api/files/{file_id}/subs/search", dependencies=[api])
def subs_search(file_id: int, langs: str | None = None, q: str | None = None):
    """Subtitles for this file from OpenSubtitles / SubDL (the ones set up in the panel)."""
    ctx = _sub_context(file_id, langs, q)
    try:
        return subsources.search_all(ctx)
    except subsources.SubError as e:
        raise HTTPException(400, str(e))


class SubDownloadIn(BaseModel):
    provider: str
    ref: str
    lang: str | None = None
    forced: bool = False
    sdh: bool = False
    label: str | None = None


@app.post("/api/files/{file_id}/subs/download", dependencies=[api])
def subs_download(file_id: int, body: SubDownloadIn):
    """Download one search result into the data folder; it plays from then on like a sidecar file."""
    ctx = _sub_context(file_id, body.lang)
    try:
        with db.connect() as con:
            sub, remaining = subsources.download(con, file_id, ctx, body.provider, body.ref,
                                                 lang=subsources.lang3(body.lang), forced=body.forced,
                                                 sdh=body.sdh, label=body.label)
    except subsources.SubError as e:
        raise HTTPException(400, str(e))
    return {"sub": sub, "remaining": remaining}


@app.get("/api/img/{kind}/{path:path}", dependencies=[api])
def image(kind: str, path: str):
    f = cached_image(kind, "/" + path)
    if f is None:
        raise HTTPException(404, t("immagine non disponibile"))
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
            raise HTTPException(404, t("non trovato"))
        return library.save_progress(con, item_id, max(0, body.position_ms), max(0, body.duration_ms),
                                     body.file_id, body.audio, body.sub)


@app.post("/api/progress/{item_id}/reset", dependencies=[api])
def reset_progress(item_id: int):
    with db.connect() as con:
        if not con.execute("SELECT 1 FROM item WHERE id=? AND type IN ('movie','episode')", (item_id,)).fetchone():
            raise HTTPException(404, t("non trovato"))
        library.reset_progress(con, item_id)
    return {"ok": True}


@app.put("/api/extras/{extra_id}/progress", dependencies=[api])
def extra_progress(extra_id: int, body: ProgressIn):
    with db.connect() as con:
        r = extras.save_progress(con, extra_id, max(0, body.position_ms), max(0, body.duration_ms), body.audio, body.sub)
    if r is None:
        raise HTTPException(404, t("non trovato"))
    return r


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
        return [{**dict(r), "name": library.list_name(r["id"], r["name"])} for r in con.execute(
            "SELECT l.id, l.name, COUNT(li.item_id) AS count FROM list l LEFT JOIN list_item li ON li.list_id=l.id "
            "GROUP BY l.id ORDER BY l.id = 1 DESC, l.name")]


@app.post("/api/lists", dependencies=[api])
def create_list(body: ListIn):
    import time
    name = body.name.strip()
    if not name:
        raise HTTPException(400, t("nome vuoto"))
    with db.connect() as con:
        cur = con.execute("INSERT OR IGNORE INTO list(name, created_at) VALUES (?, ?)", (name, time.time()))
        lid = cur.lastrowid or con.execute("SELECT id FROM list WHERE name=?", (name,)).fetchone()["id"]
    return {"id": lid, "name": name}


@app.patch("/api/lists/{list_id}", dependencies=[api])
def rename_list(list_id: int, body: ListIn):
    name = body.name.strip()
    if not name:
        raise HTTPException(400, t("nome vuoto"))
    with db.connect() as con:
        if con.execute("SELECT 1 FROM list WHERE name=? AND id<>?", (name, list_id)).fetchone():
            raise HTTPException(409, t("esiste già una lista con questo nome"))
        if con.execute("UPDATE list SET name=? WHERE id=?", (name, list_id)).rowcount == 0:
            raise HTTPException(404, t("lista non trovata"))
    return {"id": list_id, "name": name}


@app.delete("/api/lists/{list_id}", dependencies=[api])
def delete_list(list_id: int):
    if list_id == db.WATCHLIST_ID:
        raise HTTPException(400, t("la lista 'Da vedere' non si può eliminare"))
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
    n = scanner.set_match(item_id, body.tmdb_id)
    if n is None:
        raise HTTPException(404, t("non trovato"))
    return {"rematched": n}


# ------------------------------------------------------------------ control panel
app.include_router(admin.router)

STATIC = Path(__file__).parent / "static"
app.mount("/static", StaticFiles(directory=STATIC), name="static")


@app.middleware("http")
async def revalidate_static(request: Request, call_next):
    """The panel's files change with each server update: browsers must check (a cheap 304) before reusing them."""
    response = await call_next(request)
    if request.url.path.startswith("/static/"):
        response.headers["Cache-Control"] = "no-cache"
    return response


@app.get("/", include_in_schema=False)
def panel():
    return FileResponse(STATIC / "index.html", headers={"Cache-Control": "no-cache"})
