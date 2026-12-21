"""SQLite storage. One short-lived connection per request / scan step."""
from __future__ import annotations

import json
import sqlite3
import time
from contextlib import contextmanager
from pathlib import Path
from typing import Iterator

SCHEMA = """
CREATE TABLE IF NOT EXISTS item(
    id            INTEGER PRIMARY KEY,
    type          TEXT NOT NULL CHECK (type IN ('movie','show','episode')),
    parent_id     INTEGER REFERENCES item(id) ON DELETE CASCADE,
    match_key     TEXT NOT NULL,
    title         TEXT NOT NULL,
    original_title TEXT,
    sort_title    TEXT,
    year          INTEGER,
    season        INTEGER,
    episode       INTEGER,
    tmdb_id       INTEGER,
    overview      TEXT,
    tagline       TEXT,
    poster        TEXT,
    backdrop      TEXT,
    still         TEXT,
    genres        TEXT NOT NULL DEFAULT '[]',
    directors     TEXT NOT NULL DEFAULT '[]',
    cast_json     TEXT NOT NULL DEFAULT '[]',
    collection    TEXT,
    rating        REAL,
    runtime_min   INTEGER,
    air_date      TEXT,
    criterion     INTEGER NOT NULL DEFAULT 0,
    edition       TEXT,
    added_at      REAL NOT NULL,
    meta_at       REAL
);
CREATE UNIQUE INDEX IF NOT EXISTS item_key ON item(type, match_key);
CREATE INDEX IF NOT EXISTS item_parent ON item(parent_id, season, episode);

CREATE TABLE IF NOT EXISTS file(
    id        INTEGER PRIMARY KEY,
    item_id   INTEGER REFERENCES item(id) ON DELETE SET NULL,
    path      TEXT NOT NULL UNIQUE,
    size      INTEGER NOT NULL,
    mtime     REAL NOT NULL,
    info      TEXT,
    added_at  REAL NOT NULL,
    missing   INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS file_item ON file(item_id);

CREATE TABLE IF NOT EXISTS sub_file(
    id      INTEGER PRIMARY KEY,
    file_id INTEGER NOT NULL REFERENCES file(id) ON DELETE CASCADE,
    path    TEXT NOT NULL UNIQUE,
    lang    TEXT,
    forced  INTEGER NOT NULL DEFAULT 0,
    sdh     INTEGER NOT NULL DEFAULT 0,
    codec   TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS progress(
    item_id     INTEGER PRIMARY KEY REFERENCES item(id) ON DELETE CASCADE,
    position_ms INTEGER NOT NULL DEFAULT 0,
    duration_ms INTEGER NOT NULL DEFAULT 0,
    watched     INTEGER NOT NULL DEFAULT 0,
    watched_at  REAL,
    updated_at  REAL NOT NULL,
    file_id     INTEGER,
    audio       TEXT,
    sub         TEXT
);

-- Series taken out of "Continua a guardare" from the TV (server 1.5.2): their next episode stays out of the row
-- until an episode of theirs is watched after hidden_at. An episode started again shows up as usual.
CREATE TABLE IF NOT EXISTS continue_hidden(
    show_id   INTEGER PRIMARY KEY REFERENCES item(id) ON DELETE CASCADE,
    hidden_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS list(
    id         INTEGER PRIMARY KEY,
    name       TEXT NOT NULL UNIQUE,
    created_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS list_item(
    list_id  INTEGER NOT NULL REFERENCES list(id) ON DELETE CASCADE,
    item_id  INTEGER NOT NULL REFERENCES item(id) ON DELETE CASCADE,
    added_at REAL NOT NULL,
    PRIMARY KEY (list_id, item_id)
);

-- Manual corrections: a path (file or folder) forced onto a TMDB id.
CREATE TABLE IF NOT EXISTS override(
    path    TEXT PRIMARY KEY,
    type    TEXT NOT NULL,
    tmdb_id INTEGER NOT NULL
);

-- Settings changed from the control panel (JSON values). The .env only seeds them.
CREATE TABLE IF NOT EXISTS setting(
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS speedtest(
    id      TEXT PRIMARY KEY,
    time    REAL NOT NULL,
    client  TEXT NOT NULL,
    device  TEXT,
    report  TEXT NOT NULL
);

-- Bonus content (server 1.5.0). A group is a folder of extras that belongs to one film as a whole.
CREATE TABLE IF NOT EXISTS extra_group(
    path       TEXT PRIMARY KEY,
    item_id    INTEGER REFERENCES item(id) ON DELETE SET NULL,
    tmdb_id    INTEGER,                    -- a manual choice survives the film's item being rebuilt
    manual     INTEGER NOT NULL DEFAULT 0, -- chosen in the control panel: never matched again automatically
    matched_at REAL                        -- last TMDB search for it
);
CREATE TABLE IF NOT EXISTS extra(
    id          INTEGER PRIMARY KEY,
    group_path  TEXT NOT NULL,
    path        TEXT NOT NULL UNIQUE,
    section     TEXT NOT NULL DEFAULT '', -- subfolder inside the group ('' = the group folder itself)
    size        INTEGER NOT NULL,
    mtime       REAL NOT NULL,
    info        TEXT,
    added_at    REAL NOT NULL,
    missing     INTEGER NOT NULL DEFAULT 0,
    auto_title  TEXT,                     -- from the file name; NULL = the name says nothing ("Extra 3")
    title       TEXT,                     -- set in the control panel
    hidden      INTEGER NOT NULL DEFAULT 0,
    position_ms INTEGER NOT NULL DEFAULT 0,
    duration_ms INTEGER NOT NULL DEFAULT 0,
    watched     INTEGER NOT NULL DEFAULT 0,
    watched_at  REAL,
    updated_at  REAL,
    audio       TEXT,
    sub         TEXT
);
CREATE INDEX IF NOT EXISTS extra_group_path ON extra(group_path);
CREATE INDEX IF NOT EXISTS extra_group_item ON extra_group(item_id);

CREATE TABLE IF NOT EXISTS scan_log(
    id           INTEGER PRIMARY KEY,
    started_at   REAL NOT NULL,
    finished_at  REAL NOT NULL,
    trigger      TEXT NOT NULL,
    full         INTEGER NOT NULL DEFAULT 0,
    library      TEXT,
    files_seen   INTEGER NOT NULL DEFAULT 0,
    files_probed INTEGER NOT NULL DEFAULT 0,
    new_movies   INTEGER NOT NULL DEFAULT 0,
    new_shows    INTEGER NOT NULL DEFAULT 0,
    new_episodes INTEGER NOT NULL DEFAULT 0,
    errors       TEXT NOT NULL DEFAULT '[]'
);
"""

WATCHLIST_ID = 1
WATCHLIST_NAME = "Da vedere"

_db_path: Path | None = None
# Held open for the life of the process. Without it every short-lived connection is the last one, and closing
# the last connection checkpoints and deletes the WAL, so the next write recreates it and syncs its header:
# about 150 ms per connection on the NAS's btrfs volume (a scan of 360 unchanged files took 45 s, now 0.4 s).
_keeper: sqlite3.Connection | None = None


def init(path: Path) -> None:
    global _db_path, _keeper
    path.parent.mkdir(parents=True, exist_ok=True)
    if _keeper is not None:
        _keeper.close()
    _db_path = path
    _keeper = sqlite3.connect(path, check_same_thread=False)
    _keeper.execute("PRAGMA journal_mode = WAL")  # stored in the file: every later connection uses it
    with connect() as con:
        con.executescript(SCHEMA)
        cols = {r["name"] for r in con.execute("PRAGMA table_info(item)")}
        if "original_language" not in cols:  # added after v1.0
            con.execute("ALTER TABLE item ADD COLUMN original_language TEXT")
        if "crew_json" not in cols:  # server 1.4.0; NULL = not fetched yet (scanner.backfill_credits)
            con.execute("ALTER TABLE item ADD COLUMN crew_json TEXT")
        sub_cols = {r["name"] for r in con.execute("PRAGMA table_info(sub_file)")}
        # Subtitles downloaded or uploaded from the TV / panel (server 1.3.0); sidecars stay 'sidecar'.
        for name, decl in (("source", "TEXT NOT NULL DEFAULT 'sidecar'"), ("provider", "TEXT"),
                           ("label", "TEXT"), ("added_at", "REAL")):
            if name not in sub_cols:
                con.execute(f"ALTER TABLE sub_file ADD COLUMN {name} {decl}")
        con.execute(
            "INSERT OR IGNORE INTO list(id, name, created_at) VALUES (?, ?, ?)",
            (WATCHLIST_ID, WATCHLIST_NAME, time.time()),
        )


@contextmanager
def connect() -> Iterator[sqlite3.Connection]:
    if _db_path is None:
        raise RuntimeError("db.init() not called")
    con = sqlite3.connect(_db_path, timeout=30)
    con.row_factory = sqlite3.Row
    con.execute("PRAGMA foreign_keys = ON")
    # In WAL mode NORMAL syncs at checkpoints, not on every commit. The database stays consistent; a power cut
    # can lose the last few seconds of writes (a resume point), never corrupt it.
    con.execute("PRAGMA synchronous = NORMAL")
    try:
        yield con
        con.commit()
    except BaseException:
        con.rollback()
        raise
    finally:
        con.close()


def loads(value: str | None, default=None):
    if not value:
        return default
    return json.loads(value)


def dumps(value) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))
