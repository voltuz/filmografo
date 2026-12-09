import socket

from app import db, speedtest


def _start(c, client="shield"):
    r = c.post("/api/speedtest/start", json={"client": client, "device": "SHIELD Android TV"})
    assert r.status_code == 200
    return r.json()


def test_requires_auth(client):
    assert client.post("/api/speedtest/start", json={}, headers={"Authorization": "Bearer nope"}).status_code == 401


def test_download_upload_disk_and_udp_echo(client):
    s = _start(client)
    r = client.get("/api/speedtest/download", params={"id": s["id"], "seconds": 0.3})
    assert r.status_code == 200 and len(r.content) >= speedtest.CHUNK
    assert len(set(r.content[:4096])) > 200  # random, not compressible

    up = client.post("/api/speedtest/upload", params={"id": s["id"]}, content=b"x" * 3_000_000).json()
    assert up["bytes"] == 3_000_000 and up["seconds"] > 0

    with db.connect() as con:  # make one file big enough for the disk test
        con.execute("UPDATE file SET size=? WHERE path LIKE '%Heat%.mkv'", (300_000,))
    d = client.get("/api/speedtest/disk", params={"id": s["id"], "seconds": 0.2}).json()
    assert d["mbps"] is None  # every test file is under 64 MB: nothing to measure, no error

    assert s["udp_port"]
    key = bytes.fromhex(s["key"])
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as u:
        u.settimeout(2)
        u.sendto(key + b"\x00\x00\x00\x01hello", ("127.0.0.1", s["udp_port"]))
        assert u.recvfrom(2048)[0] == key + b"\x00\x00\x00\x01hello"
        u.sendto(b"wrongkey" + b"hello", ("127.0.0.1", s["udp_port"]))
        u.settimeout(0.5)
        try:
            u.recvfrom(2048)
            raise AssertionError("an unknown key must not be echoed")
        except socket.timeout:
            pass

    assert client.get("/api/speedtest/download", params={"id": "nope"}).status_code == 404


def test_report_findings_and_history(client):
    s = _start(client)
    with db.connect() as con:  # pretend the library has an 80 Mb/s 4K remux
        con.execute("UPDATE file SET info=json_set(info, '$.bitrate', 80000000) WHERE path LIKE '%Heat%.mkv'")
    # 8 s at ~400 Mb/s with a dip, from 250 ms bins.
    bins = [12_500_000] * 32
    bins[20:24] = [1_000_000] * 4
    rep = client.post("/api/speedtest/finish", params={"id": s["id"]}, json={
        "network": {"type": "wifi", "rssi": -72, "freq_mhz": 2437, "link_mbps": 72},
        "ping_ms": [1.2, 1.4, 1.1],
        "udp_idle": {"sent": 100, "received": 100, "rtts_ms": [1.0, 1.2, 1.1]},
        "udp_loaded": {"sent": 200, "received": 196, "rtts_ms": [40.0, 80.0, 120.0]},
        "download_bins": bins, "upload_bytes": 50_000_000, "upload_seconds": 2.0,
    }).json()
    assert rep["download_mbps"] > 300 and rep["download_worst_mbps"] < 50
    assert rep["loss_pct"] == 0 and rep["loss_loaded_pct"] == 2.0
    assert rep["upload_mbps"] == 200.0
    titles = [f["title"] for f in rep["findings"]]
    assert any("Troppo lenta" in t or "Al limite" in t for t in titles)  # the 4 s dip is below 80 × 1.5
    assert any("Velocità instabile" in t for t in titles)
    assert any("Perdita di pacchetti alta" in t for t in titles)
    assert any("Segnale Wi-Fi debole" in t for t in titles) and any("2,4 GHz" in t for t in titles)
    assert any("latenza sale" in t for t in titles)
    assert rep["verdict"]["level"] == "bad" and rep["findings"][0]["level"] == "bad"

    hist = client.get("/api/speedtest/history").json()
    assert hist[0]["id"] == s["id"] and hist[0]["device"] == "SHIELD Android TV"
    assert client.post("/api/speedtest/finish", params={"id": s["id"]}, json={}).status_code == 404  # used up


def test_cable_link_findings(client):
    def run(mbps):
        s = _start(client)
        bins = [int(mbps * 1e6 / 8 / 4)] * 32
        return [f["title"] for f in client.post("/api/speedtest/finish", params={"id": s["id"]}, json={
            "network": {"type": "ethernet"}, "download_bins": bins,
            "upload_bytes": int(mbps * 1e6 / 8 * 5), "upload_seconds": 5}).json()["findings"]]
    assert "Il cavo va a 100 Mb/s" in run(94)
    assert any(t.startswith("Via cavo ci si aspetterebbe di più") for t in run(223))
    titles = run(940)
    assert not any("100 Mb/s" in t or "aspetterebbe" in t for t in titles)
    assert any("Al massimo di un collegamento da 1 Gb/s" in t for t in titles)


def test_browser_report_uses_tcp_retransmissions(client):
    s = _start(client, "browser")
    speedtest._sessions[s["id"]]["retrans_pct"] = 0.1
    rep = client.post("/api/speedtest/finish", params={"id": s["id"]}, json={
        "ping_ms": [2.0, 2.5], "loaded_ping_ms": [3.0, 4.0], "download_bins": [25_000_000] * 32}).json()
    assert rep["loss_pct"] is None and rep["retrans_pct"] == 0.1
    titles = [f["title"] for f in rep["findings"]]
    assert "Nessuna perdita rilevante" in titles and "Test fatto da questo browser" in titles
    assert rep["verdict"]["level"] == "ok"
