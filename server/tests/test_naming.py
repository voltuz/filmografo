from pathlib import Path

import pytest

from app import naming

ROOT = Path("/media/movies")


@pytest.mark.parametrize("name, title, year", [
    ("Ford.v.Ferrari.2019.UHD.BluRay.2160p.TrueHD.Atmos.7.1.DV.HEVC.HYBRID.REMUX-FraMeSToR.mkv", "Ford v Ferrari", 2019),
    ("Interstellar.2014.2160p.PROPER.IMAX.REMUX.DV.HDR10+.TrueHD.7.1.Atmos-jennaortegaUHD.mkv", "Interstellar", 2014),
    ("Demolition.2015.1080p.BluRay.REMUX.ENG.LATINO.RUS.DTS-HD.Master.DDP5.1.H264-BEN.THE.MEN.mkv", "Demolition", 2015),
    ("La.Dolce.Vita.1960.1080p.CRITERION.BluRay.REMUX.AVC.FLAC.1.0-TMT.mkv", "La Dolce Vita", 1960),
    ("Cape Fear 1991.mkv", "Cape Fear", 1991),
    ("Blade.Runner.2049.2017.2160p.UHD.BluRay.REMUX.mkv", "Blade Runner 2049", 2017),
    ("Its.a.Wonderful.Life.1946.2160p.UHD.Blu-ray.Remux.DV.HDR.HEVC.FLAC1.0-CiNEPHiLES.mkv", "Its a Wonderful Life", 1946),
])
def test_loose_movie_files(name, title, year):
    p = naming.parse_movie(ROOT / name)
    assert p.title.lower() == title.lower()
    assert p.year == year


def test_folder_name_used_when_file_has_no_year():
    folder = ROOT / "Apocalypse Now"
    p = naming.parse_movie(folder / "apocalypse.now.final.cut.mkv", folder)
    assert p.title.lower().startswith("apocalypse now")


def test_folder_year_wins_when_file_lacks_it():
    folder = ROOT / "Bicycle Thieves (1948) RM4K (1080p BluRay x265 HEVC 10bit AAC 2.0 Italian afm72)"
    p = naming.parse_movie(folder / "Bicycle Thieves.mkv", folder)
    assert (p.title, p.year) == ("Bicycle Thieves", 1948)


@pytest.mark.parametrize("folder, file, first", [
    ("Heat", "Heat_t00.mkv", ("Heat", None)),
    ("Cmon Cmon", "title_t00.mkv", ("Cmon Cmon", None)),
    ("La Cosa", "The Thing-SEG_MainFeature_t01.mkv", ("La Cosa", None)),
    ("Spider-Man 3 (2007)", "Spider-Man 3 Feature Disc_t00.mkv", ("Spider-Man 3", 2007)),
])
def test_makemkv_rips_use_folder(folder, file, first):
    p = naming.parse_movie(ROOT / folder / file, ROOT / folder)
    assert p.candidates[0] == first


def test_makemkv_file_title_is_a_fallback_candidate():
    p = naming.parse_movie(ROOT / "La Cosa" / "The Thing-SEG_MainFeature_t01.mkv", ROOT / "La Cosa")
    assert ("The Thing", None) in p.candidates


def test_title_starting_with_a_year():
    p = naming.parse_movie(ROOT / "2001- A Space Odyssey" / "2001- A Space Odyssey_t01.mkv", ROOT / "2001- A Space Odyssey")
    assert ("2001 A Space Odyssey", None) in p.candidates


def test_aka_titles_split():
    p = naming.parse_movie(ROOT / "Nights.of.Cabiria.aka.Le.Notti.Di.Cabiria.1957.REPACK.1080p.CRITERION.BluRay.mkv")
    assert p.candidates[:2] == [("Nights of Cabiria", 1957), ("Le Notti Di Cabiria", 1957)]


def test_editions_per_file():
    assert naming.edition_of("Apocalypse Now Final Cut_t00 - Final Cut edition") == "Final Cut"
    assert naming.edition_of("Apocalypse Now t01 - Redux editions") == "Redux"
    assert naming.edition_of("Cinema Paradiso (Director's Cut)_t00") == "Director's Cut"


def test_season_pack_in_movie_folder_is_detected():
    assert naming.looks_like_episode(Path("SpongeBob.SquarePants.S01E05.1080p.AMZN.WEB-DL.mkv"))
    assert not naming.looks_like_episode(Path("Ford.v.Ferrari.2019.UHD.BluRay.2160p.mkv"))


def test_criterion_detection():
    assert naming.parse_movie(ROOT / "Brazil 1985 Director's Cut 1080p Criterion Collection Blu-ray Remux AVC FLAC 2.0-WeebRobot.mkv").criterion
    assert naming.parse_movie(ROOT / "Journey.to.Italy.1954.Criterion.Collection.1080p.BluRay.REMUX.AVC.LPCM.1.0-HDH.mkv").criterion
    assert not naming.parse_movie(ROOT / "Cape Fear 1991.mkv").criterion


def test_edition():
    p = naming.parse_movie(ROOT / "Brazil 1985 Director's Cut 1080p Criterion Collection Blu-ray Remux AVC FLAC 2.0-WeebRobot.mkv")
    assert p.edition and "director" in p.edition.lower()


def test_episode():
    show = Path("/media/tv/The.Sopranos.S01.REPACK.BluRay.1080p.DTS-HD.MA.5.1.AVC.REMUX-FraMeSToR")
    p = naming.parse_episode(show / "The.Sopranos.S01E02.46.Long.1080p.DTS-HD.MA.5.1.AVC.REMUX-FraMeSToR.mkv", show)
    assert (p.title, p.season, p.episode) == ("The Sopranos", 1, 2)


def test_sort_title():
    assert naming.sort_title("La Dolce Vita") == "dolce vita"
    assert naming.sort_title("The Thing") == "thing"
    assert naming.sort_title("L'avventura") == "avventura"


@pytest.mark.parametrize("sub, lang, forced, sdh", [
    ("Movie.2019.it.srt", "ita", False, False),
    ("Movie.2019.ita.forced.srt", "ita", True, False),
    ("Movie.2019.English.SDH.srt", "eng", False, True),
    ("Movie.2019.srt", None, False, False),
])
def test_sidecar_info(sub, lang, forced, sdh):
    assert naming.sidecar_info(Path(sub), Path("Movie.2019.mkv")) == (lang, forced, sdh)


def test_samples_and_hidden_skipped():
    assert not naming.is_video(Path("movie-sample.mkv"))
    assert naming.is_hidden("@eaDir") and naming.is_hidden("#recycle") and naming.is_hidden(".DS_Store")


@pytest.mark.parametrize("bonus, film", [
    ("The_Machinist", "The Machinist"), ("Spider-Man 3", "Spider-Man 3 (2007)"), ("District9", "district9"),
    ("Apocalypse Now - Final Cut", "Apocalypse Now"), ("Apocalypse Now - UHD", "Apocalypse Now"),
    ("The Lighthouse", "The.Lighthouse.2019"), ("Heat", "Heat.1995.UHD.BluRay.2160p.DTS-HD.MA.5.1.HEVC.REMUX-FraMeSToR"),
    ("Investigation of a Citizen Above Suspicion", "Investigation.of.a.Citizen.Above.Suspicion"), ("1984", "1984"),
])
def test_bonus_folder_pairs_with_film_folder(bonus, film):
    assert naming.folder_key(bonus) == naming.folder_key(film) != ""


def test_bonus_folder_keys_that_must_differ():
    assert naming.folder_key("2001 - Odissea nello Spazio") == "2001 odissea nello spazio"  # a leading year stays
    assert naming.folder_key("Spider-Man 2 (2004)") != naming.folder_key("Spider-Man (2002)")
    assert naming.folder_key("1. The Fellowship Of The Ring") == "the fellowship of the ring"
    assert naming.folder_key("Disc 2") == ""


@pytest.mark.parametrize("stem, shared, discs, title", [
    ("title_t01", set(), [None, "1984"], None),
    ("Heat - Disc 2_t04", {"heat disc 2"}, ["Heat - Disc 2", "Heat"], None),
    ("C2_t04", set(), [None, "War Photographer"], None),
    ("Apocalypse Now - Final Cut_t01", set(), [None, "Apocalypse Now - Final Cut"], None),
    ("2001- A Space Odyssey_t00", set(), ["2001- A Space Odyssey", "2001 - Odissea nello Spazio"], None),
    ("4. Designing Middle-Earth", set(), ["4. Designing Middle-Earth", "1. The Fellowship Of The Ring"],
     "Designing Middle-Earth"),
    ("10. The Road Goes Ever On...", set(), [], "The Road Goes Ever On..."),
    ("8. Bonus (Making Of) Clip", set(), [], "Bonus (Making Of) Clip"),
    ("The Thing-SF_Making_t02", set(), ["The Thing", "La Cosa"], "Making"),
    ("The Thing-SEG Post_warning_1_t00", set(), ["The Thing", "La Cosa"], "Post warning 1"),
])
def test_extra_title_from_file_name(stem, shared, discs, title):
    assert naming.extra_title(stem, shared, discs) == title


def test_natural_order():
    names = ["10. b", "2. a", "title_t10", "title_t02"]
    assert sorted(names, key=naming.natural_key) == ["2. a", "10. b", "title_t02", "title_t10"]
