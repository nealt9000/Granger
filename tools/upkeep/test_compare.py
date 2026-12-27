import json

import compare


def pack(i, size=1_000_000_000, sha="a", title=None, date="2026-01-01", **more):
    return {"id": i, "title": title or i, "sizeBytes": size, "sha256": sha, "snapshotDate": date, **more}


def catalog(packs, presets=(), sets=(), **more):
    return {"generatedAt": "then", "packs": list(packs), "presets": list(presets), "bookSets": list(sets), **more}


def preset(i, *items, title=None):
    return {"id": i, "title": title or i, "items": list(items)}


def book_set(books, items):
    return {"id": "asb", "title": "ASB", "books": [pack(b, 2_000_000) for b in books], "presets": [preset("asb", *items)]}


REPORT = "Listed:\n  x: 1\n\nTime indexes left out:\n  none\n\nSearch vectors left out:\n  p1: stale\n\nReadiness tiers in en (map left out):\n  a\n"


def test_moves_sizes_titles_and_what_came_and_went():
    old = catalog([pack("a"), pack("gone")], [preset("starter", "a", "gone")])
    new = catalog([pack("a", 3_000_000_000, "b", "A again", "2026-02-01"), pack("new")], [preset("starter", "a", "new")])
    text = compare.markdown(old, new, REPORT)
    assert "`a`: 2026-01-01 → 2026-02-01, 1.00 GB → 3.00 GB (+2.00 GB)" in text
    assert "**removed** `gone`" in text and "added `new`" in text
    assert "`a` 'a' → 'A again'" in text
    assert "`starter`: 2.00 GB → 4.00 GB (+2.00 GB); loses gone; gains new" in text
    assert "| All packs together | 2.00 GB | 4.00 GB |" in text


def test_a_book_set_that_loses_books_shows_in_the_set_and_its_preset():
    old = catalog([], sets=[book_set(["b1", "b2"], ["b1", "b2"])])
    new = catalog([], sets=[book_set(["b1"], ["b1"])])
    text = compare.markdown(old, new, REPORT)
    assert "`asb`: 2 → 1 books" in text and "items 2 → 1; loses b2" in text


def test_search_vectors_left_out_come_first_and_their_absence_is_said():
    text = compare.markdown(catalog([]), catalog([]), REPORT)
    assert text.index("p1: stale") < text.index("Time indexes left out") < text.index("### Added and removed")
    assert "Readiness tiers in en (" not in text
    assert compare.change(2_000_000, 3_500_000) == "2.0 MB → 3.5 MB (+1.5 MB)"
    assert "not in the build report" in compare.markdown(catalog([]), catalog([]))


def test_nothing_changed_says_none_and_long_lists_are_cut():
    same = catalog([pack("a")])
    assert "### Packs that move\n\nnone" in compare.markdown(same, same, REPORT)
    many = catalog([pack(f"p{i}") for i in range(compare.MOST + 5)])
    assert "…and 5 more" in compare.markdown(catalog([]), many, REPORT)


def test_the_published_catalog_compares_with_itself():
    real = json.loads((compare.HERE.parents[1] / "catalog/catalog.json").read_text(encoding="utf-8"))
    text = compare.markdown(real, real)
    assert "### Presets that changed\n\nnone" in text and "en All: essential" in text
