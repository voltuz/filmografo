import pytest

from app.streaming import RangeNotSatisfiable, parse_range


@pytest.mark.parametrize("header, expected", [
    (None, None),
    ("bytes=0-", (0, 999)),
    ("bytes=100-199", (100, 199)),
    ("bytes=900-5000", (900, 999)),   # end clamped to the file
    ("bytes=-100", (900, 999)),       # suffix range
    ("bytes=0-1,5-9", None),          # multi-range: whole file
    ("items=0-1", None),
])
def test_parse_range(header, expected):
    assert parse_range(header, 1000) == expected


@pytest.mark.parametrize("header", ["bytes=1000-", "bytes=500-100", "bytes=-0"])
def test_unsatisfiable(header):
    with pytest.raises(RangeNotSatisfiable):
        parse_range(header, 1000)
