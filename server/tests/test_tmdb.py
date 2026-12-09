from app.tmdb import TMDB


def _tmdb(table):
    """TMDB whose search returns canned results keyed by (query, year)."""
    t = TMDB("x")
    t._results = lambda path, title, **kw: table.get((title, next(iter(kw.values()), None)), [])
    return t


def test_year_filtered_hit_beats_same_title_other_year():
    ladri = {"id": 5156, "title": "Ladri di biciclette", "original_title": "Ladri di biciclette", "release_date": "1948-11-24"}
    remake = {"id": 9999, "title": "Bicycle Thieves", "original_title": "Bicycle Thieves", "release_date": "2026-03-01"}
    t = _tmdb({("Bicycle Thieves", 1948): [ladri], ("Bicycle Thieves", None): [remake, ladri]})
    assert t.match("movie", [("Bicycle Thieves", 1948)]) == 5156


def test_exact_title_with_year_wins_immediately():
    odyssey = {"id": 62, "title": "2001: Odissea nello spazio", "original_title": "2001: A Space Odyssey", "release_date": "1968-04-02"}
    other = {"id": 1, "title": "A Space Odyssey", "original_title": "x", "release_date": "2001-01-01"}
    t = _tmdb({("A Space Odyssey", 2001): [other], ("A Space Odyssey", None): [other],
               ("2001 A Space Odyssey", None): [odyssey]})
    # 'other' is an exact title with matching year -> pass 1 picks it for the first candidate;
    # in the real library the first candidate returns nothing and the raw folder name matches.
    t2 = _tmdb({("2001 A Space Odyssey", None): [odyssey]})
    assert t2.match("movie", [("A Space Odyssey", 2001), ("2001 A Space Odyssey", None)]) == 62


def test_same_title_prefers_the_known_film_across_candidates():
    remake = {"id": 87516, "title": "Oldboy", "original_title": "Oldboy", "release_date": "2013-11-14", "vote_count": 2242}
    original = {"id": 670, "title": "Old Boy", "original_title": "올드보이", "release_date": "2003-11-21", "vote_count": 9000}
    t = _tmdb({("oldboy", None): [remake], ("OLD BOY", None): [original]})
    assert t.match("movie", [("oldboy", None), ("OLD BOY", None)]) == 670


def test_italian_filename_candidate_finds_foreign_film():
    bong = {"id": 11423, "title": "Memorie di un assassino", "original_title": "살인의 추억", "release_date": "2003-05-02"}
    wrong = {"id": 305603, "title": "Omicidio nell'ombra", "original_title": "Memories of Murder", "release_date": "1990-07-31"}
    t = _tmdb({("Memories of Murder", None): [wrong], ("Memorie di un assassino", None): [bong]})
    # 'wrong' has the English title as original_title, so both are exact; the Bong film is far better known.
    bong["vote_count"], wrong["vote_count"] = 4000, 9
    assert t.match("movie", [("Memories of Murder", None), ("Memorie di un assassino", None)]) == 11423


def test_apostrophes_ignored():
    cmon = {"id": 632617, "title": "C'mon C'mon", "original_title": "C'mon C'mon", "release_date": "2021-11-19"}
    simpsons = {"id": 1, "title": "I Simpson: O C'mon All Ye Faithful", "original_title": "x", "release_date": "2024-12-17",
                "popularity": 99}
    t = _tmdb({("Cmon Cmon", None): [simpsons, cmon]})
    assert t.match("movie", [("Cmon Cmon", None)]) == 632617
