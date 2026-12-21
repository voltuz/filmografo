"""Read-side queries: cards, details, rows, collections. Pure functions over a connection."""
from __future__ import annotations

import random
import time
from datetime import date

from . import db, naming, subsources
from .i18n import stored_title, t

WATCHED_RATIO = 0.92
CONTINUE_MIN_MS = 60_000

VISIBLE_FILE = "EXISTS (SELECT 1 FROM file f WHERE f.item_id = {a}.id AND f.missing = 0)"
VISIBLE_SHOW = ("EXISTS (SELECT 1 FROM item e JOIN file f ON f.item_id = e.id "
                "WHERE e.parent_id = {a}.id AND f.missing = 0)")


def img(kind: str, path: str | None) -> str | None:
    return f"/api/img/{kind}{path}" if path else None


# ---------------------------------------------------------------- files
def _file_rank(f: dict) -> tuple:
    v = (f.get("info") or {}).get("video") or {}
    hdr = v.get("hdr") or []
    return (v.get("height") or 0, "DV" in hdr, bool(hdr), (f.get("info") or {}).get("bitrate") or 0)


def files_for(con, item_id: int) -> list[dict]:
    rows = con.execute("SELECT id, path, size, info FROM file WHERE item_id=? AND missing=0", (item_id,)).fetchall()
    files = []
    for r in rows:
        info = db.loads(r["info"], {}) or {}
        subs = [subsources.sub_json(s) for s in con.execute(
            "SELECT * FROM sub_file WHERE file_id=? ORDER BY source='sidecar' DESC, lang, id", (r["id"],))]
        name = r["path"].replace("\\", "/").rsplit("/", 1)[-1]
        edition = naming.edition_of(name.rsplit(".", 1)[0])
        label = version_label(info)
        files.append({
            "id": r["id"], "name": name, "size": r["size"], "url": f"/api/stream/{r['id']}",
            "edition": edition, "label": f"{edition} · {label}" if edition else label,
            "info": info, "external_subs": subs,
        })
    files.sort(key=_file_rank, reverse=True)
    return files


def version_label(info: dict) -> str:
    parts = [b for b in info.get("badges", [])]
    v = info.get("video") or {}
    if v.get("codec"):
        parts.append({"hevc": "HEVC", "h264": "AVC", "av1": "AV1", "vp9": "VP9", "mpeg2video": "MPEG-2"}
                     .get(v["codec"], v["codec"].upper()))
    return " · ".join(parts)


def _best_badges(con, item_ids: list[int]) -> dict[int, list[str]]:
    if not item_ids:
        return {}
    q = f"SELECT item_id, info FROM file WHERE missing=0 AND item_id IN ({','.join('?' * len(item_ids))})"
    best: dict[int, tuple] = {}
    for r in con.execute(q, item_ids):
        info = db.loads(r["info"], {}) or {}
        rank = _file_rank({"info": info})
        if r["item_id"] not in best or rank > best[r["item_id"]][0]:
            best[r["item_id"]] = (rank, info.get("badges", []))
    return {k: v[1] for k, v in best.items()}


# ---------------------------------------------------------------- cards
def cards(con, rows, *, with_badges: bool = True) -> list[dict]:
    rows = list(rows)
    ids = [r["id"] for r in rows]
    prog = {}
    if ids:
        q = f"SELECT * FROM progress WHERE item_id IN ({','.join('?' * len(ids))})"
        prog = {p["item_id"]: p for p in con.execute(q, ids)}
    badge_map = _best_badges(con, [r["id"] for r in rows if r["type"] != "show"]) if with_badges else {}
    show_stats = _show_stats(con, [r["id"] for r in rows if r["type"] == "show"])
    parents = {}
    pids = list({r["parent_id"] for r in rows if r["type"] == "episode" and r["parent_id"]})
    if pids:
        q = f"SELECT id, title, poster, backdrop FROM item WHERE id IN ({','.join('?' * len(pids))})"
        parents = {p["id"]: p for p in con.execute(q, pids)}
    return [card(r, prog.get(r["id"]), badge_map.get(r["id"], []), show_stats.get(r["id"]), parents.get(r["parent_id"]))
            for r in rows]


def card(r, p=None, badges=None, stats=None, parent=None) -> dict:
    c = {
        "id": r["id"],
        "type": r["type"],
        "title": stored_title(r["title"]),
        "original_title": r["original_title"],
        "year": r["year"],
        "poster": img("poster", r["poster"]),
        "backdrop": img("backdrop", r["backdrop"]),
        "still": img("still", r["still"]),
        "badges": badges or [],
        "overview": r["overview"],
        "runtime_min": r["runtime_min"],
        "genres": db.loads(r["genres"], [])[:2],
        "progress": 0.0,
        "position_ms": 0,
        "watched": False,
    }
    if p is not None:
        c["watched"] = bool(p["watched"])
        c["position_ms"] = 0 if p["watched"] else p["position_ms"]
        if p["duration_ms"] and not p["watched"]:
            c["progress"] = round(p["position_ms"] / p["duration_ms"], 4)
    if r["type"] == "episode":
        c.update(season=r["season"], episode=r["episode"], show_id=r["parent_id"], runtime_min=r["runtime_min"])
        if parent is not None:
            c["show_title"] = parent["title"]
            c["poster"] = img("poster", parent["poster"])
            c["backdrop"] = c["backdrop"] or img("backdrop", parent["backdrop"])
    if stats is not None:
        c.update(episode_count=stats[0], watched_count=stats[1])
        c["watched"] = stats[0] > 0 and stats[0] == stats[1]
    return c


def _show_stats(con, show_ids: list[int]) -> dict[int, tuple[int, int]]:
    if not show_ids:
        return {}
    q = (f"SELECT e.parent_id AS sid, COUNT(*) AS n, SUM(COALESCE(p.watched,0)) AS w FROM item e "
         f"LEFT JOIN progress p ON p.item_id = e.id WHERE e.type='episode' AND e.season > 0 "
         f"AND e.parent_id IN ({','.join('?' * len(show_ids))}) AND {VISIBLE_FILE.format(a='e')} GROUP BY e.parent_id")
    return {r["sid"]: (r["n"], r["w"] or 0) for r in con.execute(q, show_ids)}


# ---------------------------------------------------------------- listings
# Each sort as (default order, reversed order). Missing years/ratings stay at the end either way;
# ties are always broken by title A→Z.
_MOVIE_SORTS = {
    "title": ("sort_title", "sort_title DESC"),
    "added": ("added_at DESC", "added_at"),
    "year": ("year IS NULL, year DESC, sort_title", "year IS NULL, year, sort_title"),
    "rating": ("rating IS NULL, rating DESC, sort_title", "rating IS NULL, rating, sort_title"),
}
_SHOW_SORTS = {
    "title": ("sort_title", "sort_title DESC"),
    "added": ("last_added DESC", "last_added"),  # newest episode first
    "year": ("year IS NULL, year DESC, sort_title", "year IS NULL, year, sort_title"),
    "rating": ("rating IS NULL, rating DESC, sort_title", "rating IS NULL, rating, sort_title"),
}


def movies(con, sort: str = "title", reverse: bool = False) -> list[dict]:
    order = _MOVIE_SORTS.get(sort, _MOVIE_SORTS["title"])[1 if reverse else 0]
    rows = con.execute(f"SELECT * FROM item i WHERE type='movie' AND {VISIBLE_FILE.format(a='i')} ORDER BY {order}")
    return cards(con, rows)


def shows(con, sort: str = "title", reverse: bool = False) -> list[dict]:
    order = _SHOW_SORTS.get(sort, _SHOW_SORTS["title"])[1 if reverse else 0]
    rows = con.execute(
        f"SELECT i.*, (SELECT MAX(f.added_at) FROM item e JOIN file f ON f.item_id=e.id WHERE e.parent_id=i.id) "
        f"AS last_added FROM item i WHERE type='show' AND {VISIBLE_SHOW.format(a='i')} ORDER BY {order}")
    return cards(con, rows)


def episodes(con, show_id: int, season: int | None = None) -> list[dict]:
    q = f"SELECT * FROM item i WHERE type='episode' AND parent_id=? AND {VISIBLE_FILE.format(a='i')}"
    args: list = [show_id]
    if season is not None:
        q += " AND season=?"
        args.append(season)
    return cards(con, con.execute(q + " ORDER BY season, episode", args))


def next_episode(con, episode_id: int) -> dict | None:
    ep = con.execute("SELECT parent_id, season, episode FROM item WHERE id=? AND type='episode'", (episode_id,)).fetchone()
    if not ep:
        return None
    row = con.execute(
        f"SELECT * FROM item i WHERE type='episode' AND parent_id=? AND season > 0 AND {VISIBLE_FILE.format(a='i')} "
        "AND (season > ? OR (season = ? AND episode > ?)) ORDER BY season, episode LIMIT 1",
        (ep["parent_id"], ep["season"], ep["season"], ep["episode"])).fetchone()
    return cards(con, [row])[0] if row else None


def next_up(con, show_id: int) -> dict | None:
    """In-progress episode, else the first unwatched one after the last watched, else the first."""
    eps = episodes(con, show_id)
    eps = [e for e in eps if (e.get("season") or 0) > 0] or eps
    if not eps:
        return None
    in_progress = [e for e in eps if e["position_ms"] > 0 and not e["watched"]]
    if in_progress:
        return in_progress[0]
    last_watched = max((i for i, e in enumerate(eps) if e["watched"]), default=-1)
    for e in eps[last_watched + 1:]:
        if not e["watched"]:
            return e
    return next((e for e in eps if not e["watched"]), None)


def continue_watching(con, limit: int = 20) -> list[dict]:
    rows = con.execute(
        f"SELECT i.*, p.updated_at AS touched FROM progress p JOIN item i ON i.id = p.item_id "
        f"WHERE p.watched = 0 AND p.position_ms >= ? AND i.type IN ('movie','episode') AND {VISIBLE_FILE.format(a='i')} "
        f"ORDER BY p.updated_at DESC", (CONTINUE_MIN_MS,)).fetchall()
    out: list[tuple[float, dict]] = []
    shows_done: set[int] = set()
    for r, c in zip(rows, cards(con, rows)):
        if r["type"] == "episode":
            if r["parent_id"] in shows_done:
                continue
            shows_done.add(r["parent_id"])
        out.append((r["touched"], c))
    # Shows where the last thing watched was finished: offer the next episode (unless taken out of the row
    # since: see reset_progress).
    recent = con.execute(
        "SELECT e.parent_id AS sid, MAX(p.watched_at) AS t, h.hidden_at AS hidden FROM progress p "
        "JOIN item e ON e.id = p.item_id LEFT JOIN continue_hidden h ON h.show_id = e.parent_id "
        "WHERE e.type='episode' AND p.watched=1 GROUP BY e.parent_id ORDER BY t DESC LIMIT 20").fetchall()
    for r in recent:
        if r["sid"] in shows_done or (r["hidden"] is not None and r["hidden"] >= (r["t"] or 0)):
            continue
        nxt = next_up(con, r["sid"])
        if nxt and not nxt["watched"]:
            shows_done.add(r["sid"])
            out.append((r["t"] or 0, nxt))
    out.sort(key=lambda t: t[0], reverse=True)
    return [c for _, c in out[:limit]]


def recently_added(con, limit: int = 20) -> list[dict]:
    rows = con.execute(
        f"SELECT i.*, (SELECT MIN(f.added_at) FROM file f WHERE f.item_id=i.id AND f.missing=0) AS fa FROM item i "
        f"WHERE type='movie' AND {VISIBLE_FILE.format(a='i')} ORDER BY fa DESC LIMIT ?", (limit,))
    return cards(con, rows)


def recent_shows(con, limit: int = 20) -> list[dict]:
    return shows(con, "added")[:limit]


def unwatched_movies(con, limit: int = 20) -> list[dict]:
    rows = con.execute(
        f"SELECT i.* FROM item i LEFT JOIN progress p ON p.item_id = i.id WHERE i.type='movie' "
        f"AND COALESCE(p.watched,0)=0 AND COALESCE(p.position_ms,0) < ? AND {VISIBLE_FILE.format(a='i')}",
        (CONTINUE_MIN_MS,)).fetchall()
    rng = random.Random(date.today().toordinal())  # same shuffle all day
    rng.shuffle(rows)
    return cards(con, rows[:limit])


# ---------------------------------------------------------------- collections
def collections(con) -> list[dict]:
    rows = con.execute(f"SELECT * FROM item i WHERE type='movie' AND {VISIBLE_FILE.format(a='i')}").fetchall()
    groups: dict[str, dict] = {}

    def add(cid: str, title: str, kind: str, r):
        g = groups.setdefault(cid, {"id": cid, "title": title, "kind": kind, "items": []})
        g["items"].append(r)

    for r in rows:
        if r["criterion"]:
            add("criterion", "Criterion Collection", "criterion", r)
        if r["collection"]:
            add(f"saga:{r['collection']}", r["collection"], "saga", r)
        for d in db.loads(r["directors"], []):
            add(f"director:{d}", d, "director", r)
        if r["year"]:
            dec = r["year"] // 10 * 10
            add(f"decade:{dec}", t("Anni {yy}", yy=str(dec)[2:], decade=dec) if dec >= 1920 else f"{dec}s", "decade", r)
        for g in db.loads(r["genres"], []):
            add(f"genre:{g}", g, "genre", r)
    out = []
    kind_order = {"criterion": 0, "saga": 1, "director": 2, "genre": 3, "decade": 4}
    for g in groups.values():
        if len(g["items"]) < 2 and g["kind"] != "criterion":
            continue
        items = sorted(g["items"], key=lambda r: r["year"] or 0)
        out.append({
            "id": g["id"], "title": g["title"], "kind": g["kind"], "count": len(items),
            "posters": [img("poster", r["poster"]) for r in items if r["poster"]][:4],
        })
    out.sort(key=lambda g: (kind_order[g["kind"]], -g["count"] if g["kind"] != "decade" else 0, g["title"]))
    return out


def collection_items(con, cid: str) -> list[dict]:
    kind, _, value = cid.partition(":")
    base = f"SELECT * FROM item i WHERE type='movie' AND {VISIBLE_FILE.format(a='i')}"
    if kind == "criterion":
        rows = con.execute(base + " AND criterion=1")
    elif kind == "saga":
        rows = con.execute(base + " AND collection=?", (value,))
    elif kind == "decade" and value.isdigit():
        rows = con.execute(base + " AND year BETWEEN ? AND ?", (int(value), int(value) + 9))
    elif kind in ("director", "genre"):
        col = "directors" if kind == "director" else "genres"
        rows = [r for r in con.execute(base) if value in db.loads(r[col], [])]
    else:
        return []
    return sorted(cards(con, rows), key=lambda c: c["year"] or 0)


# ---------------------------------------------------------------- lists
def list_items(con, list_id: int) -> list[dict]:
    rows = con.execute(
        "SELECT i.* FROM list_item li JOIN item i ON i.id = li.item_id WHERE li.list_id=? ORDER BY li.added_at DESC",
        (list_id,))
    return cards(con, rows)


# ---------------------------------------------------------------- home
def list_name(list_id: int, name: str) -> str:
    """The watchlist's default name is shown in the client's language until the user renames it."""
    return t(name) if list_id == db.WATCHLIST_ID and name == db.WATCHLIST_NAME else name


def home(con) -> list[dict]:
    rows: list[dict] = []

    def row(rid: str, title: str, items: list[dict], kind: str = "items"):
        if items:
            rows.append({"id": rid, "title": title, "kind": kind, "items": items})

    row("continue", t("Continua a guardare"), continue_watching(con), "continue")
    wl = con.execute("SELECT name FROM list WHERE id=?", (db.WATCHLIST_ID,)).fetchone()
    row("watchlist", list_name(db.WATCHLIST_ID, wl["name"] if wl else db.WATCHLIST_NAME),
        list_items(con, db.WATCHLIST_ID))
    row("recent_movies", t("Film aggiunti di recente"), recently_added(con))
    row("recent_shows", t("Serie TV"), recent_shows(con))
    cols = collections(con)
    crit = next((c for c in cols if c["kind"] == "criterion"), None)
    if crit:
        row("collection:criterion", crit["title"], collection_items(con, "criterion"))
    rng = random.Random(date.today().toordinal())
    directors = [c for c in cols if c["kind"] == "director"]
    for c in rng.sample(directors, min(3, len(directors))):
        row(f"collection:{c['id']}", t("Regia di {name}", name=c["title"]), collection_items(con, c["id"]))
    row("unwatched", t("Non ancora visti"), unwatched_movies(con))
    return rows


# ---------------------------------------------------------------- details
def detail(con, item_id: int) -> dict | None:
    r = con.execute("SELECT * FROM item WHERE id=?", (item_id,)).fetchone()
    if not r:
        return None
    d = cards(con, [r])[0]
    d.update(
        overview=r["overview"], tagline=r["tagline"], genres=db.loads(r["genres"], []),
        directors=db.loads(r["directors"], []),
        cast=[{**c, "profile": img("profile", c.get("profile"))} for c in db.loads(r["cast_json"], [])],
        crew=[{**c, "profile": img("profile", c.get("profile"))} for c in db.loads(r["crew_json"], [])],
        collection=r["collection"], rating=r["rating"], runtime_min=r["runtime_min"], air_date=r["air_date"],
        criterion=bool(r["criterion"]), edition=r["edition"], tmdb_id=r["tmdb_id"],
        original_language=_orig_lang(con, r),
        in_watchlist=bool(con.execute("SELECT 1 FROM list_item WHERE list_id=? AND item_id=?",
                                      (db.WATCHLIST_ID, item_id)).fetchone()),
    )
    p = con.execute("SELECT * FROM progress WHERE item_id=?", (item_id,)).fetchone()
    d["resume"] = ({"position_ms": 0 if p["watched"] else p["position_ms"], "file_id": p["file_id"],
                    "audio": p["audio"], "sub": p["sub"]} if p else None)
    if r["type"] in ("movie", "episode"):
        d["files"] = files_for(con, item_id)
    if r["type"] == "movie":  # bonus content (extras.py); the TV shows a button when there is some
        d["extras_count"] = con.execute(
            "SELECT COUNT(*) FROM extra e JOIN extra_group g ON g.path=e.group_path "
            "WHERE g.item_id=? AND e.missing=0 AND e.hidden=0", (item_id,)).fetchone()[0]
    if r["type"] == "episode":
        d["next"] = next_episode(con, item_id)
    if r["type"] == "show":
        seasons = con.execute(
            f"SELECT e.season, COUNT(*) AS n, SUM(COALESCE(p.watched,0)) AS w FROM item e "
            f"LEFT JOIN progress p ON p.item_id=e.id WHERE e.parent_id=? AND {VISIBLE_FILE.format(a='e')} "
            f"GROUP BY e.season ORDER BY e.season = 0, e.season", (item_id,)).fetchall()
        d["seasons"] = [{"season": s["season"], "title": t("Speciali") if s["season"] == 0 else t("Stagione {n}", n=s["season"]),
                         "episode_count": s["n"], "watched_count": s["w"] or 0} for s in seasons]
        d["next_up"] = next_up(con, item_id)
    return d


def _orig_lang(con, r) -> str | None:
    """ISO 639-1 original language; episodes inherit it from their show."""
    if r["original_language"] or r["type"] != "episode" or not r["parent_id"]:
        return r["original_language"]
    p = con.execute("SELECT original_language FROM item WHERE id=?", (r["parent_id"],)).fetchone()
    return p["original_language"] if p else None


def search(con, q: str, limit: int = 40) -> list[dict]:
    like = f"%{q.strip()}%"
    rows = con.execute(
        f"SELECT * FROM item i WHERE type IN ('movie','show') AND (title LIKE ? OR original_title LIKE ? "
        f"OR directors LIKE ? OR cast_json LIKE ? OR crew_json LIKE ?) "
        f"AND ({VISIBLE_FILE.format(a='i')} OR {VISIBLE_SHOW.format(a='i')}) "
        f"ORDER BY sort_title LIMIT ?", (like, like, like, like, like, limit))
    return cards(con, rows)


# ---------------------------------------------------------------- people
# Sections of a person's page, in order: crew jobs (as stored by tmdb._crew), then acting.
_PERSON_SECTIONS = (("director", ("Director",), "Regia"), ("writer", ("Screenplay", "Writer"), "Sceneggiatura"),
                    ("photography", ("Director of Photography",), "Fotografia"), ("creator", ("Creator",), "Ideazione"))


def person(con, pid: int | None, name: str) -> dict:
    """Every visible movie and show the person worked on, by TMDB person id when both sides have one, else by
    name (titles not refreshed since server 1.4.0 have names only)."""
    key = name.strip().casefold()

    def same(entry: dict) -> bool:
        if pid and entry.get("id"):
            return entry["id"] == pid
        return (entry.get("name") or "").strip().casefold() == key

    rows = con.execute(
        f"SELECT * FROM item i WHERE type IN ('movie','show') "
        f"AND ({VISIBLE_FILE.format(a='i')} OR {VISIBLE_SHOW.format(a='i')})").fetchall()
    found: dict[str, list] = {}
    profile = None
    for r in rows:
        crew = db.loads(r["crew_json"], None)
        if crew is None:  # not backfilled yet: the old directors list is all there is
            crew = [{"name": d, "job": "Director" if r["type"] == "movie" else "Creator"}
                    for d in db.loads(r["directors"], [])]
        roles = set()
        for c in crew:
            if same(c):
                roles.update(sid for sid, jobs, _ in _PERSON_SECTIONS if c.get("job") in jobs)
                profile = profile or c.get("profile")
        for c in db.loads(r["cast_json"], []):
            if same(c):
                roles.add("cast")
                profile = profile or c.get("profile")
        for sid in roles:
            found.setdefault(sid, []).append(r)
    sections = []
    for sid, title in [(sid, label) for sid, _, label in _PERSON_SECTIONS] + [("cast", "Interpretazioni")]:
        if found.get(sid):
            items = sorted(cards(con, found[sid]), key=lambda c: c["year"] or 0)
            sections.append({"role": sid, "title": t(title), "items": items})
    return {"name": name, "profile": img("profile", profile), "sections": sections}


# ---------------------------------------------------------------- writes
def save_progress(con, item_id: int, position_ms: int, duration_ms: int, file_id: int | None,
                  audio: str | None, sub: str | None) -> dict:
    now = time.time()
    watched = duration_ms > 0 and position_ms >= duration_ms * WATCHED_RATIO
    con.execute(
        "INSERT INTO progress(item_id, position_ms, duration_ms, watched, watched_at, updated_at, file_id, audio, sub) "
        "VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(item_id) DO UPDATE SET position_ms=excluded.position_ms, "
        "duration_ms=excluded.duration_ms, watched=MAX(progress.watched * (excluded.position_ms < 60000), excluded.watched), "
        "watched_at=COALESCE(excluded.watched_at, progress.watched_at), updated_at=excluded.updated_at, "
        "file_id=COALESCE(excluded.file_id, progress.file_id), audio=COALESCE(excluded.audio, progress.audio), "
        "sub=COALESCE(excluded.sub, progress.sub)",
        (item_id, 0 if watched else position_ms, duration_ms, int(watched), now if watched else None, now, file_id, audio, sub))
    return {"watched": watched}


def reset_progress(con, item_id: int) -> None:
    """
    "Resetta avanzamento" on the TV: the resume point goes back to 0 (the audio/subtitle choices stay), which
    takes a film out of "Continua a guardare". An episode's series would come straight back as its next episode,
    so the series is kept out of the row too, until one of its episodes is watched again.
    """
    now = time.time()
    con.execute("UPDATE progress SET position_ms=0, updated_at=? WHERE item_id=?", (now, item_id))
    r = con.execute("SELECT type, parent_id FROM item WHERE id=?", (item_id,)).fetchone()
    if r and r["type"] == "episode" and r["parent_id"] is not None:
        con.execute("INSERT INTO continue_hidden(show_id, hidden_at) VALUES (?,?) "
                    "ON CONFLICT(show_id) DO UPDATE SET hidden_at=excluded.hidden_at", (r["parent_id"], now))


def set_watched(con, item_id: int, watched: bool) -> int:
    r = con.execute("SELECT type FROM item WHERE id=?", (item_id,)).fetchone()
    if not r:
        return 0
    ids = [item_id]
    if r["type"] == "show":
        ids = [e["id"] for e in con.execute("SELECT id FROM item WHERE parent_id=?", (item_id,))]
    now = time.time()
    for i in ids:
        con.execute(
            "INSERT INTO progress(item_id, position_ms, duration_ms, watched, watched_at, updated_at) "
            "VALUES (?,0,0,?,?,?) ON CONFLICT(item_id) DO UPDATE SET watched=excluded.watched, position_ms=0, "
            "watched_at=excluded.watched_at, updated_at=excluded.updated_at",
            (i, int(watched), now if watched else None, now))
    return len(ids)


def set_season_watched(con, show_id: int, season: int, watched: bool) -> int:
    ids = [e["id"] for e in con.execute("SELECT id FROM item WHERE parent_id=? AND season=?", (show_id, season))]
    for i in ids:
        set_watched(con, i, watched)
    return len(ids)
