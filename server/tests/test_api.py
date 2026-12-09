import hashlib
import os
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app import db, probe, scanner
from app.config import settings

TOKEN = "test-token"


def _set(name, value):
    object.__setattr__(settings, name, value)


@pytest.fixture()
def client(tmp_path, monkeypatch):
    movies, tv, data = tmp_path / "movies", tmp_path / "tv", tmp_path / "data"
    (movies / "Heat").mkdir(parents=True)
    (movies / "@eaDir").mkdir()
    season = tv / "The.Sopranos.S01.BluRay.1080p"
    season.mkdir(parents=True)
    payload = os.urandom(300_000)
    (movies / "Heat" / "Heat.1995.1080p.BluRay.REMUX.mkv").write_bytes(payload)
    (movies / "Heat" / "Heat.1995.1080p.BluRay.REMUX.it.srt").write_bytes(
        "1\n00:00:01,000 --> 00:00:02,000\nCittà è già perché\n".encode("cp1252"))
    (movies / "Cape Fear 1991.mkv").write_bytes(b"x" * 1000)
    for e in (1, 2, 3):
        (season / f"The.Sopranos.S01E0{e}.1080p.mkv").write_bytes(b"e" * 1000)

    for k, v in dict(movie_roots=[movies], show_roots=[tv], data_dir=data, token=TOKEN, tmdb_token="",
                     scan_interval_min=0).items():
        _set(k, v)
    fake = {"format": {"format_name": "matroska,webm", "duration": "6000"}, "streams": [
        {"index": 0, "codec_type": "video", "codec_name": "h264", "width": 1920, "height": 1080,
         "pix_fmt": "yuv420p", "disposition": {}, "tags": {}},
        {"index": 1, "codec_type": "audio", "codec_name": "dts", "profile": "DTS-HD MA", "channels": 6,
         "disposition": {}, "tags": {"language": "eng"}}]}
    monkeypatch.setattr(probe, "run_ffprobe", lambda p: fake)
    from app.main import app
    with TestClient(app) as c:
        scanner.scan()
        c.payload = payload
        c.headers["Authorization"] = f"Bearer {TOKEN}"
        yield c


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
    assert len(client.get("/api/shows?sort=added&reverse=true").json()) == 1


def test_scan_reports_new_items(client):
    s = client.get("/api/scan").json()
    assert (s["new_movies"], s["new_shows"], s["new_episodes"]) == (2, 1, 3)
    first_id = s["scan_id"]

    movies = Path(settings.movie_roots[0])
    (movies / "Ronin 1998.mkv").write_bytes(b"r" * 1000)
    scanner.scan()
    s = client.get("/api/scan").json()
    assert s["scan_id"] == first_id + 1 and not s["running"]
    assert (s["new_movies"], s["new_shows"], s["new_episodes"]) == (1, 0, 0)

    scanner.scan()  # nothing changed
    assert client.get("/api/scan").json()["new_movies"] == 0


def test_missing_root_does_not_hide_library(client):
    _set("movie_roots", [Path("/does/not/exist")])
    scanner.scan()
    assert len(client.get("/api/movies").json()) == 2
