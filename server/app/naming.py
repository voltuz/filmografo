"""Turn scene-style file and folder names into (title, year, season, episode)."""
from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

from guessit import guessit

VIDEO_EXTS = {".mkv", ".mp4", ".m4v", ".avi", ".mov", ".ts", ".m2ts", ".webm", ".mpg", ".mpeg"}
SUB_EXTS = {".srt", ".ass", ".ssa", ".vtt", ".sup"}
EXTRA_DIRS = {
    "extras", "extra", "featurettes", "featurette", "bonus", "behind the scenes", "deleted scenes",
    "interviews", "scenes", "shorts", "trailers", "sample", "samples", "other", "specials-extras",
}
_CRITERION = re.compile(r"(?i)(?:^|[\W_])(criterion|cc)(?:[\W_]|$)")


@dataclass
class Parsed:
    title: str
    year: int | None = None
    season: int | None = None
    episode: int | None = None
    edition: str | None = None
    criterion: bool = False
    candidates: list[tuple[str, int | None]] = field(default_factory=list)


def is_video(path: Path) -> bool:
    return path.suffix.lower() in VIDEO_EXTS and "sample" not in path.stem.lower()


def is_hidden(name: str) -> bool:
    return name.startswith((".", "@", "#")) or name in {"lost+found"}


def _clean_title(value) -> str:
    if isinstance(value, list):
        value = " ".join(str(v) for v in value)
    return re.sub(r"\s+", " ", str(value)).strip(" -._")


def _first(value):
    if isinstance(value, list):
        return value[0] if value else None
    return value


def _edition(value) -> str | None:
    if not value:
        return None
    if isinstance(value, list):
        value = ", ".join(str(v) for v in value)
    return str(value)


_YEAR_SPLIT = re.compile(r"[.\s_(\[\-]+((?:19|20)\d{2})(?=[.\s_)\]\-]|$)")
# MakeMKV output names: "Heat_t00", "title_t00", "The Thing-SEG_MainFeature_t01", "Spider-Man 3 Feature Disc_t00"
_MAKEMKV = re.compile(r"(?i)([\s_-]*(seg_)?main\s*feature|[\s_-]*feature disc|[\s_-]+t\d{2}\b.*$|_t\d{2}.*$)")
_EDITION_BODY = (r"\b(theatrical|extended|director'?s[\s.]cut|final[\s.]cut|redux|ultimate|uncut|unrated|"
                 r"remastered|imax|repack|proper|criterion|editions?)\b")
_EDITION_WORDS = re.compile(_EDITION_BODY, re.I)
_TRAILING_EDITION = re.compile(r"(\s+" + _EDITION_BODY + r")+$", re.I)
EDITIONS = [
    ("Final Cut", r"final[\s._]cut"), ("Redux", r"redux"), ("Director's Cut", r"director'?s[\s._]cut"),
    ("Extended", r"extended"), ("Theatrical", r"theatrical"), ("Ultimate", r"ultimate"), ("Uncut", r"uncut"),
    ("Unrated", r"unrated"), ("IMAX", r"imax"), ("Remastered", r"remaster"),
]


def _title_before_year(name: str, guessed: str, year) -> str:
    """Scene names are 'Title.Year.Tags'. guessit sometimes eats a title word it mistakes
    for a tag ('La.Dolce.Vita.1960' -> 'La Dolce', 'F1.The.Movie' -> 'The Movie');
    the text before the year is safer."""
    if not year:
        return guessed
    m = _YEAR_SPLIT.search(name)
    if not m or m.group(1) != str(year):
        return guessed
    prefix = _clean_title(re.sub(r"[._]+", " ", name[:m.start()]))
    prefix = _clean_title(_TRAILING_EDITION.sub("", prefix))
    if len(prefix) > len(guessed) and guessed.lower() in prefix.lower():
        return prefix
    return guessed


def edition_of(name: str) -> str | None:
    found = [label for label, rx in EDITIONS if re.search(rf"(?i)\b{rx}", name)]
    return ", ".join(found) or None


def _strip_makemkv(stem: str) -> str:
    s = _MAKEMKV.sub("", stem)
    return "" if s.strip().lower() in ("title", "") else s


def _raw(name: str) -> str:
    """A folder name taken literally: '2001- A Space Odyssey' -> '2001 A Space Odyssey'."""
    return _clean_title(re.sub(r"[._\-:]+", " ", _EDITION_WORDS.sub("", name)))


def _guess(name: str) -> tuple[str, int | None]:
    g = guessit(name, {"type": "movie"})
    year = _first(g.get("year"))
    title = _title_before_year(Path(name).stem if "." in name[-5:] else name,
                               _clean_title(g.get("title", name)), year)
    return title, year


def parse_movie(file: Path, folder: Path | None = None) -> Parsed:
    """Parse a movie. `folder` is the top-level folder under the library root, if any.

    Produces several (title, year) candidates, best first; the TMDB matcher tries them in
    order. Scene file names with a year are trusted most; for MakeMKV rips ("Heat_t00.mkv")
    the hand-named folder is better.
    """
    stem = _strip_makemkv(file.stem)
    cands: list[tuple[str, int | None]] = []
    file_title, file_year = _guess(stem + file.suffix) if stem else ("", None)
    if file_year:
        cands.append((file_title, file_year))
    if folder is not None:
        f_title, f_year = _guess(folder.name)
        if f_year:
            cands.append((f_title, f_year))
        cands.append((_raw(folder.name), f_year if f_year and str(f_year) not in folder.name[:4] else None))
        if not f_year:
            cands.append((f_title, None))
    if file_title:
        cands.append((file_title, file_year))
        cands.append((_raw(stem), None))
    expanded: list[tuple[str, int | None]] = []
    for t, y in cands:
        parts = re.split(r"(?i)\s+a\.?k\.?a\.?\s+", t) if t else []
        for p in parts:
            p = _clean_title(p)
            if p and (p, y) not in expanded:
                expanded.append((p, y))
    if not expanded:
        expanded = [(_raw(file.stem) or file.stem, None)]
    names = file.name + (" " + folder.name if folder is not None else "")
    title, year = expanded[0]
    return Parsed(
        title=title,
        year=year or next((y for _, y in expanded if y), None),
        edition=edition_of(file.stem) or (edition_of(folder.name) if folder is not None else None),
        criterion=bool(_CRITERION.search(names)),
        candidates=expanded,
    )


_EPISODE_RX = re.compile(r"(?i)(?:^|[\W_])s\d{1,2}[\W_]?e\d{1,3}(?:[\W_]|$)")


def looks_like_episode(path: Path) -> bool:
    return bool(_EPISODE_RX.search(path.name))


def parse_episode(file: Path, show_folder: Path | None = None) -> Parsed | None:
    g = guessit(file.name, {"type": "episode"})
    season, episode = _first(g.get("season")), _first(g.get("episode"))
    if episode is None:
        return None
    if season is None:
        season = 1
    title = g.get("title")
    if not title and show_folder is not None:
        title = guessit(show_folder.name, {"type": "episode"}).get("title", show_folder.name)
    if not title:
        return None
    return Parsed(title=_clean_title(title), year=_first(g.get("year")), season=int(season), episode=int(episode))


# ---------------------------------------------------------------- bonus content
_SORT_PREFIX = re.compile(r"^\s*\d{1,3}\s*[.)]\s+")  # "4. Designing Middle-Earth", "1. The Two Towers"
_MKV_TITLE = re.compile(r"(?i)[\s_-]*t\d{2,3}$")  # MakeMKV's "_t04" at the end of every ripped title
_DISC_WORDS = re.compile(r"(?i)\b(uhd|4k|hdr|blu[\s-]?ray|bd\d?|dvd|disc\s*\d*|disco\s*\d*|extras?|bonus)\b")
_AUTHORING = re.compile(r"^(?:SF|SEG|TMPL)[\s_-]+")  # disc authoring prefixes: 'SF Making' -> 'Making'
_TRAILING_YEAR = re.compile(r"(?<=\S)\s+(?:19|20)\d{2}\b.*$")


def strip_number(name: str) -> str:
    """'4. Designing Middle-Earth' -> 'Designing Middle-Earth' (a sort prefix, not part of the name)."""
    return _SORT_PREFIX.sub("", name)


def folder_key(name: str) -> str:
    """Comparison form of a folder name, for pairing a bonus folder with a film folder:
    'The_Machinist' == 'The Machinist', 'Spider-Man 3' == 'Spider-Man 3 (2007)',
    'Apocalypse Now - Final Cut' == 'Apocalypse Now - UHD' == 'Apocalypse Now', 'The.Lighthouse.2019' == 'The Lighthouse'."""
    s = re.sub(r"[._]+", " ", strip_number(name))
    s = _DISC_WORDS.sub(" ", _EDITION_WORDS.sub(" ", s))
    return _TRAILING_YEAR.sub("", normalize(s)).strip()


def extra_base(stem: str) -> str:
    """A bonus file name without its sort number and MakeMKV suffix: '8. StoryBoard' -> 'StoryBoard',
    'The Thing-SF_Making_t02' -> 'The Thing-SF Making', 'title_t01' -> 'title'."""
    s = _MKV_TITLE.sub("", strip_number(stem))
    return re.sub(r"\s+", " ", s.replace("_", " ")).strip(" -")


def extra_title(stem: str, shared: set[str], disc_names: list[str | None]) -> str | None:
    """The title a bonus file's name gives, or None when the name says nothing.

    `shared`: normalized bases used by two or more files of the same folder (a disc name like 'Heat - Disc 2').
    `disc_names`: the MKV title tag and the folder names, which MakeMKV copies into every file name."""
    base = extra_base(stem)
    key = normalize(base)
    discs = [normalize(d) for d in disc_names if d]
    if not key or key == "title" or key in shared or key in discs:
        return None
    for d in sorted(discs, key=len, reverse=True):  # 'The Thing-SF Making' with the disc 'The Thing' -> 'SF Making'
        if d and key.startswith(d + " "):
            n = _prefix_len(base, d)
            if n:
                base = base[n:].lstrip(" -:.")
            break
    base = _AUTHORING.sub("", base)
    if not re.search(r"[^\W\d_]{3,}", base):  # 'C2', 'T01': no real word in it
        return None
    return base


def _prefix_len(text: str, norm_prefix: str) -> int:
    """How many characters of `text` make up `norm_prefix` once normalized."""
    for i in range(len(text) + 1):
        if normalize(text[:i]) == norm_prefix and (i == len(text) or not text[i].isalnum()):
            return i
    return 0


def natural_key(text: str) -> list:
    """'2. x' before '10. x', 'title_t02' before 'title_t10'."""
    return [int(p) if p.isdigit() else p.lower() for p in re.split(r"(\d+)", text)]


_ARTICLES = ("the ", "a ", "an ", "il ", "lo ", "la ", "i ", "gli ", "le ", "l'", "un ", "una ", "uno ")


def sort_title(title: str) -> str:
    t = unicodedata.normalize("NFKD", title.replace("’", "'")).encode("ascii", "ignore").decode().lower().strip()
    for art in _ARTICLES:
        if t.startswith(art) and len(t) > len(art):
            t = t[len(art):]
            break
    return normalize(t)


def normalize(title: str) -> str:
    """Comparison form: ASCII, lowercase, no punctuation; apostrophes vanish (C'mon == Cmon)."""
    t = unicodedata.normalize("NFKD", title).encode("ascii", "ignore").decode()
    t = re.sub(r"['`]", "", t.lower())
    t = re.sub(r"[^\w ]+", " ", t)
    return re.sub(r"\s+", " ", t).strip()


_LANG_ALIASES = {
    "it": "ita", "ita": "ita", "italian": "ita", "italiano": "ita",
    "en": "eng", "eng": "eng", "english": "eng", "inglese": "eng",
    "fr": "fre", "fre": "fre", "fra": "fre", "french": "fre",
    "de": "ger", "ger": "ger", "deu": "ger", "german": "ger",
    "es": "spa", "spa": "spa", "esp": "spa", "spanish": "spa",
    "ja": "jpn", "jpn": "jpn", "japanese": "jpn",
}


def sidecar_info(sub: Path, video: Path) -> tuple[str | None, bool, bool]:
    """Language, forced, SDH from a subtitle name like 'Movie.it.forced.srt'."""
    rest = sub.stem[len(video.stem):] if sub.stem.startswith(video.stem) else sub.stem
    tokens = [t for t in re.split(r"[.\s_\-\[\]()]+", rest.lower()) if t]
    lang = next((_LANG_ALIASES[t] for t in tokens if t in _LANG_ALIASES), None)
    return lang, "forced" in tokens, bool({"sdh", "cc", "hi"} & set(tokens))
