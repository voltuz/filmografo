"""Read stream information with ffprobe. Analysis only: nothing here decodes or encodes media."""
from __future__ import annotations

import json
import logging
import struct
import subprocess
from fractions import Fraction
from pathlib import Path

from .config import settings

log = logging.getLogger("filmografo.probe")


def run_ffprobe(path: Path) -> dict:
    try:
        out = subprocess.run(
            [settings.ffprobe, "-v", "error", "-print_format", "json",
             "-show_format", "-show_streams", "-show_chapters", str(path)],
            capture_output=True, check=True, timeout=120,
        )
    except subprocess.CalledProcessError as e:
        # ffprobe 7.1 gives up on a whole file when it can't open one stream's decoder (DVD subtitles with
        # "size: 0x0", common in DVD rips). The Matroska headers still say what the file holds.
        data = read_matroska(path) if path.suffix.lower() in (".mkv", ".mka", ".webm") else None
        if data is None:
            raise
        err = (e.stderr or b"").decode(errors="replace").strip().splitlines()
        log.warning("ffprobe failed on %s (%s): read its Matroska headers instead", path.name, err[-1] if err else e)
        return data
    data = json.loads(out.stdout)
    video = next((s for s in data.get("streams", []) if s.get("codec_type") == "video"
                  and not s.get("disposition", {}).get("attached_pic")), None)
    # HDR10+ lives in per-frame side data, so peek at the first frames of PQ video.
    if video and video.get("color_transfer") == "smpte2084":
        frames = subprocess.run(
            [settings.ffprobe, "-v", "error", "-print_format", "json", "-select_streams", "v:0",
             "-read_intervals", "%+#4", "-show_frames", "-show_entries", "frame=side_data_list", str(path)],
            capture_output=True, timeout=120,
        )
        try:
            data["frames"] = json.loads(frames.stdout or b"{}").get("frames", [])
        except json.JSONDecodeError:
            data["frames"] = []
    return data


def _lang(tags: dict) -> str | None:
    lang = (tags or {}).get("language")
    if not lang or lang in {"und", "zxx", "mis"}:
        return None
    return {"it": "ita", "en": "eng", "fra": "fre", "deu": "ger"}.get(lang, lang)


def _fps(s: dict) -> float | None:
    for key in ("r_frame_rate", "avg_frame_rate"):
        try:
            f = Fraction(s.get(key, "0/0"))
        except (ValueError, ZeroDivisionError):
            continue
        if 0 < f < 400:
            return round(float(f), 3)
    return None


def _channels_label(ch: int | None, layout: str | None) -> str:
    if not ch:
        return ""
    if ch == 1:
        return "1.0"
    if ch == 2:
        return "2.0"
    lfe = 1 if (layout and ("lfe" in layout.lower() or "." in layout)) or ch in (6, 8) else 0
    return f"{ch - lfe}.{lfe}"


AUDIO_NAMES = {
    "truehd": "TrueHD", "eac3": "DD+", "ac3": "Dolby Digital", "dts": "DTS", "flac": "FLAC",
    "aac": "AAC", "opus": "Opus", "mp3": "MP3", "mp2": "MP2", "vorbis": "Vorbis", "alac": "ALAC",
}


def _audio_label(s: dict) -> tuple[str, bool, str | None]:
    """(label, atmos, dts_flavour)."""
    codec = s.get("codec_name", "")
    profile = s.get("profile") or ""
    atmos = "atmos" in profile.lower() or "atmos" in (s.get("tags", {}).get("title", "").lower())
    dts = None
    if codec == "dts":
        p = profile.upper()
        if "DTS:X" in p or "DTS-X" in p:
            dts = "DTS:X"
        elif "MA" in p:
            dts = "DTS-HD MA"
        elif "HRA" in p or "HD HRA" in p:
            dts = "DTS-HD HRA"
        elif "ES" in p:
            dts = "DTS-ES"
        else:
            dts = "DTS"
        name = dts
    elif codec.startswith("pcm_"):
        name = "LPCM"
    else:
        name = AUDIO_NAMES.get(codec, codec.upper())
    if atmos and codec in ("truehd", "eac3"):
        name += " Atmos"
    label = f"{name} {_channels_label(s.get('channels'), s.get('channel_layout'))}".strip()
    return label, atmos, dts


SUB_NAMES = {
    "hdmv_pgs_subtitle": "PGS", "subrip": "SRT", "ass": "ASS", "ssa": "SSA", "dvd_subtitle": "VobSub",
    "mov_text": "TX3G", "webvtt": "WebVTT", "dvb_subtitle": "DVB",
}


def summarize(data: dict) -> dict:
    """Condense ffprobe JSON into what the client and UI need."""
    fmt = data.get("format", {})
    streams = data.get("streams", [])
    info: dict = {
        "container": fmt.get("format_name"),
        "duration_ms": int(float(fmt.get("duration") or 0) * 1000),
        "bitrate": int(fmt.get("bit_rate") or 0) or None,
        "video": None,
        "audio": [],
        "subs": [],
        "chapters": [],
        "badges": [],
    }

    vstreams = [s for s in streams if s.get("codec_type") == "video" and not s.get("disposition", {}).get("attached_pic")]
    if vstreams:
        v = vstreams[0]
        side = v.get("side_data_list", []) or []
        dovi = next((d for d in side if "DOVI" in d.get("side_data_type", "")), None)
        hdr: list[str] = []
        dv = None
        if dovi:
            dv = {
                "profile": dovi.get("dv_profile"),
                "level": dovi.get("dv_level"),
                "el": bool(dovi.get("el_present_flag")),
                "bl_compat": dovi.get("dv_bl_signal_compatibility_id"),
            }
            hdr.append("DV")
        transfer = v.get("color_transfer")
        frames = data.get("frames", [])
        if any("2094-40" in d.get("side_data_type", "") or "HDR10+" in d.get("side_data_type", "")
               for f in frames for d in f.get("side_data_list", []) or []):
            hdr.append("HDR10+")
        elif transfer == "smpte2084":
            hdr.append("HDR10")
        elif transfer == "arib-std-b67":
            hdr.append("HLG")
        pix = v.get("pix_fmt") or ""
        bit_depth = int(v.get("bits_per_raw_sample") or 0) or (10 if "10" in pix else 12 if "12" in pix else 8)
        info["video"] = {
            "codec": v.get("codec_name"),
            "profile": v.get("profile"),
            "width": v.get("width"),
            "height": v.get("height"),
            "bit_depth": bit_depth,
            "fps": _fps(v),
            "hdr": hdr,
            "dv": dv,
        }

    for s in streams:
        kind = s.get("codec_type")
        tags = s.get("tags", {}) or {}
        disp = s.get("disposition", {}) or {}
        if kind == "audio":
            label, atmos, dts = _audio_label(s)
            info["audio"].append({
                "index": s.get("index"),
                "codec": s.get("codec_name"),
                "profile": s.get("profile"),
                "channels": s.get("channels"),
                "lang": _lang(tags),
                "title": tags.get("title"),
                "label": label,
                "atmos": atmos,
                "dts": dts,
                "default": bool(disp.get("default")),
                "commentary": bool(disp.get("comment")) or "comment" in (tags.get("title") or "").lower(),
            })
        elif kind == "subtitle":
            title = (tags.get("title") or "")
            info["subs"].append({
                "index": s.get("index"),
                "codec": s.get("codec_name"),
                "format": SUB_NAMES.get(s.get("codec_name", ""), (s.get("codec_name") or "").upper()),
                "lang": _lang(tags),
                "title": title or None,
                "default": bool(disp.get("default")),
                "forced": bool(disp.get("forced")) or "forced" in title.lower(),
                "sdh": bool(disp.get("hearing_impaired")) or "sdh" in title.lower(),
            })

    for c in data.get("chapters", []):
        info["chapters"].append({
            "start_ms": int(float(c.get("start_time", 0)) * 1000),
            "title": (c.get("tags") or {}).get("title"),
        })

    info["badges"] = badges(info)
    return info


def resolution_label(width: int | None, height: int | None) -> str | None:
    if not width or not height:
        return None
    if width >= 3200 or height >= 2000:
        return "4K"
    if width >= 1800 or height >= 1000:
        return "1080p"
    if width >= 1200 or height >= 700:
        return "720p"
    return "SD"


def badges(info: dict) -> list[str]:
    out: list[str] = []
    v = info.get("video")
    if v:
        res = resolution_label(v.get("width"), v.get("height"))
        if res:
            out.append(res)
        for h in v.get("hdr", []):
            if h == "DV" and v.get("dv") and v["dv"].get("profile"):
                out.append(f"DV P{v['dv']['profile']}")
            else:
                out.append(h)
    main = [a for a in info.get("audio", []) if not a.get("commentary")]
    if main:
        best = max(main, key=_audio_rank)
        if best.get("atmos"):
            out.append("Atmos")
        if best.get("dts") in ("DTS:X", "DTS-HD MA"):
            out.append(best["dts"])
        elif best.get("codec") == "truehd" and not best.get("atmos"):
            out.append("TrueHD")
        elif best.get("codec") in ("flac",) or (best.get("codec") or "").startswith("pcm_"):
            out.append("Lossless")
    return out


def _audio_rank(a: dict) -> tuple:
    codec = a.get("codec") or ""
    lossless = codec in ("truehd", "flac", "alac") or codec.startswith("pcm_") or a.get("dts") in ("DTS-HD MA", "DTS:X")
    return (bool(a.get("atmos")) or a.get("dts") == "DTS:X", lossless, a.get("channels") or 0)


# ---------------------------------------------------------------- Matroska headers (fallback)
_MKV_CODECS = {
    "V_MPEGH/ISO/HEVC": "hevc", "V_MPEG4/ISO/AVC": "h264", "V_MPEG2": "mpeg2video", "V_MPEG1": "mpeg1video",
    "V_AV1": "av1", "V_VP9": "vp9", "V_VP8": "vp8", "V_MS/VFW/FOURCC": "vc1",
    "A_AAC": "aac", "A_AC3": "ac3", "A_EAC3": "eac3", "A_DTS": "dts", "A_TRUEHD": "truehd", "A_FLAC": "flac", "A_OPUS": "opus",
    "A_VORBIS": "vorbis", "A_MPEG/L3": "mp3", "A_MPEG/L2": "mp2", "A_PCM/INT/LIT": "pcm_s16le",
    "S_VOBSUB": "dvd_subtitle", "S_HDMV/PGS": "hdmv_pgs_subtitle", "S_TEXT/UTF8": "subrip", "S_TEXT/ASS": "ass",
    "S_TEXT/SSA": "ssa", "S_TEXT/WEBVTT": "webvtt",
}
_SEGMENT, _INFO, _TRACKS, _CLUSTER, _TRACK = 0x18538067, 0x1549A966, 0x1654AE6B, 0x1F43B675, 0xAE


def _vint(buf: bytes, pos: int, marker: bool) -> tuple[int, int]:
    first = buf[pos]
    if first == 0:
        raise ValueError("bad EBML number")
    n = 9 - first.bit_length()
    value = first if marker else first & ((1 << (8 - n)) - 1)
    for b in buf[pos + 1:pos + n]:
        value = (value << 8) | b
    return value, n


def _elements(buf: bytes, start: int, end: int):
    """(id, data start, data end) of the EBML elements in buf[start:end]. An element of unknown size (a live
    Segment) runs to `end`, and its children are what follows."""
    pos = start
    while pos < end - 2:
        eid, n = _vint(buf, pos, True)
        size, m = _vint(buf, pos + n, False)
        pos += n + m
        if size == (1 << (7 * m)) - 1:
            yield eid, pos, end
            return
        yield eid, pos, pos + size
        pos += size


def _uint(b: bytes) -> int:
    return int.from_bytes(b, "big")


def _text(b: bytes) -> str:
    return b.rstrip(b"\0").decode("utf-8", errors="replace")


def _track(buf: bytes, start: int, end: int) -> dict | None:
    kinds = {1: "video", 2: "audio", 0x11: "subtitle"}
    t: dict = {"tags": {}, "disposition": {"default": 1, "forced": 0}}
    kind, lang, bcp47 = None, "eng", None  # Matroska's default language is English
    for eid, s, e in _elements(buf, start, end):
        b = buf[s:e]
        if eid == 0xD7:
            t["index"] = _uint(b) - 1
        elif eid == 0x83:
            kind = kinds.get(_uint(b))
        elif eid == 0x86:
            cid = _text(b)
            t["codec_name"] = next((v for k, v in _MKV_CODECS.items() if cid.startswith(k)), cid.lower())
        elif eid == 0x22B59C:
            lang = _text(b)
        elif eid == 0x22B59D:  # BCP 47 ('it', 'en-US'): used when the old 3-letter code is missing
            bcp47 = _text(b).split("-")[0]
        elif eid == 0x23E383 and _uint(b):  # DefaultDuration: nanoseconds per frame
            t["r_frame_rate"] = f"1000000000/{_uint(b)}"
        elif eid == 0x536E:
            t["tags"]["title"] = _text(b)
        elif eid == 0x88:
            t["disposition"]["default"] = _uint(b)
        elif eid == 0x55AA:
            t["disposition"]["forced"] = _uint(b)
        elif eid == 0xE0:
            for vid, vs, ve in _elements(buf, s, e):
                if vid in (0xB0, 0xBA):
                    t["width" if vid == 0xB0 else "height"] = _uint(buf[vs:ve])
                elif vid == 0x55B0:  # Colour
                    for cid, cs, ce in _elements(buf, vs, ve):
                        if cid == 0x55B2:
                            t["bits_per_raw_sample"] = _uint(buf[cs:ce])
                        elif cid == 0x55BA:
                            t["color_transfer"] = {16: "smpte2084", 18: "arib-std-b67"}.get(_uint(buf[cs:ce]))
        elif eid == 0xE1:
            for aid, a_s, a_e in _elements(buf, s, e):
                if aid == 0x9F:
                    t["channels"] = _uint(buf[a_s:a_e])
    if kind is None:
        return None
    t["codec_type"] = kind
    t["tags"]["language"] = bcp47 if bcp47 and lang in ("und", "") else lang
    return t


def read_matroska(path: Path, limit: int = 8 << 20) -> dict | None:
    """What ffprobe would say about a Matroska file, from its headers alone (duration, title, tracks):
    the same JSON shape, so summarize() handles it. None if the headers can't be read."""
    try:
        with open(path, "rb") as f:
            buf = f.read(limit)
        segment = next(((s, e) for eid, s, e in _elements(buf, 0, len(buf)) if eid == _SEGMENT), None)
        if segment is None:
            return None
        scale, duration, title, streams = 1_000_000, None, None, []
        for eid, s, e in _elements(buf, segment[0], min(segment[1], len(buf))):
            if eid == _CLUSTER:
                break  # the headers come before the first cluster
            if e > len(buf):
                continue
            if eid == _INFO:
                for cid, cs, ce in _elements(buf, s, e):
                    if cid == 0x2AD7B1:
                        scale = _uint(buf[cs:ce])
                    elif cid == 0x4489:
                        duration = struct.unpack(">f" if ce - cs == 4 else ">d", buf[cs:ce])[0]
                    elif cid == 0x7BA9:
                        title = _text(buf[cs:ce])
            elif eid == _TRACKS:
                streams = [t for cid, cs, ce in _elements(buf, s, e) if cid == _TRACK
                           for t in [_track(buf, cs, ce)] if t]
    except (OSError, ValueError, IndexError, struct.error):
        return None
    if duration is None and not streams:
        return None
    streams.sort(key=lambda t: t.get("index", 0))
    fmt = {"format_name": "matroska,webm", "tags": {"title": title} if title else {}}
    if duration is not None:
        fmt["duration"] = str(duration * scale / 1e9)
    return {"format": fmt, "streams": streams, "chapters": []}
