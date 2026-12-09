"""Environment settings (see deploy/.env.example).

Folders, tokens, language and scan interval here only seed the control panel's settings on the first start
(see store.py); after that the panel owns them."""
from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path


def _paths(var: str, default: str) -> list[Path]:
    raw = os.environ.get(var, default)
    return [Path(p) for p in raw.split("|") if p.strip()]


@dataclass(frozen=True)
class Settings:
    data_dir: Path = field(default_factory=lambda: Path(os.environ.get("FILMOGRAFO_DATA", "/data")))
    movie_roots: list[Path] = field(default_factory=lambda: _paths("FILMOGRAFO_MOVIES", "/media/movies"))
    show_roots: list[Path] = field(default_factory=lambda: _paths("FILMOGRAFO_SHOWS", "/media/tv"))
    token: str = field(default_factory=lambda: os.environ.get("FILMOGRAFO_TOKEN", ""))
    tmdb_token: str = field(default_factory=lambda: os.environ.get("TMDB_TOKEN", ""))
    scan_interval_min: int = field(default_factory=lambda: int(os.environ.get("FILMOGRAFO_SCAN_MINUTES", "15")))
    language: str = field(default_factory=lambda: os.environ.get("FILMOGRAFO_LANGUAGE", "it-IT"))
    ffprobe: str = field(default_factory=lambda: os.environ.get("FFPROBE", "ffprobe"))
    # The folder picker in the panel can only browse inside this (the NAS volume, mounted read-only).
    browse_root: Path = field(default_factory=lambda: Path(os.environ.get("FILMOGRAFO_BROWSE", "/volume1")))
    # UDP echo for the connection test's packet-loss probe (same number as the HTTP port; 0 = any free port).
    udp_port: int = field(default_factory=lambda: int(os.environ.get("FILMOGRAFO_UDP_PORT", "8484")))

    @property
    def db_path(self) -> Path:
        return self.data_dir / "filmografo.db"

    @property
    def image_dir(self) -> Path:
        return self.data_dir / "images"

    @property
    def subs_dir(self) -> Path:
        """Downloaded and uploaded subtitles (the NAS volume itself is read-only)."""
        return self.data_dir / "subs"


settings = Settings()
