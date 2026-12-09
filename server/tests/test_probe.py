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
