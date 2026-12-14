import pytest

from app import probe


def _stream(**kw):
    base = {"disposition": {}, "tags": {}}
    base.update(kw)
    return base


def test_dv7_truehd_atmos_pgs():
    data = {
        "format": {"format_name": "matroska,webm", "duration": "10140.5", "bit_rate": "68000000"},
        "streams": [
            _stream(index=0, codec_type="video", codec_name="hevc", profile="Main 10", width=3840, height=2160,
                    pix_fmt="yuv420p10le", color_transfer="smpte2084", r_frame_rate="24000/1001",
                    side_data_list=[{"side_data_type": "DOVI configuration record", "dv_profile": 7, "dv_level": 6,
                                     "rpu_present_flag": 1, "el_present_flag": 1,
                                     "dv_bl_signal_compatibility_id": 6}]),
            _stream(index=1, codec_type="audio", codec_name="truehd", profile="Dolby TrueHD + Dolby Atmos",
                    channels=8, channel_layout="7.1", tags={"language": "eng"}, disposition={"default": 1}),
            _stream(index=2, codec_type="audio", codec_name="ac3", channels=6, channel_layout="5.1(side)",
                    tags={"language": "ita"}),
            _stream(index=3, codec_type="audio", codec_name="ac3", channels=2, tags={"language": "eng",
                    "title": "Commentary with Christopher Nolan"}),
            _stream(index=4, codec_type="subtitle", codec_name="hdmv_pgs_subtitle", tags={"language": "ita"}),
            _stream(index=5, codec_type="subtitle", codec_name="hdmv_pgs_subtitle",
                    tags={"language": "ita", "title": "Forced"}, disposition={"forced": 1}),
        ],
        "chapters": [{"start_time": "0.0", "tags": {"title": "Chapter 01"}},
                     {"start_time": "9800.0", "tags": {"title": "End Credits"}}],
        "frames": [{"side_data_list": [{"side_data_type": "HDR Dynamic Metadata SMPTE2094-40 (HDR10+)"}]}],
    }
    info = probe.summarize(data)
    v = info["video"]
    assert (v["width"], v["bit_depth"], v["fps"]) == (3840, 10, 23.976)
    assert v["dv"] == {"profile": 7, "level": 6, "el": True, "bl_compat": 6}
    assert v["hdr"] == ["DV", "HDR10+"]
    a = info["audio"]
    assert a[0]["label"] == "TrueHD Atmos 7.1" and a[0]["atmos"]
    assert a[1]["label"] == "Dolby Digital 5.1" and a[1]["lang"] == "ita"
    assert a[2]["commentary"]
    assert [s["format"] for s in info["subs"]] == ["PGS", "PGS"]
    assert info["subs"][1]["forced"]
    assert info["chapters"][1] == {"start_ms": 9800000, "title": "End Credits"}
    assert info["badges"] == ["4K", "DV P7", "HDR10+", "Atmos"]


def test_dts_hd_ma_1080p():
    data = {
        "format": {"format_name": "matroska,webm", "duration": "3000"},
        "streams": [
            _stream(index=0, codec_type="video", codec_name="h264", width=1920, height=1080, pix_fmt="yuv420p",
                    r_frame_rate="24000/1001"),
            _stream(index=1, codec_type="audio", codec_name="dts", profile="DTS-HD MA", channels=6,
                    channel_layout="5.1(side)", tags={"language": "eng"}),
            _stream(index=2, codec_type="subtitle", codec_name="subrip", tags={"language": "ita"}),
        ],
    }
    info = probe.summarize(data)
    assert info["audio"][0]["label"] == "DTS-HD MA 5.1"
    assert info["video"]["hdr"] == []
    assert info["badges"] == ["1080p", "DTS-HD MA"]
    assert info["subs"][0]["format"] == "SRT"


def test_flac_mono_and_lpcm():
    data = {"format": {}, "streams": [
        _stream(index=0, codec_type="video", codec_name="h264", width=1920, height=1040, pix_fmt="yuv420p"),
        _stream(index=1, codec_type="audio", codec_name="flac", channels=1, channel_layout="mono"),
        _stream(index=2, codec_type="audio", codec_name="pcm_s24le", channels=2),
    ]}
    info = probe.summarize(data)
    assert [a["label"] for a in info["audio"]] == ["FLAC 1.0", "LPCM 2.0"]
    assert info["badges"] == ["1080p", "Lossless"]


def test_attached_cover_art_is_not_the_video():
    data = {"format": {}, "streams": [
        _stream(index=0, codec_type="video", codec_name="mjpeg", width=600, height=900,
                disposition={"attached_pic": 1}),
        _stream(index=1, codec_type="video", codec_name="hevc", width=3840, height=2160, pix_fmt="yuv420p10le",
                color_transfer="smpte2084"),
    ]}
    info = probe.summarize(data)
    assert info["video"]["codec"] == "hevc"
    assert info["badges"][:2] == ["4K", "HDR10"]


# ---------------------------------------------------------------- Matroska headers (ffprobe fallback)
def _el(eid: int, payload: bytes) -> bytes:
    """One EBML element: its id bytes, an 8-byte size, the payload."""
    return eid.to_bytes((eid.bit_length() + 7) // 8, "big") + (0x01 << 56 | len(payload)).to_bytes(8, "big") + payload


def _mkv(tmp_path, unknown_segment=False):
    import struct
    info = _el(0x1549A966, _el(0x2AD7B1, (1_000_000).to_bytes(3, "big")) + _el(0x4489, struct.pack(">d", 937040.0))
               + _el(0x7BA9, b"15. Scale"))
    video = _el(0xAE, _el(0xD7, b"\x01") + _el(0x83, b"\x01") + _el(0x86, b"V_MPEGH/ISO/HEVC")
                + _el(0x23E383, (40_000_000).to_bytes(4, "big"))
                + _el(0xE0, _el(0xB0, (1280).to_bytes(2, "big")) + _el(0xBA, (740).to_bytes(2, "big"))
                      + _el(0x55B0, _el(0x55B2, b"\x0a") + _el(0x55BA, b"\x10"))))
    audio = _el(0xAE, _el(0xD7, b"\x02") + _el(0x83, b"\x02") + _el(0x86, b"A_AC3") + _el(0x22B59C, b"ita")
                + _el(0xE1, _el(0x9F, b"\x06")))
    sub = _el(0xAE, _el(0xD7, b"\x03") + _el(0x83, b"\x11") + _el(0x86, b"S_VOBSUB") + _el(0x22B59C, b"und")
              + _el(0x22B59D, b"it-IT") + _el(0x55AA, b"\x01") + _el(0x536E, b"Forced"))
    body = info + _el(0x1654AE6B, sub + video + audio) + _el(0x1F43B675, b"\x00" * 64)
    segment = (bytes.fromhex("18538067") + bytes.fromhex("01FFFFFFFFFFFFFF") + body) if unknown_segment \
        else _el(0x18538067, body)
    f = tmp_path / "x.mkv"
    f.write_bytes(_el(0x1A45DFA3, _el(0x4282, b"matroska")) + segment)
    return f


@pytest.mark.parametrize("unknown_segment", [False, True])
def test_matroska_headers_read_like_ffprobe(tmp_path, unknown_segment):
    info = probe.summarize(probe.read_matroska(_mkv(tmp_path, unknown_segment)))
    assert info["duration_ms"] == 937040
    assert info["video"]["codec"] == "hevc" and (info["video"]["width"], info["video"]["height"]) == (1280, 740)
    assert info["video"]["fps"] == 25.0 and info["video"]["bit_depth"] == 10 and info["video"]["hdr"] == ["HDR10"]
    assert [(a["label"], a["lang"]) for a in info["audio"]] == [("Dolby Digital 5.1", "ita")]
    assert [(s["format"], s["lang"], s["forced"]) for s in info["subs"]] == [("VobSub", "ita", True)]


def test_ffprobe_failure_falls_back_to_matroska_headers(tmp_path, monkeypatch):
    import subprocess

    def fail(*a, **kw):
        raise subprocess.CalledProcessError(1, "ffprobe", stderr=b"Could not open codec for input stream 2\n")
    monkeypatch.setattr(probe.subprocess, "run", fail)
    assert probe.summarize(probe.run_ffprobe(_mkv(tmp_path)))["duration_ms"] == 937040
    junk = tmp_path / "junk.mkv"
    junk.write_bytes(b"not a matroska file at all")
    with pytest.raises(subprocess.CalledProcessError):
        probe.run_ffprobe(junk)
