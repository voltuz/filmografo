import hashlib

from app import scanner, store


def test_auth_required(client):
    assert client.get("/api/home", headers={"Authorization": "Bearer nope"}).status_code == 401
    assert client.get("/api/ping", headers={"Authorization": ""}).status_code == 200


def test_library_and_stream_is_byte_identical(client):
    movies = client.get("/api/movies").json()
    titles = sorted(m["title"] for m in movies)
    assert titles == ["Cape Fear", "Heat"]
    heat = next(m for m in movies if m["title"] == "Heat")
    assert heat["badges"] == ["1080p", "DTS-HD MA"]
    assert "runtime_min" in heat and heat["genres"] == []
    detail = client.get(f"/api/items/{heat['id']}").json()
    f = detail["files"][0]
    assert f["external_subs"][0]["lang"] == "ita"

    full = client.get(f["url"])
    assert full.status_code == 200
    assert hashlib.sha256(full.content).digest() == hashlib.sha256(client.payload).digest()

    part = client.get(f["url"], headers={"Range": "bytes=1000-1999"})
    assert part.status_code == 206
    assert part.content == client.payload[1000:2000]
    assert part.headers["content-range"] == f"bytes 1000-1999/{len(client.payload)}"

    head = client.head(f["url"])
    assert head.status_code == 200 and head.headers["content-length"] == str(len(client.payload))
    assert client.get(f["url"], headers={"Range": f"bytes={len(client.payload)}-"}).status_code == 416

    sub = client.get(f["external_subs"][0]["url"])
    assert "Città è già perché" in sub.content.decode("utf-8")


def test_progress_continue_and_watched(client):
    heat = next(m for m in client.get("/api/movies").json() if m["title"] == "Heat")
    client.put(f"/api/progress/{heat['id']}", json={"position_ms": 600_000, "duration_ms": 6_000_000})
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert rows["continue"]["items"][0]["id"] == heat["id"]
    assert rows["continue"]["items"][0]["progress"] == 0.1

    r = client.put(f"/api/progress/{heat['id']}", json={"position_ms": 5_700_000, "duration_ms": 6_000_000}).json()
    assert r["watched"]
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert "continue" not in rows


def test_reset_progress_takes_a_film_out_of_continue(client):
    heat = next(m for m in client.get("/api/movies").json() if m["title"] == "Heat")
    client.put(f"/api/progress/{heat['id']}", json={"position_ms": 600_000, "duration_ms": 6_000_000, "audio": "eng"})
    assert client.post(f"/api/progress/{heat['id']}/reset").json() == {"ok": True}
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert "continue" not in rows
    assert client.get(f"/api/items/{heat['id']}").json()["resume"]["position_ms"] == 0


def test_reset_progress_keeps_the_series_out_until_watched_again(client):
    show = client.get("/api/shows").json()[0]
    eps = client.get(f"/api/shows/{show['id']}/seasons/1").json()
    client.post(f"/api/watched/{eps[0]['id']}", json={"watched": True})
    client.put(f"/api/progress/{eps[1]['id']}", json={"position_ms": 600_000, "duration_ms": 3_000_000})
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert [c["id"] for c in rows["continue"]["items"]] == [eps[1]["id"]]

    client.post(f"/api/progress/{eps[1]['id']}/reset")
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert "continue" not in rows  # not even as the next episode
    assert client.get(f"/api/items/{show['id']}").json()["next_up"]["episode"] == 2  # the show page still offers it

    # Watching on brings it back.
    client.put(f"/api/progress/{eps[1]['id']}", json={"position_ms": 2_900_000, "duration_ms": 3_000_000})
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert rows["continue"]["items"][0]["episode"] == 3


def test_reset_on_an_unstarted_next_episode_takes_the_series_out(client):
    show = client.get("/api/shows").json()[0]
    eps = client.get(f"/api/shows/{show['id']}/seasons/1").json()
    client.post(f"/api/watched/{eps[0]['id']}", json={"watched": True})
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert rows["continue"]["items"][0]["id"] == eps[1]["id"]  # the next episode, not started
    client.post(f"/api/progress/{eps[1]['id']}/reset")
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert "continue" not in rows
    assert client.get(f"/api/items/{eps[0]['id']}").json()["watched"]  # what was watched stays watched


def test_shows_next_episode_and_up_next(client):
    show = client.get("/api/shows").json()[0]
    assert show["episode_count"] == 3
    detail = client.get(f"/api/items/{show['id']}").json()
    assert detail["seasons"][0]["season"] == 1
    eps = client.get(f"/api/shows/{show['id']}/seasons/1").json()
    assert [e["episode"] for e in eps] == [1, 2, 3]
    nxt = client.get(f"/api/next/{eps[0]['id']}").json()["next"]
    assert nxt["episode"] == 2

    client.post(f"/api/watched/{eps[0]['id']}", json={"watched": True})
    rows = {r["id"]: r for r in client.get("/api/home").json()["rows"]}
    assert rows["continue"]["items"][0]["episode"] == 2
    assert client.get(f"/api/items/{show['id']}").json()["next_up"]["episode"] == 2


def test_watchlist(client):
    heat = next(m for m in client.get("/api/movies").json() if m["title"] == "Heat")
    client.put(f"/api/lists/1/items/{heat['id']}")
    assert client.get(f"/api/items/{heat['id']}").json()["in_watchlist"]
    assert client.get("/api/lists").json()[0] == {"id": 1, "name": "Da vedere", "count": 1}


def test_sort_reverse(client):
    titles = lambda q: [m["title"] for m in client.get(f"/api/movies{q}").json()]
    assert titles("?sort=title") == ["Cape Fear", "Heat"]
    assert titles("?sort=title&reverse=true") == ["Heat", "Cape Fear"]
    # Heat has a year, Cape Fear's comes from the file name too: both orders keep a full list.
    assert sorted(titles("?sort=year")) == sorted(titles("?sort=year&reverse=true")) == ["Cape Fear", "Heat"]
    for sort in ("title", "added", "year", "rating"):
        for rev in ("false", "true"):
            assert len(client.get(f"/api/shows?sort={sort}&reverse={rev}").json()) == 1


def test_scan_reports_new_items(client):
    s = client.get("/api/scan").json()
    assert (s["new_movies"], s["new_shows"], s["new_episodes"]) == (2, 1, 3)
    first_id = s["scan_id"]

    (client.root / "movies" / "Ronin 1998.mkv").write_bytes(b"r" * 1000)
    scanner.scan()
    s = client.get("/api/scan").json()
    assert s["scan_id"] == first_id + 1 and not s["running"]
    assert (s["new_movies"], s["new_shows"], s["new_episodes"]) == (1, 0, 0)

    scanner.scan()  # nothing changed
    assert client.get("/api/scan").json()["new_movies"] == 0


def test_file_that_comes_back_is_listed_again(client):
    film = client.root / "movies" / "Cape Fear 1991.mkv"
    film.rename(client.root / "away.mkv")
    scanner.scan()
    assert [m["title"] for m in client.get("/api/movies").json()] == ["Heat"]
    (client.root / "away.mkv").rename(film)  # same size and time: not probed again, only listed again
    scanner.scan()
    assert scanner.status.files_probed == 0
    assert len(client.get("/api/movies").json()) == 2


def test_probe_failure_is_reported_and_the_scan_goes_on(client, monkeypatch):
    from app import probe
    ok = probe.run_ffprobe

    def run(path):
        if path.name.startswith("Ronin"):
            raise RuntimeError("broken file")
        return ok(path)
    monkeypatch.setattr(probe, "run_ffprobe", run)
    (client.root / "movies" / "Ronin 1998.mkv").write_bytes(b"r" * 1000)
    (client.root / "movies" / "Thief 1981.mkv").write_bytes(b"t" * 1000)
    scanner.scan()
    assert scanner.status.errors == ["Ronin 1998.mkv: broken file"]
    assert scanner.status.files_seen == scanner.status.files_total
    assert "Thief" in {m["title"] for m in client.get("/api/movies").json()}


def test_missing_root_does_not_hide_library(client):
    # The film folder goes offline (share unmounted, NAS still booting): its titles must stay.
    movies = next(lib for lib in store.libraries() if lib["kind"] == "movies")
    (client.root / "movies").rename(client.root / "movies-offline")
    scanner.scan()
    assert len(client.get("/api/movies").json()) == 2
    (client.root / "movies-offline").rename(client.root / "movies")
    assert store.library(movies["id"])  # the folder setting is untouched


def test_person_pages(client):
    from app import db
    movies = {m["title"]: m["id"] for m in client.get("/api/movies").json()}
    show = client.get("/api/shows").json()[0]["id"]
    with db.connect() as con:
        con.execute("UPDATE item SET cast_json=?, crew_json=? WHERE id=?", (
            db.dumps([{"id": 1158, "name": "Al Pacino", "character": "Hanna"}]),
            db.dumps([{"id": 7, "name": "Michael Mann", "job": "Director"},
                      {"id": 7, "name": "Michael Mann", "job": "Screenplay"},
                      {"id": 9, "name": "Dante Spinotti", "job": "Director of Photography"}]), movies["Heat"]))
        # Cape Fear predates server 1.4.0: names only, no crew yet.
        con.execute("UPDATE item SET cast_json=?, directors=? WHERE id=?", (
            db.dumps([{"name": "Al Pacino", "character": "?"}]), db.dumps(["Michael Mann"]), movies["Cape Fear"]))
        con.execute("UPDATE item SET cast_json=? WHERE id=?",
                    (db.dumps([{"id": 1158, "name": "Al Pacino", "character": "Tony"}]), show))

    p = client.get("/api/person", params={"id": 1158, "name": "Al Pacino"}).json()
    assert [s["role"] for s in p["sections"]] == ["cast"]
    assert {c["id"] for c in p["sections"][0]["items"]} == {movies["Heat"], movies["Cape Fear"], show}

    p = client.get("/api/person", params={"id": 7, "name": "Michael Mann"}).json()
    roles = {s["role"]: [c["id"] for c in s["items"]] for s in p["sections"]}
    assert list(roles) == ["director", "writer"]
    assert set(roles["director"]) == {movies["Heat"], movies["Cape Fear"]} and roles["writer"] == [movies["Heat"]]

    p = client.get("/api/person", params={"name": "dante spinotti"}).json()
    assert [s["role"] for s in p["sections"]] == ["photography"]
    assert client.get(f"/api/items/{movies['Heat']}").json()["crew"][2]["job"] == "Director of Photography"
    assert [m["id"] for m in client.get("/api/search", params={"q": "Spinotti"}).json()] == [movies["Heat"]]
