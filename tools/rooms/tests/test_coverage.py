import json
import pathlib
import sqlite3
import sys

import pytest

ROOMS = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOMS))
import coverage as cov  # noqa: E402

FACETS = {"religion": [{"id": "myths", "en": "Gods & myths", "es": "Dioses y mitos", "code": 0}]}


def index(path, articles, rooms=(), flagged=()):
    db = sqlite3.connect(path)
    db.execute("CREATE TABLE articles(path TEXT, qid INTEGER)")
    db.execute("CREATE TABLE facets(facet INTEGER, qid INTEGER)")
    db.execute("CREATE TABLE flags(qid INTEGER, kind INTEGER)")
    db.execute("CREATE TABLE meta(key TEXT, value TEXT)")
    db.executemany("INSERT INTO articles VALUES (?, ?)", ((str(q), q) for q in articles))
    db.executemany("INSERT INTO facets VALUES (0, ?)", ((q,) for q in rooms))
    db.executemany("INSERT INTO flags VALUES (?, 1)", ((q,) for q in flagged))
    db.execute("INSERT INTO meta VALUES ('facets', ?)", (json.dumps(FACETS),))
    db.commit()
    db.close()


def pack(zim, flavour, sha):
    return {"id": f"{zim}_{flavour}", "zimName": zim, "flavour": flavour,
            "sidecars": [{"kind": "gqid", "sha256": sha}] if sha else []}


def test_one_pack_per_family_without_pictures_first_and_never_mini():
    packs = [pack("wikipedia_en_history", "maxi", "a"), pack("wikipedia_en_history", "nopic", "b"),
             pack("wikipedia_en_history", "mini", "c"), pack("wikipedia_en_knots", "maxi", "d"),
             pack("wikipedia_en_small", "mini", "e"), pack("wikipedia_en_all", "nopic", None),
             {**pack("wikipedia_en_sample", "maxi", "f"), "sample": True}]
    fams, whole = cov.families({"packs": packs})
    assert fams == {"en": {"wikipedia_en_history": "b", "wikipedia_en_knots": "d"}}
    assert whole == {"en": ["wikipedia_en_all"]}


def test_a_room_counts_every_article_of_the_full_wikipedia_and_what_holds_each(tmp_path):
    index(tmp_path / "h.gqid", [1, 2, 9], rooms=[1, 2], flagged=[9])
    index(tmp_path / "t.gqid", [2, 3], rooms=[2, 3])
    indexes = {"wikipedia_en_history": cov.read_index(tmp_path / "h.gqid"),
               "wikipedia_en_top": cov.read_index(tmp_path / "t.gqid")}
    # 4 is in no pack; 9 is flagged, so it counts nowhere.
    full = [(1, {"religion.myths"}), (4, {"religion.myths"}), (9, {"religion.myths"})]
    out = cov.language_coverage(indexes, ["wikipedia_en_all"], full)
    assert out["packs"] == ["wikipedia_en_all", "wikipedia_en_history", "wikipedia_en_top"]
    assert out["general"] == ["wikipedia_en_all", "wikipedia_en_top"]
    # all alone: 4; all+history: 1; all+history+top: 2; all+top: 3.
    assert out["rooms"]["religion.myths"] == {"total": 4, "held": [[1, 1], [3, 1], [5, 1], [7, 1]]}


def test_a_pack_holding_under_one_percent_is_left_out(tmp_path):
    index(tmp_path / "s.gqid", [1])
    index(tmp_path / "b.gqid", range(2, 52), rooms=range(2, 52))
    indexes = {"wikipedia_en_a-small": cov.read_index(tmp_path / "s.gqid"),
               "wikipedia_en_big": cov.read_index(tmp_path / "b.gqid")}
    out = cov.language_coverage(indexes, [], ((q, {"religion.myths"}) for q in [1, *range(100, 200)]))
    assert out["packs"] == ["wikipedia_en_big"]
    assert out["rooms"]["religion.myths"] == {"total": 151, "held": [[1, 50]]}   # held by none: only in total


def test_an_index_that_isnt_the_catalogs_fails(tmp_path):
    index(tmp_path / "h.gqid", [1])
    with pytest.raises(SystemExit, match="wikipedia_en_history"):
        cov.find_indexes([tmp_path], {"0" * 64: "wikipedia_en_history"})


def test_the_committed_file_names_rooms_and_packs_there_are():
    data = json.loads((ROOMS / "room_coverage.json").read_text(encoding="utf-8"))
    catalog = json.loads((ROOMS.parents[1] / "catalog/catalog.json").read_text(encoding="utf-8"))
    rooms = {r for c in data["languages"].values() for r in c["rooms"]}
    also = json.loads((ROOMS / "also.json").read_text(encoding="utf-8"))
    assert data["also"] == also
    cov.check_also(also, catalog, rooms)
    for c in data["languages"].values():
        assert len(c["packs"]) <= 62   # the app reads a mask as a 64-bit number
        assert set(c["general"]) <= set(c["packs"])
        assert all(sum(n for _, n in r["held"]) <= r["total"] for r in c["rooms"].values())
