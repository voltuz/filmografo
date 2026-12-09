"""Read stream information with ffprobe. Analysis only: nothing here decodes or encodes media."""
from __future__ import annotations

import json
import subprocess
from fractions import Fraction
from pathlib import Path

from .config import settings


def run_ffprobe(path: Path) -> dict:
    out = subprocess.run(
        [settings.ffprobe, "-v", "error", "-print_format", "json",
         "-show_format", "-show_streams", "-show_chapters", str(path)],
        capture_output=True, check=True, timeout=120,
    )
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
