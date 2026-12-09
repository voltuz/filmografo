import io
import struct
import zipfile

import pytest

from app import scanner, subsources
from app.config import settings
from app.subsources import Result, SubError

EN = {"Accept-Language": "en-GB,en;q=0.9"}
SRT_CP1252 = "1\n00:00:01,000 --> 00:00:02,000\nPiù là\n".encode("cp1252")


class Fake:
    def __init__(self, name, results=(), fail=None, data=SRT_CP1252):
        self.name, self.results, self.fail, self.data = name, list(results), fail, data
        self.seen = None

    def search(self, ctx):
        self.seen = ctx
        if self.fail:
            raise self.fail
        return self.results

    def download(self, ref, ctx):
        return self.data, "srt", f"{ref}.srt", 7


def _heat(client):
    heat = next(m for m in client.get("/api/movies").json() if m["title"] == "Heat")
    return heat, client.get(f"/api/items/{heat['id']}").json()["files"][0]


@pytest.fixture()
def fakes(monkeypatch):
    os_ = Fake("opensubtitles", [
        Result("opensubtitles", "1", "eng", "Heat.EN", downloads=900),
        Result("opensubtitles", "2", "ita", "Heat.IT.popular", downloads=500),
        Result("opensubtitles", "3", "ita", "Heat.IT.synced", downloads=10, hash_match=True),
    ])
    sd = Fake("subdl", fail=RuntimeError("boom"))
    available = {"opensubtitles": os_, "subdl": sd}
    monkeypatch.setattr(subsources, "providers", lambda: available)
    return available


def test_search_sorts_and_keeps_going_when_a_source_fails(client, fakes):
    _, f = _heat(client)
    r = client.get(f"/api/files/{f['id']}/subs/search").json()
    assert [x["name"] for x in r["results"]] == ["Heat.IT.synced", "Heat.IT.popular", "Heat.EN"]
    assert r["results"][0]["provider_name"] == "OpenSubtitles"
    assert r["errors"] == [{"provider": "subdl", "message": "SubDL: ricerca non riuscita"}]
    ctx = fakes["opensubtitles"].seen
    assert (ctx.kind, ctx.title, ctx.year, ctx.langs) == ("movie", "Heat", 1995, ["ita", "eng"])
    # English client: English first, and the error in English (it is made in a worker thread).
    r = client.get(f"/api/files/{f['id']}/subs/search", headers=EN).json()
    assert fakes["opensubtitles"].seen.langs == ["eng"]
    assert r["errors"][0]["message"] == "SubDL: search failed"
    client.get(f"/api/files/{f['id']}/subs/search?langs=fr,ita")
    assert fakes["opensubtitles"].seen.langs == ["fre", "ita"]


def test_episode_context_uses_the_series(client, fakes):
    show = client.get("/api/shows").json()[0]
    ep = client.get(f"/api/shows/{show['id']}/seasons/1").json()[1]
    f = client.get(f"/api/items/{ep['id']}").json()["files"][0]
    client.get(f"/api/files/{f['id']}/subs/search")
    ctx = fakes["opensubtitles"].seen
    assert (ctx.kind, ctx.season, ctx.episode) == ("episode", 1, 2)


def test_no_source_configured(client, monkeypatch):
    monkeypatch.setattr(subsources, "providers", lambda: {})
    _, f = _heat(client)
    r = client.get(f"/api/files/{f['id']}/subs/search")
    assert r.status_code == 400 and "nessuna fonte" in r.json()["detail"]
    assert client.get("/api/files/99999/subs/search").status_code == 404


def test_download_is_stored_served_and_survives_rescans(client, fakes):
    heat, f = _heat(client)
    r = client.post(f"/api/files/{f['id']}/subs/download",
                    json={"provider": "opensubtitles", "ref": "3", "lang": "it", "label": "Heat.IT.synced"}).json()
    sub = r["sub"]
    assert r["remaining"] == 7
    assert (sub["lang"], sub["source"], sub["provider"], sub["label"], sub["codec"]) == \
        ("ita", "download", "opensubtitles", "Heat.IT.synced", "srt")
    stored = list((settings.subs_dir / str(f["id"])).iterdir())
    assert len(stored) == 1 and stored[0].read_bytes() == SRT_CP1252  # kept exactly as downloaded
    assert "Più là" in client.get(sub["url"]).content.decode("utf-8")  # served as UTF-8

    up = client.put(f"/api/admin/files/{f['id']}/subs?name=mine.en.srt&lang=eng&sdh=true", content=SRT_CP1252)
    assert up.status_code == 200 and up.json()["source"] == "upload" and up.json()["sdh"]

    def sources():
        subs = client.get(f"/api/items/{heat['id']}").json()["files"][0]["external_subs"]
        return sorted((s["source"], s["lang"]) for s in subs)

    expected = [("download", "ita"), ("sidecar", "ita"), ("upload", "eng")]
    assert sources() == expected
    scanner.scan()
    scanner.scan(full=True)
    assert sources() == expected

    # A new sidecar shows up on rescan next to the kept ones.
    (client.root / "movies" / "Heat" / "Heat.1995.1080p.BluRay.REMUX.en.srt").write_bytes(SRT_CP1252)
    scanner.scan(full=True)
    assert sources() == sorted(expected + [("sidecar", "eng")])


def test_download_errors(client, fakes):
    _, f = _heat(client)
    r = client.post(f"/api/files/{f['id']}/subs/download", json={"provider": "nope", "ref": "x"})
    assert r.status_code == 400 and "non configurata" in r.json()["detail"]
    fakes["opensubtitles"].data = b"  \n"
    r = client.post(f"/api/files/{f['id']}/subs/download", json={"provider": "opensubtitles", "ref": "1"})
    assert r.status_code == 400


def test_upload_and_delete(client):
    heat, f = _heat(client)
    assert client.put(f"/api/admin/files/{f['id']}/subs?name=x.txt", content=b"hi").status_code == 400
    assert client.put(f"/api/admin/files/{f['id']}/subs?name=x.srt", content=b"").status_code == 400
    assert client.put("/api/admin/files/99999/subs?name=x.srt", content=b"1").status_code == 404
    sup = client.put(f"/api/admin/files/{f['id']}/subs?name=Heat.ita.forced.sup&lang=ita&forced=1",
                     content=b"PG" + b"\x00" * 100).json()
    assert sup["codec"] == "sup" and sup["forced"]
    path = next((settings.subs_dir / str(f["id"])).iterdir())

    detail = client.get(f"/api/admin/items/{heat['id']}").json()
    subs = detail["files_all"][0]["subs"]
    sidecar = next(s for s in subs if s["source"] == "sidecar")
    assert client.delete(f"/api/admin/subs/{sidecar['id']}").status_code == 400  # NAS is read-only
    assert client.delete(f"/api/admin/subs/{sup['id']}").json() == {"ok": True}
    assert not path.exists()
    assert client.delete(f"/api/admin/subs/{sup['id']}").status_code == 404
    assert client.get("/api/admin/items/{}".format(heat["id"])).json()["files_all"][0]["subs"] == [
        s for s in subs if s["id"] != sup["id"]]


def test_orphan_folders_are_swept(client):
    _, f = _heat(client)
    client.put(f"/api/admin/files/{f['id']}/subs?name=a.srt", content=SRT_CP1252)
    (settings.subs_dir / "424242").mkdir()
    assert subsources.sweep_orphans() == 1
    assert (settings.subs_dir / str(f["id"])).is_dir()


def _zip(files: dict[str, bytes]) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        for name, data in files.items():
            z.writestr(name, data)
    return buf.getvalue()


def test_pick_from_zip():
    data = _zip({"readme.txt": b"x", "Heat.srt": b"1" * 50, "Heat.short.srt": b"1" * 5})
    assert subsources.pick_from_zip(data)[1:] == ("srt", "Heat.srt")
    pack = _zip({f"Show.S01E0{e}.srt": str(e).encode() * (10 - e) for e in (1, 2, 3)})
    assert subsources.pick_from_zip(pack, 1, 2) == (b"2" * 8, "srt", "Show.S01E02.srt")
    assert subsources.pick_from_zip(_zip({"show.1x03.ass": b"a"}), 1, 3)[1] == "ass"
    with pytest.raises(SubError):
        subsources.pick_from_zip(pack, 1, 9)
    with pytest.raises(SubError):
        subsources.pick_from_zip(_zip({"a.txt": b"x"}))
    with pytest.raises(SubError):
        subsources.pick_from_zip(b"not a zip")
    with pytest.raises(SubError):
        subsources.pick_from_zip(_zip({"big.srt": b"1" * (subsources.MAX_TEXT + 1)}))


def test_moviehash(tmp_path):
    import os
    data = os.urandom(300_000)
    p = tmp_path / "v.mkv"
    p.write_bytes(data)
    expected = len(data)
    for chunk in (data[:65536], data[-65536:]):
        for i in range(0, 65536, 8):
            expected += int.from_bytes(chunk[i:i + 8], "little")
    assert subsources.moviehash(p) == f"{expected % 2 ** 64:016x}"
    (tmp_path / "small.mkv").write_bytes(b"x" * 1000)
    assert subsources.moviehash(tmp_path / "small.mkv") is None
    assert struct.calcsize("<Q") == 8


def test_languages():
    assert subsources.lang3("IT") == "ita" and subsources.lang3("pt-BR") == "por" and subsources.lang3(None) is None
    assert subsources.lang2("ita") == "it" and subsources.lang2("fra") == "fr" and subsources.lang2("en") == "en"


def test_settings_never_return_secrets(client):
    client.put("/api/admin/settings", json={"opensubtitles_api_key": "  KEY-1234567890-abcd ",
                                            "opensubtitles_user": "me", "opensubtitles_password": "s3cret pw",
                                            "subdl_api_key": "SUBDL-0987654321"})
    s = client.get("/api/admin/settings")
    text = s.text
    assert "KEY-1234567890" not in text and "s3cret" not in text and "SUBDL-0987" not in text
    j = s.json()
    assert j["opensubtitles_api_key_set"] and j["opensubtitles_api_key_hint"] == "abcd"
    assert j["opensubtitles_password_set"] and "opensubtitles_password_hint" not in j
    assert j["opensubtitles_user"] == "me"
    names = set(subsources.providers())
    assert names == {"opensubtitles", "subdl"}


def test_opensubtitles_request_and_parsing(monkeypatch, tmp_path):
    import httpx
    seen = []

    def handler(request: httpx.Request):
        seen.append(request)
        return httpx.Response(200, json={"data": [{"attributes": {
            "language": "it", "release": "Brazil Criterion Edition", "download_count": 2534, "hearing_impaired": False,
            "foreign_parts_only": False, "moviehash_match": True, "ai_translated": False, "machine_translated": False,
            "files": [{"file_id": 4242, "file_name": "brazil.srt"}]}}]})

    real = subsources._http
    monkeypatch.setattr(subsources, "_http", lambda **kw: real(transport=httpx.MockTransport(handler), **kw))
    video = tmp_path / "Brazil.mkv"
    video.write_bytes(b"\x01" * 200_000)
    os_ = subsources.OpenSubtitles("KEY")
    ctx = subsources.SearchContext(kind="movie", title="Brazil", year=1985, tmdb_id=68, path=video, size=200_000,
                                   langs=["ita", "eng"])
    [r] = os_.search(ctx)
    q = dict(seen[0].url.params)
    assert q == {"languages": "en,it", "moviehash": subsources.moviehash(video), "tmdb_id": "68", "type": "movie"}
    assert list(q) == sorted(q)  # the API wants sorted parameters
    assert seen[0].headers["Api-Key"] == "KEY" and seen[0].headers["User-Agent"].startswith("Filmografo v")
    assert (r.ref, r.lang, r.name, r.downloads, r.hash_match) == ("4242", "ita", "Brazil Criterion Edition", 2534, True)

    ep = subsources.SearchContext(kind="episode", title="The Sopranos", tmdb_id=1398, season=1, episode=2, langs=["ita"])
    os_.search(ep)
    assert dict(seen[1].url.params) == {"episode_number": "2", "languages": "it", "parent_tmdb_id": "1398",
                                        "season_number": "1", "type": "episode"}
