"""Subtitles from the internet (OpenSubtitles.com, SubDL) and uploaded by hand.

The NAS volume is mounted read-only, so these files live in the data folder (`settings.subs_dir`), one folder
per video file, and are listed in `sub_file` with `source` 'download' or 'upload'. A rescan only replaces the
'sidecar' rows. Files are stored exactly as received; `/api/subs/{id}` turns text subtitles into UTF-8 when
it serves them, as it does for sidecars.
"""
from __future__ import annotations

import contextvars
import io
import logging
import re
import shutil
import struct
import threading
import time
import uuid
import zipfile
from concurrent.futures import ThreadPoolExecutor, wait
from dataclasses import asdict, dataclass, field
from pathlib import Path

import httpx

from . import db, store
from .config import settings
from .i18n import t
from .version import VERSION

log = logging.getLogger("filmografo.subs")

TEXT_EXTS = {"srt", "ass", "ssa", "vtt"}
UPLOAD_EXTS = TEXT_EXTS | {"sup"}
MAX_TEXT = 5 * 1024 * 1024        # a text subtitle bigger than this is not a subtitle
MAX_UPLOAD = 20 * 1024 * 1024     # PGS (.sup) files are images and can be large
TIMEOUT = 15
PROVIDER_NAMES = {"opensubtitles": "OpenSubtitles", "subdl": "SubDL"}

# ISO 639-2 (as stored in sub_file.lang, like the sidecar names give it) <-> ISO 639-1 (what the providers use).
LANG3 = {
    "it": "ita", "en": "eng", "fr": "fre", "de": "ger", "es": "spa", "pt": "por", "ja": "jpn", "nl": "dut",
    "sv": "swe", "da": "dan", "no": "nor", "fi": "fin", "pl": "pol", "ru": "rus", "el": "gre", "tr": "tur",
    "zh": "chi", "ko": "kor", "ar": "ara", "he": "heb", "cs": "cze", "hu": "hun", "ro": "rum", "hr": "hrv",
    "sl": "slv", "sr": "srp",
}
LANG2 = {v: k for k, v in LANG3.items()} | {"fra": "fr", "deu": "de", "nld": "nl", "zho": "zh", "ces": "cs",
                                            "ron": "ro", "ell": "el"}


def lang3(code: str | None) -> str | None:
    if not code:
        return None
    c = code.lower().split("-")[0]
    return LANG3.get(c) or (c if len(c) == 3 else None)


def lang2(code: str) -> str | None:
    c = code.lower()
    return c if c in LANG3 else LANG2.get(c)


class SubError(Exception):
    """A message for the user (already in their language)."""


# ---------------------------------------------------------------- what we search for
@dataclass
class SearchContext:
    kind: str                       # "movie" or "episode"
    title: str
    original_title: str | None = None
    year: int | None = None
    tmdb_id: int | None = None      # the film's, or the series' for an episode
    season: int | None = None
    episode: int | None = None
    path: Path | None = None
    size: int = 0
    langs: list[str] = field(default_factory=lambda: ["ita"])  # ISO 639-2, in order of preference
    query: str | None = None        # typed by hand: replaces the title (and the TMDB id) in the search

    @property
    def keywords(self) -> str:
        return self.query or self.original_title or self.title


@dataclass
class Result:
    provider: str
    ref: str                        # what download() needs; opaque for the clients
    lang: str | None                # ISO 639-2
    name: str                       # release name, or the subtitle's file name
    format: str = "srt"
    downloads: int = 0
    sdh: bool = False
    forced: bool = False
    hash_match: bool = False        # made for this exact file (OpenSubtitles' moviehash): in sync for sure
    ai: bool = False                # machine or AI translated

    def to_json(self) -> dict:
        return {**asdict(self), "provider_name": PROVIDER_NAMES[self.provider]}


def context_for(con, file_id: int, langs: list[str], query: str | None = None) -> SearchContext:
    r = con.execute("SELECT f.path, f.size, i.type, i.title, i.original_title, i.year, i.tmdb_id, i.season, "
                    "i.episode, i.parent_id FROM file f JOIN item i ON i.id=f.item_id WHERE f.id=?",
                    (file_id,)).fetchone()
    if r is None:
        raise KeyError(file_id)
    ctx = SearchContext(kind="episode" if r["type"] == "episode" else "movie", title=r["title"],
                        original_title=r["original_title"], year=r["year"], tmdb_id=r["tmdb_id"],
                        path=Path(r["path"]), size=r["size"], langs=langs, query=query or None)
    if r["type"] == "episode":
        ctx.season, ctx.episode = r["season"], r["episode"]
        show = con.execute("SELECT title, original_title, year, tmdb_id FROM item WHERE id=?",
                           (r["parent_id"],)).fetchone() if r["parent_id"] else None
        ctx.tmdb_id = show["tmdb_id"] if show else None
        if show:
            ctx.title, ctx.original_title, ctx.year = show["title"], show["original_title"], show["year"]
    return ctx


def moviehash(path: Path, size: int | None = None) -> str | None:
    """OpenSubtitles' hash: the size plus the 64-bit little-endian words of the first and last 64 KiB."""
    chunk = 64 * 1024
    try:
        size = size or path.stat().st_size
        if size < chunk * 2:
            return None
        h = size
        with path.open("rb") as f:
            for offset in (0, size - chunk):
                f.seek(offset)
                buf = f.read(chunk)
                for (word,) in struct.iter_unpack("<Q", buf):
                    h = (h + word) & 0xFFFFFFFFFFFFFFFF
        return f"{h:016x}"
    except OSError:
        return None


# ---------------------------------------------------------------- zip files
_EPISODE_TAG = re.compile(r"s(\d{1,2})[ ._-]?e(\d{1,3})|(\d{1,2})x(\d{2,3})", re.IGNORECASE)


def pick_from_zip(data: bytes, season: int | None = None, episode: int | None = None) -> tuple[bytes, str, str]:
    """(bytes, extension, name) of the subtitle in a zip: the episode's if the zip holds a whole season,
    otherwise the largest. Names inside the zip are only read, never used as paths."""
    try:
        zf = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile:
        raise SubError(t("il file scaricato non è un sottotitolo valido"))
    entries = [i for i in zf.infolist() if not i.is_dir() and i.filename.rsplit(".", 1)[-1].lower() in TEXT_EXTS]
    if not entries:
        raise SubError(t("nessun sottotitolo nel file scaricato"))
    if season is not None and episode is not None:
        def is_ep(i: zipfile.ZipInfo) -> bool:
            m = _EPISODE_TAG.search(i.filename.rsplit("/", 1)[-1])
            if not m:
                return False
            s, e = (m.group(1), m.group(2)) if m.group(1) else (m.group(3), m.group(4))
            return int(s) == season and int(e) == episode
        tagged = [i for i in entries if _EPISODE_TAG.search(i.filename.rsplit("/", 1)[-1])]
        if tagged:  # a season pack: only this episode's file will do
            entries = [i for i in tagged if is_ep(i)]
            if not entries:
                raise SubError(t("in questo pacchetto non c'è l'episodio"))
    best = max(entries, key=lambda i: i.file_size)
    if best.file_size > MAX_TEXT:
        raise SubError(t("sottotitolo troppo grande"))
    with zf.open(best) as f:
        raw = f.read(MAX_TEXT + 1)
    if len(raw) > MAX_TEXT:
        raise SubError(t("sottotitolo troppo grande"))
    name = best.filename.rsplit("/", 1)[-1]
    return raw, name.rsplit(".", 1)[-1].lower(), name


# ---------------------------------------------------------------- providers
def _http(**kw) -> httpx.Client:
    headers = {"User-Agent": f"Filmografo v{VERSION}", "Accept": "application/json"} | kw.pop("headers", {})
    return httpx.Client(timeout=TIMEOUT, follow_redirects=True, headers=headers, **kw)


def _fetch(url: str, limit: int = MAX_TEXT * 4) -> bytes:
    with _http() as c, c.stream("GET", url) as r:
        r.raise_for_status()
        out = bytearray()
        for part in r.iter_bytes():
            out += part
            if len(out) > limit:
                raise SubError(t("sottotitolo troppo grande"))
        return bytes(out)


class OpenSubtitles:
    """REST API v1. Search needs the consumer API key; downloads count against the account's daily quota."""
    name = "opensubtitles"
    API = "https://api.opensubtitles.com/api/v1"
    _login: dict = {}       # (key, user) -> (token, base url, expires)
    _lock = threading.Lock()

    def __init__(self, api_key: str, user: str = "", password: str = ""):
        self.api_key, self.user, self.password = api_key, user, password

    @property
    def enabled(self) -> bool:
        return bool(self.api_key)

    def _client(self, base: str | None = None, token: str | None = None) -> httpx.Client:
        headers = {"Api-Key": self.api_key}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        return _http(base_url=base or self.API, headers=headers)

    def login(self, force: bool = False) -> tuple[str | None, str]:
        """(token, API base) for downloads; no account set: (None, default base)."""
        if not (self.user and self.password):
            return None, self.API
        key = (self.api_key, self.user, self.password)
        with self._lock:
            cached = self._login.get(key)
            if cached and not force and cached[2] > time.time():
                return cached[0], cached[1]
            with self._client() as c:
                r = c.post("/login", json={"username": self.user, "password": self.password})
            if r.status_code in (400, 401, 403):
                raise SubError(t("OpenSubtitles: nome utente o password errati"))
            if r.status_code == 429:  # logins are limited (about 1 a second): the cached one is normally used
                raise SubError(t("OpenSubtitles: troppe richieste, riprova tra poco"))
            r.raise_for_status()
            j = r.json()
            base = f"https://{j['base_url']}/api/v1" if j.get("base_url") else self.API
            self._login[key] = (j["token"], base, time.time() + 20 * 3600)
            return j["token"], base

    def search(self, ctx: SearchContext) -> list[Result]:
        langs = sorted({c for c in (lang2(x) for x in ctx.langs) if c})
        # TMDB numbers films and episodes separately (film 68 is Brazil, episode 68 a Star Wars: Droids one):
        # without the type, a film's search also returns the episode with the same id.
        params: dict = {"languages": ",".join(langs), "type": ctx.kind}
        if ctx.query:
            params["query"] = ctx.query
            if ctx.kind == "episode":
                params |= {"season_number": ctx.season, "episode_number": ctx.episode}
        elif ctx.kind == "episode" and ctx.tmdb_id:
            params |= {"parent_tmdb_id": ctx.tmdb_id, "season_number": ctx.season, "episode_number": ctx.episode}
        elif ctx.tmdb_id:
            params["tmdb_id"] = ctx.tmdb_id
        else:
            params["query"] = ctx.keywords
            if ctx.year and ctx.kind == "movie":
                params["year"] = ctx.year
        if ctx.path and (h := moviehash(ctx.path, ctx.size)):
            params["moviehash"] = h
        # The API asks for sorted, lowercase parameters (otherwise it answers with a redirect).
        params = {k: str(v).lower() for k, v in sorted(params.items()) if v is not None}
        with self._client() as c:
            r = c.get("/subtitles", params=params)
        if r.status_code in (401, 403):
            raise SubError(t("OpenSubtitles: chiave API non valida"))
        r.raise_for_status()
        out = []
        for d in r.json().get("data", []):
            a = d.get("attributes", {})
            files = a.get("files") or []
            if not files:
                continue
            out.append(Result(
                provider=self.name, ref=str(files[0]["file_id"]), lang=lang3(a.get("language")),
                name=a.get("release") or files[0].get("file_name") or "", format=a.get("format") or "srt",
                downloads=int(a.get("download_count") or 0), sdh=bool(a.get("hearing_impaired")),
                forced=bool(a.get("foreign_parts_only")), hash_match=bool(a.get("moviehash_match")),
                ai=bool(a.get("ai_translated") or a.get("machine_translated"))))
        return out

    def download(self, ref: str, ctx: SearchContext) -> tuple[bytes, str, str, int | None]:
        if not ref.isdigit():
            raise SubError(t("sottotitolo non trovato"))
        for attempt in (0, 1):
            token, base = self.login(force=attempt == 1)
            with self._client(base, token) as c:
                r = c.post("/download", json={"file_id": int(ref)})
            if r.status_code == 401 and token and attempt == 0:
                continue  # the cached login expired: log in again once
            break
        if r.status_code in (406, 429):
            raise SubError(t("OpenSubtitles: download giornalieri esauriti ({msg})",
                             msg=(r.json().get("message") if r.headers.get("content-type", "").startswith("application/json") else "") or r.status_code))
        if r.status_code in (401, 403):
            raise SubError(t("OpenSubtitles: accesso negato (controlla chiave API e account)"))
        r.raise_for_status()
        j = r.json()
        data = _fetch(j["link"], MAX_TEXT)
        name = j.get("file_name") or f"{ref}.srt"
        ext = name.rsplit(".", 1)[-1].lower() if "." in name else "srt"
        return data, ext if ext in TEXT_EXTS else "srt", name, j.get("remaining")

    def test(self) -> str:
        # The cached login is reused: it is keyed by key, user and password, so changed credentials log in again.
        token, base = self.login()
        with self._client(base, token) as c:
            r = c.get("/infos/user" if token else "/infos/formats")
        if r.status_code in (401, 403):
            raise SubError(t("OpenSubtitles: chiave API non valida"))
        r.raise_for_status()
        if not token:
            return t("OpenSubtitles: chiave valida (senza account i download sono limitati)")
        u = r.json().get("data", {})
        return t("OpenSubtitles: collegato, {n} download rimasti oggi", n=u.get("remaining_downloads", "?"))


class SubDL:
    """api.subdl.com: needs a free API key."""
    name = "subdl"
    API = "https://api.subdl.com/api/v1/subtitles"
    DL = "https://dl.subdl.com"

    def __init__(self, api_key: str):
        self.api_key = api_key

    @property
    def enabled(self) -> bool:
        return bool(self.api_key)

    def search(self, ctx: SearchContext) -> list[Result]:
        langs = [c.upper() for c in (lang2(x) for x in ctx.langs) if c]
        params: dict = {"api_key": self.api_key, "languages": ",".join(langs), "subs_per_page": 30,
                        "type": "tv" if ctx.kind == "episode" else "movie"}
        if ctx.tmdb_id and not ctx.query:
            params["tmdb_id"] = ctx.tmdb_id
        else:
            params["film_name"] = ctx.keywords
            if ctx.year and ctx.kind == "movie" and not ctx.query:
                params["year"] = ctx.year
        if ctx.kind == "episode":
            params |= {"season_number": ctx.season, "episode_number": ctx.episode}
        with _http() as c:
            r = c.get(self.API, params=params)
        if r.status_code in (401, 403):
            raise SubError(t("SubDL: chiave API non valida"))
        r.raise_for_status()
        j = r.json()
        if not j.get("status"):
            msg = str(j.get("error") or "")
            if "api" in msg.lower() and "key" in msg.lower():
                raise SubError(t("SubDL: chiave API non valida"))
            return []  # "can't find movie or tv"
        out = []
        for s in j.get("subtitles", []):
            url = s.get("url") or ""
            if not re.fullmatch(r"/subtitle/[\w.-]+\.zip", url):
                continue
            out.append(Result(
                provider=self.name, ref=url, lang=lang3(s.get("language")), name=s.get("release_name") or s.get("name") or "",
                sdh=bool(s.get("hi"))))
        return out

    def download(self, ref: str, ctx: SearchContext) -> tuple[bytes, str, str, int | None]:
        if not re.fullmatch(r"/subtitle/[\w.-]+\.zip", ref):
            raise SubError(t("sottotitolo non trovato"))
        data, ext, name = pick_from_zip(_fetch(self.DL + ref), ctx.season, ctx.episode)
        return data, ext, name, None

    def test(self) -> str:
        with _http() as c:
            r = c.get(self.API, params={"api_key": self.api_key, "tmdb_id": 949, "type": "movie", "subs_per_page": 1})
        j = r.json() if r.headers.get("content-type", "").startswith("application/json") else {}
        if r.status_code in (401, 403) or (not j.get("status") and "key" in str(j.get("error", "")).lower()):
            raise SubError(t("SubDL: chiave API non valida"))
        return t("SubDL: chiave valida")


def providers() -> dict:
    """The sources configured in the control panel, by name."""
    out: dict = {}
    os_ = OpenSubtitles(store.get("opensubtitles_api_key") or "", store.get("opensubtitles_user") or "",
                        store.get("opensubtitles_password") or "")
    if os_.enabled:
        out[os_.name] = os_
    sd = SubDL(store.get("subdl_api_key") or "")
    if sd.enabled:
        out[sd.name] = sd
    return out


def search_all(ctx: SearchContext, available: dict | None = None) -> dict:
    """Every configured source at once; one that fails is listed in `errors`, the others still answer."""
    available = providers() if available is None else available
    if not available:
        raise SubError(t("nessuna fonte di sottotitoli configurata"))
    results: list[Result] = []
    errors: list[dict] = []
    pool = ThreadPoolExecutor(max_workers=len(available))
    # Each search runs in the request's context, so its messages come out in the client's language.
    futures = {pool.submit(contextvars.copy_context().run, p.search, ctx): name for name, p in available.items()}
    done, pending = wait(futures, timeout=TIMEOUT + 5)
    pool.shutdown(wait=False, cancel_futures=True)
    for f in futures:
        name = futures[f]
        if f in pending:
            errors.append({"provider": name, "message": t("{name}: nessuna risposta", name=PROVIDER_NAMES[name])})
            continue
        try:
            results += f.result()
        except SubError as e:
            errors.append({"provider": name, "message": str(e)})
        except Exception as e:  # network, bad JSON/XML: show it, keep the other sources
            log.warning("subtitle search on %s failed: %s", name, e)
            errors.append({"provider": name, "message": t("{name}: ricerca non riuscita", name=PROVIDER_NAMES[name])})
    order = {code: i for i, code in enumerate(ctx.langs)}
    results.sort(key=lambda r: (not r.hash_match, order.get(r.lang or "", len(order)), r.ai, -r.downloads))
    return {"results": [r.to_json() for r in results], "errors": errors}


def download(con, file_id: int, ctx: SearchContext, provider: str, ref: str, *, lang: str | None,
             forced: bool, sdh: bool, label: str | None, available: dict | None = None) -> tuple[dict, int | None]:
    available = providers() if available is None else available
    p = available.get(provider)
    if p is None:
        raise SubError(t("fonte di sottotitoli non configurata"))
    try:
        data, ext, name, remaining = p.download(ref, ctx)
    except SubError:
        raise
    except Exception as e:
        log.warning("subtitle download from %s failed: %s", provider, e)
        raise SubError(t("download non riuscito"))
    if not data.strip():
        raise SubError(t("il file scaricato non è un sottotitolo valido"))
    sub = save_sub(con, file_id, data, ext, lang=lang, forced=forced, sdh=sdh, source="download",
                   provider=provider, label=label or name)
    log.info("subtitle downloaded from %s for file %s (%s, %s)", provider, file_id, lang, label or name)
    return sub, remaining


# ---------------------------------------------------------------- storage
def save_sub(con, file_id: int, data: bytes, ext: str, *, lang: str | None, forced: bool, sdh: bool, source: str,
             provider: str | None = None, label: str | None = None) -> dict:
    folder = settings.subs_dir / str(file_id)
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / f"{uuid.uuid4().hex[:12]}.{ext}"
    path.write_bytes(data)
    cur = con.execute(
        "INSERT INTO sub_file(file_id, path, lang, forced, sdh, codec, source, provider, label, added_at) "
        "VALUES (?,?,?,?,?,?,?,?,?,?)",
        (file_id, str(path), lang, int(forced), int(sdh), ext, source, provider, label, time.time()))
    return sub_json(con.execute("SELECT * FROM sub_file WHERE id=?", (cur.lastrowid,)).fetchone())


def sub_json(s) -> dict:
    """One external subtitle as the TV app and the panel get it."""
    keys = s.keys()
    return {"id": s["id"], "lang": s["lang"], "forced": bool(s["forced"]), "sdh": bool(s["sdh"]),
            "codec": s["codec"], "url": f"/api/subs/{s['id']}",
            "source": s["source"] if "source" in keys else "sidecar",
            "provider": s["provider"] if "provider" in keys else None,
            "label": s["label"] if "label" in keys else None}


def delete_sub(con, sub_id: int) -> bool:
    """Only subtitles in the data folder can go: the NAS volume is read-only."""
    r = con.execute("SELECT path, source FROM sub_file WHERE id=?", (sub_id,)).fetchone()
    if r is None:
        raise KeyError(sub_id)
    if r["source"] == "sidecar":
        return False
    path = Path(r["path"])
    if path.is_relative_to(settings.subs_dir):
        path.unlink(missing_ok=True)
    con.execute("DELETE FROM sub_file WHERE id=?", (sub_id,))
    return True


def sweep_orphans() -> int:
    """Remove the folders of video files the database no longer knows (after 'remove missing files')."""
    if not settings.subs_dir.is_dir():
        return 0
    with db.connect() as con:
        known = {str(r["id"]) for r in con.execute("SELECT id FROM file")}
    gone = 0
    for d in settings.subs_dir.iterdir():
        if d.is_dir() and d.name not in known:
            shutil.rmtree(d, ignore_errors=True)
            gone += 1
    return gone
