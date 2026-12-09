import os

import pytest
from fastapi.testclient import TestClient

from app import probe, scanner
from app.config import settings

TOKEN = "test-token"


def _set(name, value):
    object.__setattr__(settings, name, value)


@pytest.fixture()
def client(tmp_path, monkeypatch):
    """A server over a small fake NAS volume (tmp_path) with a film folder and a series folder, already scanned."""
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
                     scan_interval_min=0, browse_root=tmp_path, udp_port=0).items():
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
        c.root = tmp_path
        c.headers["Authorization"] = f"Bearer {TOKEN}"
        yield c
