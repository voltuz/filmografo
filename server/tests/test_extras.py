import os

import pytest

from app import scanner, store


@pytest.fixture()
def bonus(client):
    """The test library plus a folder of bonus content: one film folder (with a subfolder) and a pack folder
    with one subfolder per film, one of them for a film that isn't in the library."""
    root = client.root / "bonus"
    heat = root / "Heat"
    (heat / "extra").mkdir(parents=True)
    client.extra_payload = os.urandom(200_000)
    (heat / "Heat - Disc 2_t00.mkv").write_bytes(client.extra_payload)
    (heat / "Heat - Disc 2_t01.mkv").write_bytes(b"a" * 1000)
    (heat / "extra" / "Heat - Disc 2_t05.mkv").write_bytes(b"b" * 1000)
    cape = root / "Pack of Appendices" / "1. Cape Fear"
    cape.mkdir(parents=True)
    (cape / "3. Making Of.mkv").write_bytes(b"c" * 1000)
    (cape / "1. title_t01.mkv").write_bytes(b"d" * 1000)
    other = root / "Pack of Appendices" / "2. Not In The Library"
    other.mkdir()
    (other / "Interview.mkv").write_bytes(b"e" * 1000)
    (root / "loose_t00.mkv").write_bytes(b"f" * 1000)  # no folder: not attached to anything
    store.add_library(str(root), "extras")
    scanner.scan()
    client.bonus = root
    return client


def _movie(c, title):
    return next(m for m in c.get("/api/movies").json() if m["title"] == title)


def _extras(c, title):
    return c.get(f"/api/items/{_movie(c, title)['id']}/extras").json()


def _groups(c, **params):
    return {g["name"]: g for g in c.get("/api/admin/extras", params=params).json()["groups"]}


def test_folders_are_matched_and_titled(bonus):
    heat, cape = _movie(bonus, "Heat"), _movie(bonus, "Cape Fear")
    assert bonus.get(f"/api/items/{heat['id']}").json()["extras_count"] == 3
    assert bonus.get(f"/api/items/{cape['id']}").json()["extras_count"] == 2
    # Extras are not titles: the film lists don't change.
    assert sorted(m["title"] for m in bonus.get("/api/movies").json()) == ["Cape Fear", "Heat"]

    # Heat: same folder name as the film's folder; two sections (the folder and its subfolder), MakeMKV names numbered.
    h = _extras(bonus, "Heat")
    assert h["title"] == "Heat"
    assert [s["title"] for s in h["sections"]] == ["Heat", "Heat › extra"]
    assert [[i["title"] for i in s["items"]] for s in h["sections"]] == [["Extra 1", "Extra 2"], ["Extra 1"]]
    first = h["sections"][0]["items"][0]
    assert first["quality"] == "1080p" and first["duration_ms"] == 6_000_000 and not first["watched"]

    # Cape Fear: a pack's subfolder, matched by the film's title; a real file name becomes the title.
    c = _extras(bonus, "Cape Fear")
    assert len(c["sections"]) == 1 and c["sections"][0]["title"] is None
    assert [i["title"] for i in c["sections"][0]["items"]] == ["Extra 1", "Making Of"]

    groups = _groups(bonus)
    assert set(groups) == {"Heat", "Pack of Appendices/1. Cape Fear", "Pack of Appendices/2. Not In The Library"}
    assert groups["Heat"]["film"]["title"] == "Heat" and not groups["Heat"]["manual"]
    assert groups["Pack of Appendices/2. Not In The Library"]["film"] is None
    assert list(_groups(bonus, unassigned=True)) == ["Pack of Appendices/2. Not In The Library"]
    assert bonus.get("/api/items/999999/extras").status_code == 404

    libs = {lib["kind"]: lib for lib in bonus.get("/api/admin/libraries").json()["libraries"]}
    assert libs["extras"]["files"] == 6


def test_extra_streams_original_bytes_and_keeps_progress(bonus):
    clip = _extras(bonus, "Heat")["sections"][0]["items"][0]
    d = bonus.get(f"/api/extras/{clip['id']}").json()
    assert d["type"] == "extra" and d["title"] == "Extra 1" and d["show_title"] == "Heat"
    assert d["resume"] is None and d["files"][0]["external_subs"] == []
    url = d["files"][0]["url"]
    assert bonus.get(url).content == bonus.extra_payload
    part = bonus.get(url, headers={"Range": "bytes=100-199"})
    assert part.status_code == 206 and part.content == bonus.extra_payload[100:200]
    assert bonus.head(url).headers["content-length"] == str(len(bonus.extra_payload))

    r = bonus.put(f"/api/extras/{clip['id']}/progress",
                  json={"position_ms": 600_000, "duration_ms": 6_000_000, "audio": "eng|ac3|2", "sub": "off"})
    assert r.json() == {"watched": False}
    d = bonus.get(f"/api/extras/{clip['id']}").json()
    assert d["resume"] == {"position_ms": 600_000, "file_id": clip["id"], "audio": "eng|ac3|2", "sub": "off"}
    assert _extras(bonus, "Heat")["sections"][0]["items"][0]["progress"] == 0.1
    # An extra never shows up in Continua a guardare.
    assert "continue" not in {r["id"] for r in bonus.get("/api/home").json()["rows"]}

    assert bonus.put(f"/api/extras/{clip['id']}/progress",
                     json={"position_ms": 5_700_000, "duration_ms": 6_000_000}).json()["watched"]
    item = _extras(bonus, "Heat")["sections"][0]["items"][0]
    assert item["watched"] and item["position_ms"] == 0 and item["progress"] == 0
    # Watching it again: still watched during the first minute, then in progress again.
    bonus.put(f"/api/extras/{clip['id']}/progress", json={"position_ms": 30_000, "duration_ms": 6_000_000})
    assert _extras(bonus, "Heat")["sections"][0]["items"][0]["watched"]
    bonus.put(f"/api/extras/{clip['id']}/progress", json={"position_ms": 900_000, "duration_ms": 6_000_000})
    assert not _extras(bonus, "Heat")["sections"][0]["items"][0]["watched"]

    assert bonus.get("/api/extras/999999").status_code == 404
    assert bonus.put("/api/extras/999999/progress", json={"position_ms": 1, "duration_ms": 2}).status_code == 404


def test_panel_renames_hides_and_assigns(bonus):
    heat = _movie(bonus, "Heat")
    first, second = _extras(bonus, "Heat")["sections"][0]["items"]
    r = bonus.patch(f"/api/admin/extras/{first['id']}", json={"title": "  The Making of Heat "})
    assert r.json()["display_title"] == "The Making of Heat"
    assert _extras(bonus, "Heat")["sections"][0]["items"][0]["title"] == "The Making of Heat"
    bonus.patch(f"/api/admin/extras/{first['id']}", json={"title": ""})
    assert _extras(bonus, "Heat")["sections"][0]["items"][0]["title"] == "Extra 1"

    # Hidden: gone from the TV, and the other clips keep their numbers.
    bonus.patch(f"/api/admin/extras/{first['id']}", json={"hidden": True})
    assert bonus.get(f"/api/items/{heat['id']}").json()["extras_count"] == 2
    assert [i["title"] for i in _extras(bonus, "Heat")["sections"][0]["items"]] == ["Extra 2"]
    clips = _groups(bonus)["Heat"]["clips"]
    assert [(c["auto_title"], c["hidden"]) for c in clips] == [("Extra 1", True), ("Extra 2", False), ("Extra 1", False)]
    assert bonus.patch("/api/admin/extras/999999", json={"hidden": True}).status_code == 404

    # A folder matched to nothing, given to Heat by hand; a new scan keeps the choice.
    other = _groups(bonus)["Pack of Appendices/2. Not In The Library"]
    assert bonus.put("/api/admin/extras/assign", json={"path": other["path"], "item_id": heat["id"]}).json() == {
        "item_id": heat["id"]}
    scanner.scan(full=True)
    assert bonus.get(f"/api/items/{heat['id']}").json()["extras_count"] == 3
    titles = [s["title"] for s in _extras(bonus, "Heat")["sections"]]
    assert titles == ["Heat", "Heat › extra", "2. Not In The Library"]
    assert [i["title"] for i in _extras(bonus, "Heat")["sections"][2]["items"]] == ["Interview"]
    assert _groups(bonus, item_id=heat["id"]).keys() == {"Heat", "Pack of Appendices/2. Not In The Library"}

    # Back to automatic: matched again at once, to nothing.
    assert bonus.put("/api/admin/extras/assign", json={"path": other["path"], "item_id": None}).json() == {"item_id": None}
    assert bonus.get(f"/api/items/{heat['id']}").json()["extras_count"] == 2

    assert bonus.put("/api/admin/extras/assign", json={"path": "/nope", "item_id": heat["id"]}).status_code == 404
    show = bonus.get("/api/shows").json()[0]
    assert bonus.put("/api/admin/extras/assign", json={"path": other["path"], "item_id": show["id"]}).status_code == 404


def test_extra_that_comes_back_or_moves(bonus):
    heat = _movie(bonus, "Heat")
    clip = bonus.bonus / "Heat" / "extra" / "Heat - Disc 2_t05.mkv"
    clip.rename(bonus.root / "away.mkv")
    scanner.scan()
    assert bonus.get(f"/api/items/{heat['id']}").json()["extras_count"] == 2
    (bonus.root / "away.mkv").rename(clip)  # unchanged: listed again without a new probe
    scanner.scan()
    assert scanner.status.files_probed == 0
    assert [s["title"] for s in _extras(bonus, "Heat")["sections"]] == ["Heat", "Heat › extra"]
    # A pack left with one subfolder is one group: its files keep their paths but change group and section.
    pack = bonus.bonus / "Pack of Appendices"
    (pack / "2. Not In The Library").rename(bonus.root / "away")
    scanner.scan()
    assert scanner.status.files_probed == 0
    g = _groups(bonus)["Pack of Appendices"]
    assert sorted((c["section"], c["name"]) for c in g["clips"]) == [
        ("1. Cape Fear", "1. title_t01.mkv"), ("1. Cape Fear", "3. Making Of.mkv")]


def test_deleted_files_and_removed_folder(bonus):
    heat = _movie(bonus, "Heat")
    clip = _extras(bonus, "Heat")["sections"][1]["items"][0]
    (bonus.bonus / "Heat" / "extra" / "Heat - Disc 2_t05.mkv").unlink()
    scanner.scan()
    assert bonus.get(f"/api/items/{heat['id']}").json()["extras_count"] == 2
    assert len(_extras(bonus, "Heat")["sections"]) == 1
    assert bonus.get(f"/api/extras/{clip['id']}").status_code == 404
    assert bonus.get(f"/api/extras/{clip['id']}/stream").status_code == 404
    assert bonus.post("/api/admin/files/cleanup").json()["files"] == 1

    lib = next(lib for lib in store.libraries() if lib["kind"] == "extras")
    store.remove_library(lib["id"])
    scanner.scan()
    assert bonus.get(f"/api/items/{heat['id']}").json()["extras_count"] == 0
    assert _groups(bonus) == {}
