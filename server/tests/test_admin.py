import sqlite3

import pytest

from app import admin, db, scanner, store, tmdb
from app.config import settings

from .conftest import TOKEN


@pytest.fixture()
def panel(client, monkeypatch):
    """The test client with background scans run inline, so their results can be checked right away."""
    monkeypatch.setattr(admin, "_background_scan",
                        lambda full=False, library_id=None: scanner.scan(full, library_id, trigger="manual"))
    admin._failures.clear()
    return client


def _no_token(c):
    c.headers.pop("Authorization", None)
    return c


def _movies(c):
    return sorted(m["title"] for m in c.get("/api/movies", headers={"Authorization": f"Bearer {store.app_token()}"}).json())


# ---------------------------------------------------------------- login
def test_setup_login_logout_and_rate_limit(panel):
    c = _no_token(panel)
    assert c.get("/api/admin/overview").json()["detail"] == "setup"
    assert c.get("/api/admin/session").json() == {"setup": True, "logged_in": False, "version": c.get("/api/ping").json()["version"],
                                                 "panel_language": "it"}

    assert c.post("/api/admin/setup", json={"password": "abc"}).status_code == 400  # too short
    assert c.post("/api/admin/setup", json={"password": "segreta1"}).status_code == 200
    assert c.get("/api/admin/overview").status_code == 200
    assert c.get("/api/movies").status_code == 200  # the session also opens the app API
    assert c.post("/api/admin/setup", json={"password": "altra123"}).status_code == 409

    c.post("/api/admin/logout")
    c.cookies.clear()
    assert c.get("/api/admin/overview").status_code == 401
    assert c.post("/api/admin/login", json={"password": "segreta1"}).status_code == 200
    old_cookie = c.cookies.get(store.SESSION_COOKIE)

    # Changing the password signs other browsers out.
    assert c.post("/api/admin/password", json={"current": "sbagliata", "new": "nuova123"}).status_code == 400
    assert c.post("/api/admin/password", json={"current": "segreta1", "new": "nuova123"}).status_code == 200
    assert c.get("/api/admin/overview").status_code == 200
    c.cookies.clear()
    c.cookies.set(store.SESSION_COOKIE, old_cookie)
    assert c.get("/api/admin/overview").status_code == 401

    c.cookies.clear()
    for _ in range(admin.MAX_FAILURES):
        assert c.post("/api/admin/login", json={"password": "no"}).status_code == 401
    assert c.post("/api/admin/login", json={"password": "nuova123"}).status_code == 429


def test_bearer_token_works_and_overview(panel):
    o = panel.get("/api/admin/overview").json()
    assert (o["counts"]["movies"], o["counts"]["shows"], o["counts"]["episodes"]) == (2, 1, 3)
    assert o["counts"]["unmatched"] == 3  # no TMDB token in the tests
    assert o["last_scan"]["new_movies"] == 2 and o["scan"]["running"] is False
    assert panel.get("/api/admin/overview", headers={"Authorization": "Bearer nope"}).status_code == 401


def test_panel_page_is_served(panel):
    r = panel.get("/")
    assert r.status_code == 200 and "Filmografo" in r.text
    assert panel.get("/static/app.js").status_code == 200
    assert panel.get("/static/views/library.js").status_code == 200


# ---------------------------------------------------------------- folders
def test_browse_stays_inside_the_volume(panel):
    r = panel.get("/api/admin/browse").json()
    names = [d["name"] for d in r["dirs"]]
    assert {"movies", "tv"} <= set(names) and r["parent"] is None
    inside = panel.get("/api/admin/browse", params={"path": str(panel.root / "movies")}).json()
    assert [d["name"] for d in inside["dirs"]] == ["Heat"]  # @eaDir is hidden
    assert inside["videos"] == 1 and inside["library"]["kind"] == "movies"
    assert inside["crumbs"][-1]["name"] == "movies"
    assert panel.get("/api/admin/browse", params={"path": str(panel.root / "movies" / ".." / "..")}).status_code == 400
    assert panel.get("/api/admin/browse", params={"path": str(panel.root.parent)}).status_code == 400


def test_add_disable_remove_folders(panel):
    extra = panel.root / "extra"
    extra.mkdir()
    (extra / "Ronin 1998.mkv").write_bytes(b"r" * 1000)

    assert panel.post("/api/admin/libraries", json={"path": str(panel.root / "movies" / "Heat"), "kind": "movies"}).status_code == 400
    assert panel.post("/api/admin/libraries", json={"path": str(panel.root.parent), "kind": "movies"}).status_code == 400
    assert panel.post("/api/admin/libraries", json={"path": str(extra), "kind": "nope"}).status_code == 400
    lib = panel.post("/api/admin/libraries", json={"path": str(extra), "kind": "movies"}).json()
    assert lib["files"] == 1 and lib["healthy"]
    assert _movies(panel) == ["Cape Fear", "Heat", "Ronin"]

    tv = next(x for x in store.libraries() if x["kind"] == "shows")
    panel.patch(f"/api/admin/libraries/{tv['id']}", json={"enabled": False})
    assert panel.get("/api/shows").json() == []
    panel.patch(f"/api/admin/libraries/{tv['id']}", json={"enabled": True})
    assert len(panel.get("/api/shows").json()) == 1

    assert panel.delete(f"/api/admin/libraries/{lib['id']}").status_code == 200
    assert _movies(panel) == ["Cape Fear", "Heat"]
    assert panel.delete(f"/api/admin/libraries/{lib['id']}").status_code == 404


def test_single_folder_scan_and_history(panel):
    tv = next(x for x in store.libraries() if x["kind"] == "shows")
    assert panel.post("/api/admin/scan", json={"library_id": tv["id"]}).json()["started"]
    hist = panel.get("/api/admin/scans").json()
    assert hist[0]["library"] == tv["path"] and hist[0]["files_seen"] == 3 and hist[0]["trigger"] == "manual"
    assert panel.post("/api/admin/scan", json={"library_id": "nope"}).status_code == 404
    assert panel.get("/api/admin/scan").json()["files_total"] == 3


def test_legacy_media_paths_are_migrated_in_place(panel):
    # On the NAS (Linux) every path uses "/": rebuild the file's path that way, as the old /media mount stored it.
    movies = next(x for x in store.libraries() if x["kind"] == "movies")["path"]
    with db.connect() as con:
        f = con.execute("SELECT id, path, item_id FROM file WHERE path LIKE '%Heat%.mkv'").fetchone()
        rel = f["path"][len(movies):].replace("\\", "/")
        con.execute("UPDATE file SET path=? WHERE id=?", ("/media/movies" + rel, f["id"]))
        con.execute("INSERT INTO progress(item_id, position_ms, duration_ms, updated_at, file_id) VALUES (?,?,?,?,?)",
                    (f["item_id"], 5000, 6000000, 1.0, f["id"]))
    store._migrate_legacy_paths()
    store._migrate_legacy_paths()  # a second start changes nothing
    with db.connect() as con:
        assert con.execute("SELECT path FROM file WHERE id=?", (f["id"],)).fetchone()["path"] == movies + rel
        assert con.execute("SELECT file_id FROM progress WHERE item_id=?", (f["item_id"],)).fetchone()["file_id"] == f["id"]


# ---------------------------------------------------------------- settings
def test_settings_change_without_restart(panel):
    s = panel.put("/api/admin/settings", json={"language": "en-US", "scan_minutes": 30, "tmdb_token": " abc123456789 "}).json()
    assert (s["language"], s["scan_minutes"], s["tmdb_token_set"], s["tmdb_token_hint"]) == ("en-US", 30, True, "6789")
    c = tmdb.client()
    assert c.enabled and c.language == "en-US"
    assert panel.put("/api/admin/settings", json={"language": "xx"}).status_code == 400
    assert panel.put("/api/admin/settings", json={"scan_minutes": -1}).status_code == 400
    panel.put("/api/admin/settings", json={"tmdb_token": ""})
    assert not tmdb.client().enabled
    assert panel.post("/api/admin/tmdb/test", json={}).json() == {"ok": False, "message": "nessun token impostato"}


def test_regenerated_token_replaces_the_old_one(panel):
    new = panel.post("/api/admin/token/regenerate").json()["app_token"]
    assert new != TOKEN and (settings.data_dir / "app_token").read_text() == new
    assert panel.get("/api/movies").status_code == 401  # still sending the old token
    assert panel.get("/api/movies", headers={"Authorization": f"Bearer {new}"}).status_code == 200


# ---------------------------------------------------------------- library
def test_items_filters_detail_cleanup(panel):
    assert panel.get("/api/admin/items", params={"filter": "unmatched"}).json()["total"] == 3
    assert panel.get("/api/admin/items", params={"type": "episode"}).json()["total"] == 3
    assert panel.get("/api/admin/items", params={"filter": "missing"}).json()["total"] == 0
    heat = panel.get("/api/admin/items", params={"q": "heat"}).json()["items"][0]
    d = panel.get(f"/api/admin/items/{heat['id']}").json()
    assert d["files_all"][0]["path"].endswith(".mkv") and len(d["files_all"][0]["subs"]) == 1

    panel.put(f"/api/progress/{heat['id']}", json={"position_ms": 600_000, "duration_ms": 6_000_000})
    assert panel.get(f"/api/admin/items/{heat['id']}").json()["resume"]["position_ms"] == 600_000
    assert panel.post(f"/api/admin/items/{heat['id']}/progress/reset").json()["reset"] == 1
    assert panel.get(f"/api/admin/items/{heat['id']}").json()["resume"] is None

    (panel.root / "movies" / "Cape Fear 1991.mkv").unlink()
    scanner.scan()
    missing = panel.get("/api/admin/items", params={"filter": "missing"}).json()
    assert [i["title"] for i in missing["items"]] == ["Cape Fear"]
    assert panel.post("/api/admin/files/cleanup").json() == {"files": 1, "items": 1}
    assert _movies(panel) == ["Heat"]


def test_rename_list(panel):
    assert panel.patch("/api/lists/1", json={"name": "Da guardare"}).json()["name"] == "Da guardare"
    lid = panel.post("/api/lists", json={"name": "Horror"}).json()["id"]
    assert panel.patch(f"/api/lists/{lid}", json={"name": "Da guardare"}).status_code == 409
    assert panel.patch("/api/lists/999", json={"name": "X"}).status_code == 404


# ---------------------------------------------------------------- maintenance
def test_logs_backup_and_cache(panel):
    logs = panel.get("/api/admin/logs").json()
    assert any("scan started" in r["message"] for r in logs)
    after = logs[-1]["seq"]
    assert all(r["seq"] > after for r in panel.get("/api/admin/logs", params={"after": after}).json())
    assert all(r["level"] in ("WARNING", "ERROR") for r in panel.get("/api/admin/logs", params={"level": "WARNING"}).json())
    r = panel.get("/api/admin/backup")
    assert r.status_code == 200 and r.content.startswith(b"SQLite format 3")
    assert "filmografo-" in r.headers["content-disposition"]
    assert panel.get("/api/admin/cache/images").json()["files"] == 0
    assert panel.delete("/api/admin/cache/images").status_code == 200
