"""Server-made text follows each request's Accept-Language (Italian without one)."""
from app import db, i18n, speedtest

from .conftest import TOKEN
from .test_speedtest import _start

EN = {"Accept-Language": "en-GB,en;q=0.9"}


def test_header_parsing():
    assert i18n.from_header("en-US,it;q=0.5") == "en"
    assert i18n.from_header("it-IT,en;q=0.5") == "it"
    assert i18n.from_header(None) == "it" and i18n.from_header("fr-FR") == "it"


def test_every_translation_keeps_its_placeholders():
    import string
    fields = lambda s: {f for _, f, _, _ in string.Formatter().parse(s) if f}
    for it, en in i18n.EN.items():
        if it == "Anni {yy}":
            continue  # English shows the full decade instead
        assert fields(it) == fields(en), it


def test_home_rows_and_lists_in_english(client):
    movies = client.get("/api/movies").json()
    heat = next(m for m in movies if m["title"] == "Heat")
    client.put(f"/api/lists/1/items/{heat['id']}")
    client.put(f"/api/progress/{heat['id']}", json={"position_ms": 600_000, "duration_ms": 6_000_000})

    it_rows = {r["id"]: r["title"] for r in client.get("/api/home").json()["rows"]}
    en_rows = {r["id"]: r["title"] for r in client.get("/api/home", headers=EN).json()["rows"]}
    assert it_rows["continue"] == "Continua a guardare" and en_rows["continue"] == "Continue watching"
    assert it_rows["watchlist"] == "Da vedere" and en_rows["watchlist"] == "Watchlist"
    assert en_rows["recent_movies"] == "Recently added movies"

    assert client.get("/api/lists", headers=EN).json()[0]["name"] == "Watchlist"
    assert client.get("/api/lists").json()[0]["name"] == "Da vedere"
    # A name the user chose is theirs, in any language.
    client.patch("/api/lists/1", json={"name": "Stasera"})
    assert client.get("/api/lists", headers=EN).json()[0]["name"] == "Stasera"
    assert {r["id"]: r["title"] for r in client.get("/api/home", headers=EN).json()["rows"]}["watchlist"] == "Stasera"


def test_seasons_placeholders_and_errors_in_english(client):
    show = client.get("/api/shows").json()[0]
    en = client.get(f"/api/items/{show['id']}", headers=EN).json()
    assert en["seasons"][0]["title"] == "Season 1"
    assert client.get(f"/api/items/{show['id']}").json()["seasons"][0]["title"] == "Stagione 1"
    # Without TMDB the scanner stores "Episodio N": shown as "Episode N" in English.
    eps = client.get(f"/api/shows/{show['id']}/seasons/1", headers=EN).json()
    assert eps[0]["title"] == "Episode 1"

    assert client.get("/api/items/999999", headers=EN).json()["detail"] == "not found"
    assert client.get("/api/items/999999").json()["detail"] == "non trovato"
    assert client.delete("/api/lists/1", headers=EN).json()["detail"] == "the Watchlist can't be deleted"
    bad = client.get("/api/home", headers={**EN, "Authorization": "Bearer nope"})
    assert bad.status_code == 401 and bad.json()["detail"] == "invalid token"


def test_speed_test_report_in_english(client):
    s = _start(client)
    with db.connect() as con:
        con.execute("UPDATE file SET info=json_set(info, '$.bitrate', 80000000) WHERE path LIKE '%Heat%.mkv'")
    bins = [12_500_000] * 32
    bins[20:24] = [1_000_000] * 4
    rep = client.post("/api/speedtest/finish", params={"id": s["id"]}, headers=EN, json={
        "network": {"type": "wifi", "rssi": -72, "freq_mhz": 2437, "link_mbps": 72},
        "udp_idle": {"sent": 100, "received": 100, "rtts_ms": [1.0, 1.2, 1.1]},
        "udp_loaded": {"sent": 200, "received": 196, "rtts_ms": [40.0, 80.0, 120.0]},
        "download_bins": bins, "upload_bytes": 50_000_000, "upload_seconds": 2.0,
    }).json()
    titles = [f["title"] for f in rep["findings"]]
    assert "Unsteady speed" in titles
    assert "Weak Wi-Fi signal (-72 dBm)" in titles and "Wi-Fi at 2.4 GHz" in titles
    assert "High packet loss (2.0%)" in titles
    assert rep["verdict"]["title"] == "There are problems that can stall playback"
    assert not any("à" in f["detail"] or " di " in f["detail"] for f in rep["findings"])

    s = _start(client, "browser")
    speedtest._sessions[s["id"]]["retrans_pct"] = 0.1
    rep = client.post("/api/speedtest/finish", params={"id": s["id"]}, headers=EN, json={
        "ping_ms": [2.0, 2.5], "download_bins": [25_000_000] * 32}).json()
    assert "Test run from this browser" in [f["title"] for f in rep["findings"]]


def test_panel_language_setting(client):
    c = client
    c.headers.pop("Authorization", None)
    assert c.get("/api/admin/session").json()["panel_language"] == "it"
    assert c.post("/api/admin/setup", json={"password": "segreta1"}).status_code == 200
    assert c.get("/api/admin/settings").json()["panel_language"] == "it"
    assert c.put("/api/admin/settings", json={"panel_language": "de"}, headers=EN).json()["detail"] == \
        "language not supported"
    assert c.put("/api/admin/settings", json={"panel_language": "en"}).json()["panel_language"] == "en"
    assert c.get("/api/admin/session").json()["panel_language"] == "en"
    # The panel language does not touch the metadata language.
    assert c.get("/api/admin/settings").json()["language"] == "it-IT"
    c.headers["Authorization"] = f"Bearer {TOKEN}"
