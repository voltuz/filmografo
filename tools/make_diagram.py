"""Draws the "How it works" picture for the README: docs/architecture.png.

    python tools/make_diagram.py

Same palette, fonts and mark as the app (see make_logo.py); rendered with headless Edge/Chrome.
"""
from __future__ import annotations

import tempfile
from pathlib import Path

from make_logo import ACCENT, BG, CREAM, ROOT, render, svg

MUTED, SURFACE, SURFACE_HIGH, OK = "#B3A596", "#221B16", "#2E251F", "#9DB48A"

# Line icons, 48×48, drawn in currentColor.
NAS = """<svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
<rect x="9" y="5" width="30" height="38" rx="4"/><path d="M15 13h18M15 20h18M15 27h18"/><circle cx="17" cy="36" r="1.6" fill="currentColor"/>
<circle cx="23" cy="36" r="1.6" fill="currentColor"/></svg>"""
SHIELD = """<svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
<rect x="5" y="17" width="38" height="15" rx="5"/><circle cx="35" cy="24.5" r="1.8" fill="currentColor"/>
<path d="M12 36h24"/></svg>"""
TV = """<svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
<rect x="4" y="9" width="40" height="25" rx="3"/><path d="M17 41h14M24 34v7"/></svg>"""
CLOUD = """<svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
<path d="M14 36h21a8 8 0 0 0 1-15.9A12 12 0 0 0 13 18a9 9 0 0 0 1 18z"/></svg>"""
BROWSER = """<svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
<rect x="5" y="8" width="38" height="32" rx="4"/><path d="M5 16h38"/><circle cx="11" cy="12" r="1" fill="currentColor"/>
<circle cx="15" cy="12" r="1" fill="currentColor"/></svg>"""


def arrow(length: int, label_top: str, label_bottom: str, accent: bool = True) -> str:
    color = ACCENT if accent else MUTED
    return f"""<div class="link">
  <div class="lt">{label_top}</div>
  <svg width="{length}" height="22" viewBox="0 0 {length} 22"><path d="M2 11H{length - 12}" stroke="{color}" stroke-width="3"
    stroke-linecap="round" stroke-dasharray="{'' if accent else '2 7'}"/><path d="M{length - 16} 3l12 8-12 8" fill="none" stroke="{color}"
    stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/></svg>
  <div class="lb">{label_bottom}</div>
</div>"""


def vlink(label: str, both: bool = False) -> str:
    """Short dashed vertical connector next to the NAS card (TMDB above, the browser below)."""
    head_up = '<path d="M5 13l7-9 7 9" fill="none" stroke="#B3A596" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>' if both else ""
    return f"""<div class="vert"><svg width="24" height="54" viewBox="0 0 24 54">{head_up}
  <path d="M12 6V46" stroke="#B3A596" stroke-width="2.6" stroke-linecap="round" stroke-dasharray="2 7"/>
  <path d="M5 41l7 9 7-9" fill="none" stroke="#B3A596" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/></svg>
  <span>{label}</span></div>"""


def card(icon: str, title: str, sub: str, items: list[str], hero: bool = False) -> str:
    rows = "".join(f"<li>{i}</li>" for i in items)
    return f"""<div class="card{' hero' if hero else ''}">
  <div class="head"><div class="ico">{icon}</div><div><h2>{title}</h2><div class="sub">{sub}</div></div></div>
  <ul>{rows}</ul>
</div>"""


def html() -> str:
    fraunces = (ROOT / "client/app/src/main/res/font/fraunces.ttf").as_uri()
    nunito = (ROOT / "client/app/src/main/res/font/nunito.ttf").as_uri()
    nas = card(NAS, "Synology NAS", "Docker · FastAPI · SQLite", [
        "Scans your folders, <em>read-only</em>",
        "<b>ffprobe</b> reads codecs, HDR, Dolby Vision, Atmos, subtitles",
        "Titles, posters and cast from TMDB, in Italian",
        "Progress, lists and Up Next",
    ])
    shield = card(SHIELD, "NVIDIA Shield", "Android TV app · Compose · Media3", [
        "Hardware decoding: HEVC, AVC, <b>Dolby Vision</b> P5/P7/P8",
        "Surround audio passed through untouched",
        "TV switched to the film's frame rate",
        "Original-language audio, Italian subtitles",
    ], hero=True)
    tv = card(TV, "TV & receiver", "LG TV · AV receiver", [
        "Dolby Vision · HDR10 · SDR",
        "TrueHD Atmos · DD+ · DTS as bitstream",
        "DTS-HD MA as lossless PCM",
    ])
    return f"""<!DOCTYPE html><html><head><meta charset="utf-8"><style>
@font-face {{ font-family: Fraunces; src: url("{fraunces}"); }}
@font-face {{ font-family: Nunito; src: url("{nunito}"); }}
* {{ box-sizing: border-box; }}
html, body {{ margin: 0; width: 1600px; height: 800px; overflow: hidden; }}
body {{ background: radial-gradient(ellipse at 50% 45%, #2C1F17 0, {BG} 70%); color: {CREAM}; font: 600 19px/1.4 Nunito, sans-serif;
       padding: 40px 56px; position: relative; }}
.grid {{ display: grid; grid-template-columns: 400px minmax(0, 1fr) 410px minmax(0, 1fr) 340px; align-items: center; row-gap: 8px; }}
.cell {{ align-self: stretch; display: flex; }}
.card {{ background: {SURFACE}; border: 1.5px solid #3A2F27; border-radius: 22px; padding: 26px 28px; width: 100%; }}
.card.hero {{ border-color: {ACCENT}; box-shadow: 0 0 60px rgba(217,138,95,.18); }}
.head {{ display: flex; gap: 16px; align-items: center; margin-bottom: 16px; }}
.ico {{ width: 58px; height: 58px; border-radius: 16px; background: {SURFACE_HIGH}; color: {ACCENT}; display: grid; place-items: center; flex: none; }}
.ico svg {{ width: 36px; height: 36px; }}
h2 {{ margin: 0; font: 500 31px/1.1 Fraunces, serif; font-variation-settings: "opsz" 36; white-space: nowrap; }}
.sub {{ color: {MUTED}; font-size: 16px; font-weight: 700; margin-top: 4px; }}
ul {{ margin: 0; padding: 0; list-style: none; display: grid; gap: 9px; }}
li {{ padding-left: 22px; position: relative; color: #E7DBCC; font-weight: 600; font-size: 18px; }}
li::before {{ content: ""; position: absolute; left: 2px; top: .62em; width: 8px; height: 8px; border-radius: 50%; background: {ACCENT}; }}
b {{ color: {CREAM}; font-weight: 800; }}  em {{ font-style: normal; color: {OK}; font-weight: 800; }}
.link {{ display: grid; justify-items: center; gap: 6px; padding: 0 6px; }}
.lt {{ font-size: 17px; font-weight: 800; color: {ACCENT}; text-align: center; line-height: 1.2; white-space: nowrap; }}
.lb {{ font-size: 15px; color: {MUTED}; text-align: center; line-height: 1.25; white-space: nowrap; }}
.side {{ display: flex; align-items: center; gap: 14px; background: {SURFACE}; border: 1.5px dashed #4A3C31; border-radius: 16px;
        padding: 12px 18px; color: #E7DBCC; font-size: 17px; }}
.side .ico {{ width: 44px; height: 44px; border-radius: 12px; }} .side .ico svg {{ width: 28px; height: 28px; }}
.side small {{ display: block; color: {MUTED}; font-size: 14px; font-weight: 700; }}
.vert {{ display: flex; align-items: center; gap: 10px; color: {MUTED}; font-size: 14px; font-weight: 700; padding-left: 28px; }}
.vert svg {{ flex: none; }}
.promise {{ position: absolute; right: 56px; bottom: 40px; display: flex; align-items: center; gap: 14px; color: {MUTED};
           font-size: 18px; }}
.promise svg {{ width: 46px; height: 46px; }}
.promise b {{ color: {ACCENT}; }}
</style></head><body>
<div class="grid">
  <div class="side" style="grid-column:1;grid-row:1"><div class="ico">{CLOUD}</div>
    <div>TMDB<small>metadata and images, fetched once and cached on the NAS</small></div></div>
  <div style="grid-column:1;grid-row:2">{vlink("metadata")}</div>

  <div class="cell" style="grid-column:1;grid-row:3">{nas}</div>
  <div style="grid-column:2;grid-row:3">{arrow(130, "original file bytes", "HTTP range requests<br>never re-encoded")}</div>
  <div class="cell" style="grid-column:3;grid-row:3">{shield}</div>
  <div style="grid-column:4;grid-row:3">{arrow(100, "HDMI", "4K · HDR<br>bitstream audio")}</div>
  <div class="cell" style="grid-column:5;grid-row:3">{tv}</div>

  <div style="grid-column:1;grid-row:4">{vlink("folders, scans, settings", both=True)}</div>
  <div class="side" style="grid-column:1;grid-row:5"><div class="ico">{BROWSER}</div>
    <div>Control panel<small>any browser on the home network · <b style="color:{CREAM}">:8484</b></small></div></div>
</div>
<div class="promise">{svg(glow=False)}<span>The server has no ffmpeg: <b>nothing is ever transcoded or remuxed.</b></span></div>
</body></html>
"""


def main() -> None:
    with tempfile.TemporaryDirectory() as tmp:
        page = Path(tmp) / "architecture.html"
        page.write_text(html(), encoding="utf-8")
        ok = render(page, ROOT / "docs/architecture.png", "1600,800")
    print("docs/architecture.png written" if ok else "browser not found: nothing rendered")


if __name__ == "__main__":
    main()
