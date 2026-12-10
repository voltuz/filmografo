"""TMDB metadata: Italian first, English fallback for empty fields."""
from __future__ import annotations

import logging
import threading
import time
from pathlib import Path

import httpx

from .config import settings
from .i18n import t
from .naming import normalize

log = logging.getLogger("filmografo.tmdb")
API = "https://api.themoviedb.org/3"
IMG = "https://image.tmdb.org/t/p"
IMAGE_SIZES = {"poster": "w500", "backdrop": "w1280", "still": "w780", "profile": "w185", "original": "original"}


class TMDB:
    def __init__(self, token: str, language: str = "it-IT"):
        self.language = language
        self.fallback = "en-US"
        # Posters with text in the metadata language first, then English, then textless.
        self.lang2 = language.split("-")[0]
        self.image_langs = list(dict.fromkeys([self.lang2, "en"]))
        self.enabled = bool(token)
        self._client = httpx.Client(
            base_url=API, timeout=20,
            headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
        )
        self._lock = threading.Lock()
        self._last = 0.0

    def _get(self, path: str, **params) -> dict | None:
        if not self.enabled:
            return None
        for attempt in range(4):
            with self._lock:  # stay well under TMDB's rate limit
                wait = 0.03 - (time.monotonic() - self._last)
                if wait > 0:
                    time.sleep(wait)
                self._last = time.monotonic()
            try:
                r = self._client.get(path, params=params)
            except httpx.HTTPError as e:
                log.warning("TMDB %s failed: %s", path, e)
                time.sleep(1 + attempt)
                continue
            if r.status_code == 429:
                time.sleep(float(r.headers.get("Retry-After", 2)))
                continue
            if r.status_code == 404:
                return None
            r.raise_for_status()
            return r.json()
        return None

    # ---------- search ----------
    def match(self, kind: str, candidates: list[tuple[str, int | None]]) -> int | None:
        """Pick a TMDB id from (title, year) candidates, best first.

        Pass 1 accepts only an exact title match (any language) with a compatible year,
        pass 2 an exact title match with any year, pass 3 a year match, and finally the
        most popular result for the first candidate that returned anything."""
        path, year_param, date_key = (("/search/movie", "year", "release_date") if kind == "movie"
                                      else ("/search/tv", "first_air_date_year", "first_air_date"))
        searched: list[tuple[str, int | None, list[dict]]] = []
        year_hits: list[dict] = []
        for title, year in candidates:
            results: list[dict] = []
            if year:
                results = self._results(path, title, **{year_param: year})
                year_hits += [r for r in results[:1] if _year_ok(r, year, date_key, strict=True)]
            results += [r for r in self._results(path, title) if r["id"] not in {x["id"] for x in results}]
            searched.append((title, year, results))
        # Pass 1: exact title (+ compatible year) across *all* name candidates. Several films can
        # share a title (Oldboy 2003 / 2013); with no year to go on, the one with most votes wins.
        exact = [r for title, year, results in searched for r in results
                 if _exact(r, title) and _year_ok(r, year, date_key, strict=bool(year))]
        if exact:
            return max(exact, key=lambda r: r.get("vote_count", 0))["id"]
        # Pass 2: TMDB's own top hit when the release year is known. Foreign films are listed under
        # their Italian/original titles, so 'Bicycle Thieves 1948' finds 'Ladri di biciclette' here,
        # while an exact-title match from another year would be wrong.
        if year_hits:
            return year_hits[0]["id"]
        for title, year, results in searched:
            exact = [r for r in results if _exact(r, title)]
            if exact:
                return max(exact, key=lambda r: r.get("vote_count", 0))["id"]
        for title, year, results in searched:
            for r in results:
                if year and _year_ok(r, year, date_key, strict=True) and _overlap(r, title):
                    return r["id"]
        for title, year, results in searched:
            if results:
                return results[0]["id"]  # TMDB's relevance order, not popularity
        return None

    def search(self, kind: str, query: str, year: int | None = None) -> list[dict]:
        """Candidates for the control panel's "fix match" dialog."""
        path, year_param, date_key = (("/search/movie", "year", "release_date") if kind == "movie"
                                      else ("/search/tv", "first_air_date_year", "first_air_date"))
        results = self._results(path, query, **({year_param: year} if year else {}))
        return [{
            "id": r["id"],
            "title": r.get("title") or r.get("name"),
            "original_title": r.get("original_title") or r.get("original_name"),
            "year": _year(r.get(date_key)),
            "overview": r.get("overview"),
            "poster": f"{IMG}/w185{r['poster_path']}" if r.get("poster_path") else None,
        } for r in results]

    def test(self) -> tuple[bool, str]:
        if not self.enabled:
            return False, t("nessun token impostato")
        try:
            r = self._client.get("/configuration")
        except httpx.HTTPError as e:
            return False, t("TMDB non raggiungibile: {error}", error=e)
        if r.status_code == 401:
            return False, t("token non valido")
        if r.status_code != 200:
            return False, t("risposta inattesa ({status})", status=r.status_code)
        return True, t("connessione riuscita")

    def _results(self, path: str, title: str, **extra) -> list[dict]:
        if not title:
            return []
        data = self._get(path, query=title, language=self.language, include_adult="false", **extra)
        return ((data or {}).get("results") or [])[:10]

    # ---------- details ----------
    def movie(self, tmdb_id: int) -> dict | None:
        d = self._get(f"/movie/{tmdb_id}", language=self.language, append_to_response="credits,images",
                      include_image_language=",".join(self.image_langs + ["null"]))
        if not d:
            return None
        en = None
        if not d.get("overview") or not d.get("poster_path"):
            en = self._get(f"/movie/{tmdb_id}", language=self.fallback) or {}
        crew = (d.get("credits") or {}).get("crew", [])
        return {
            "tmdb_id": tmdb_id,
            "title": d.get("title") or d.get("original_title"),
            "original_title": d.get("original_title"),
            "original_language": d.get("original_language"),
            "year": _year(d.get("release_date")),
            "overview": d.get("overview") or (en or {}).get("overview"),
            "tagline": d.get("tagline") or None,
            "poster": _best_image(d, "posters", self.image_langs) or d.get("poster_path") or (en or {}).get("poster_path"),
            "backdrop": _best_image(d, "backdrops", self.image_langs, textless=True) or d.get("backdrop_path"),
            "genres": [g["name"] for g in d.get("genres", [])],
            "directors": [c["name"] for c in crew if c.get("job") == "Director"],
            "cast": _cast(d),
            "crew": _crew(crew),
            "collection": (d.get("belongs_to_collection") or {}).get("name"),
            "rating": d.get("vote_average"),
            "runtime_min": d.get("runtime") or None,
        }

    def show(self, tmdb_id: int) -> dict | None:
        d = self._get(f"/tv/{tmdb_id}", language=self.language, append_to_response="credits,images",
                      include_image_language=",".join(self.image_langs + ["null"]))
        if not d:
            return None
        en = None
        if not d.get("overview"):
            en = self._get(f"/tv/{tmdb_id}", language=self.fallback) or {}
        return {
            "tmdb_id": tmdb_id,
            "title": d.get("name") or d.get("original_name"),
            "original_title": d.get("original_name"),
            "original_language": d.get("original_language"),
            "year": _year(d.get("first_air_date")),
            "overview": d.get("overview") or (en or {}).get("overview"),
            "tagline": d.get("tagline") or None,
            "poster": _best_image(d, "posters", self.image_langs) or d.get("poster_path"),
            "backdrop": _best_image(d, "backdrops", self.image_langs, textless=True) or d.get("backdrop_path"),
            "genres": [g["name"] for g in d.get("genres", [])],
            "directors": [c["name"] for c in d.get("created_by", [])],
            "cast": _cast(d),
            "crew": [{"id": c.get("id"), "name": c.get("name"), "job": "Creator", "profile": c.get("profile_path")}
                     for c in d.get("created_by", [])],
            "rating": d.get("vote_average"),
        }

    def season(self, tmdb_id: int, season: int) -> dict[int, dict]:
        d = self._get(f"/tv/{tmdb_id}/season/{season}", language=self.language) or {}
        en: dict | None = None
        out: dict[int, dict] = {}
        for ep in d.get("episodes", []):
            if not ep.get("overview") and en is None:
                en = self._get(f"/tv/{tmdb_id}/season/{season}", language=self.fallback) or {}
            en_ep = next((e for e in (en or {}).get("episodes", []) if e.get("episode_number") == ep.get("episode_number")), {})
            out[ep["episode_number"]] = {
                "title": ep.get("name"),
                "overview": ep.get("overview") or en_ep.get("overview"),
                "still": ep.get("still_path"),
                "air_date": ep.get("air_date"),
                "runtime_min": ep.get("runtime"),
                "rating": ep.get("vote_average"),
            }
        return out


def _year(date: str | None) -> int | None:
    return int(date[:4]) if date and date[:4].isdigit() else None


def _names(r: dict) -> set[str]:
    return {normalize(r.get(k) or "") for k in ("title", "original_title", "name", "original_name")} - {""}


def _exact(r: dict, title: str) -> bool:
    want = normalize(title).replace(" ", "")  # 'OLD_BOY' == 'Oldboy' == 'Old Boy'
    return any(n.replace(" ", "") == want for n in _names(r))


def _overlap(r: dict, title: str) -> bool:
    want = set(normalize(title).split())
    return any(len(want & set(n.split())) >= max(1, len(want) // 2) for n in _names(r))


def _year_ok(r: dict, year: int | None, date_key: str, strict: bool) -> bool:
    if not year:
        return True
    y = _year(r.get(date_key))
    return y is not None and abs(y - year) <= 1 if strict else True


def _best_image(d: dict, kind: str, langs: list[str], textless: bool = False) -> str | None:
    imgs = (d.get("images") or {}).get(kind) or []
    if not imgs:
        return None
    pref = [None, *langs] if textless else [*langs, None]

    def score(i: dict) -> tuple:
        lang = i.get("iso_639_1")
        rank = pref.index(lang) if lang in pref else len(pref)
        return (-rank, i.get("vote_average", 0), i.get("width", 0))

    return max(imgs, key=score)["file_path"]


def _cast(d: dict) -> list[dict]:
    return [
        {"id": c.get("id"), "name": c.get("name"), "character": c.get("character"), "profile": c.get("profile_path")}
        for c in (d.get("credits") or {}).get("cast", [])[:15]
    ]


# The crew jobs kept for the person pages, in the order they are shown.
CREW_JOBS = ("Director", "Screenplay", "Writer", "Director of Photography")


def _crew(crew: list[dict]) -> list[dict]:
    seen: set[tuple] = set()
    out = []
    for job in CREW_JOBS:
        for c in crew:
            if c.get("job") == job and (c.get("id"), job) not in seen:
                seen.add((c.get("id"), job))
                out.append({"id": c.get("id"), "name": c.get("name"), "job": job, "profile": c.get("profile_path")})
    return out


_client: tuple[tuple[str, str], TMDB] | None = None
_client_lock = threading.Lock()


def client() -> TMDB:
    """Shared client for the current token and language (both can change from the control panel)."""
    global _client
    from . import store  # store imports config only; imported here to keep tmdb importable on its own
    key = (store.tmdb_token(), store.language())
    with _client_lock:
        if _client is None or _client[0] != key:
            _client = (key, TMDB(*key))
        return _client[1]


def cached_image(kind: str, tmdb_path: str) -> Path | None:
    """Download a TMDB image once and keep it on the NAS."""
    size = IMAGE_SIZES.get(kind)
    if not size or not tmdb_path.startswith("/") or ".." in tmdb_path:
        return None
    dest = settings.image_dir / size / tmdb_path.lstrip("/")
    if dest.exists():
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    try:
        r = httpx.get(f"{IMG}/{size}{tmdb_path}", timeout=30)
        r.raise_for_status()
    except httpx.HTTPError as e:
        log.warning("image %s failed: %s", tmdb_path, e)
        return None
    tmp = dest.with_suffix(dest.suffix + ".part")
    tmp.write_bytes(r.content)
    tmp.replace(dest)
    return dest
