"""Tests for the book manifest builder and check (Plan KB2). Fixtures: tools/test-zim/make_bookpacks_zim.py."""
import copy
import json
import pathlib
import sqlite3
import sys

import pytest

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent / "sidecar"))
import build  # noqa: E402
import check  # noqa: E402
import meta  # noqa: E402

ZIMIT = str(HERE / "testdata" / "zimit-books.zim")
KOLIBRI = str(HERE / "testdata" / "kolibri-books.zim")
ZIMIT_CFG = {"extractor": "zimit-index", "title": "Example Library", "noun": "books", "shelf": "manuals",
             "groupBy": "page", "groupPattern": "^Library-(?P<g>.+)$", "yearSuffix": True, "minBytes": 1500,
             "site": "Example Press"}
KOLIBRI_CFG = {"extractor": "kolibri", "title": "Example Storybooks", "noun": "books", "shelf": "children"}


@pytest.fixture(scope="module")
def zimit():
    return build.build("example.org_en_all", ZIMIT, ZIMIT_CFG)


@pytest.fixture(scope="module")
def kolibri():
    return build.build("storybooks_mul_all", KOLIBRI, KOLIBRI_CFG)


def by_key(m):
    return {i["key"]: i for i in m["items"]}


# ---------- zimit-index ----------

def test_titles_come_from_the_best_source_the_pages_give(zimit):
    titles = {k.removeprefix("www.example.org/"): (i["title"], i["titleSource"]) for k, i in by_key(zimit).items()}
    assert titles == {
        "library/a_treatise_on_hedges_1856.pdf": ("A Treatise On Hedges (1856)", "block"),   # the table row, tidied
        "library/bee_keeping_for_all_1902.pdf": ("Bee Keeping For All (1902)", "block"),
        "files/field-radio.pdf": ("Field Radio Basics", "page"),        # one hop back from its download page
        "manuals/files/water-pt1.pdf": ("Water Purification (Part 1 of 2)", "pdf"),  # brackets inside a PDF string
        "manuals/files/water-pt2.pdf": ("Water Purification (Part 2 of 2)", "pdf"),
        "manuals/files/knots.pdf": ("Knots: A Visual Guide", "heading"),  # a generic "Download PDF" under a heading
        "unlinked/sea-survival.pdf": ("Sea Survival Handbook", "pdf"),   # linked from nowhere: its own Info title
    }


def test_a_small_file_is_left_out_by_its_exact_size(zimit):
    assert "www.example.org/manuals/files/leaflet.pdf" not in by_key(zimit)
    assert zimit["stats"]["docsInPack"] == 8


def test_volatile_query_parameters_leave_the_key_but_not_the_path(zimit):
    item = by_key(zimit)["www.example.org/files/field-radio.pdf"]
    assert item["path"] == "www.example.org/files/field-radio.pdf?tmstv=1786&nonce=ab12"


def test_parts_with_no_whole_file_share_a_work(zimit):
    items = by_key(zimit)
    one, two = items["www.example.org/manuals/files/water-pt1.pdf"], items["www.example.org/manuals/files/water-pt2.pdf"]
    assert one["work"] == two["work"] == {"key": "www.example.org/manuals/files/water", "title": "Water Purification"}
    assert (one["order"], two["order"]) == (1, 2)


def test_groups_come_from_the_page_title_only_where_the_pattern_matches(zimit):
    groups = {k.rsplit("/", 1)[-1]: i["group"] for k, i in by_key(zimit).items()}
    assert groups["a_treatise_on_hedges_1856.pdf"] == "Farming and Gardens"
    assert groups["field-radio.pdf"] == "" and groups["knots.pdf"] == ""


def test_a_moved_file_keeps_its_key(zimit):
    previous = copy.deepcopy(zimit)
    moved = by_key(previous)["www.example.org/manuals/files/knots.pdf"]
    moved["key"] = "www.example.org/old/knots.pdf"
    again = build.build("example.org_en_all", ZIMIT, ZIMIT_CFG, previous)
    assert "www.example.org/old/knots.pdf" in by_key(again)
    assert again["stats"]["keysKept"] == 1


# ---------- kolibri ----------

def test_kolibri_items_carry_language_level_author_and_licence(kolibri):
    items = by_key(kolibri)
    goat = items["a1111111111111111111111111111111"]
    assert goat | {} == goat and goat["path"] == "e1.epub" and goat["format"] == "epub"
    assert (goat["title"], goat["language"], goat["group"], goat["author"]) == \
        ("The Hungry Goat", "en", "Level 1", "Ann Writer")
    assert goat["licence"] == "CC BY by Example Storybooks"
    assert goat["description"] == "A goat eats everything."
    assert items["b2222222222222222222222222222222"]["language"] == "sw"
    assert len(items) == 2


# ---------- the sidecar file ----------

def test_the_sidecar_keeps_the_meta_contract_and_reads_back(zimit, tmp_path):
    out = tmp_path / "example.org_en_all_2026-10.gbooks"
    build.write_gbooks(zimit, out, "example.org_en_all_2026-10.zim", meta.sha256(ZIMIT))
    assert meta.check(out, ZIMIT) == []
    back = build.read_gbooks(out)
    assert back["meta"]["kind"] == "gbooks" and back["meta"]["schemaVersion"] == "1"
    assert back["collection"]["title"] == "Example Library" and back["collection"]["shelf"] == "manuals"
    strip = lambda i: {k: i[k] for k in ("key", "path", "title", "group", "bytes", "format")}  # noqa: E731
    assert [strip(i) for i in back["items"]] == [strip(i) for i in zimit["items"]]
    water = by_key(back)["www.example.org/manuals/files/water-pt2.pdf"]
    assert water["work"]["title"] == "Water Purification" and water["order"] == 2
    db = sqlite3.connect(out)
    assert [r[0] for r in db.execute("SELECT name FROM groups ORDER BY ord")] == ["Farming and Gardens"]


# ---------- check ----------

def write(tmp_path, manifest, name="x.gbooks"):
    out = tmp_path / name
    build.write_gbooks(manifest, out, "example.org_en_all_2026-10.zim", meta.sha256(ZIMIT))
    return str(out)


def test_check_passes_a_good_manifest_against_its_source(zimit, tmp_path):
    assert check.main([write(tmp_path, zimit), "--source", ZIMIT]) == 0


def test_check_fails_an_empty_title_and_a_path_the_source_lacks(zimit, tmp_path):
    bad = copy.deepcopy(zimit)
    bad["items"][0]["title"] = " "
    bad["items"][1]["path"] = "www.example.org/nowhere.pdf"
    probs = check.problems_of(bad, ZIMIT)
    assert any("empty title" in p for p in probs) and any("nowhere.pdf" in p for p in probs)
    assert check.main([write(tmp_path, bad), "--source", ZIMIT]) == 1


def test_check_reports_drift_when_books_are_lost(zimit, tmp_path):
    previous = copy.deepcopy(zimit)
    previous["items"].append(dict(previous["items"][0], key="www.example.org/gone.pdf", title="Gone Book"))
    assert "1 books lost (keys gone): 'Gone Book'" in check.drift_of(zimit, previous)
    assert check.main([write(tmp_path, zimit), "--previous", write(tmp_path, previous, "p.gbooks")]) == 2


def test_check_reports_drift_when_titles_fall_back_to_file_names(zimit):
    worse = copy.deepcopy(zimit)
    for i in worse["items"]:
        i["titleSource"] = "filename"
    assert any("file names" in d for d in check.drift_of(worse, zimit))
    assert check.drift_of(zimit, zimit) == []


# ---------- helpers ----------

@pytest.mark.parametrize("text, expected", [
    ("Download PDF (13MB)", False), ("PDF 42 mb", False), ("please click here to start it manually", False),
    ("Download Page", False), ("Part 2", False), ("Download PDF (English)", False), ("Lab Manual PDF", False),
    ("German", False), ("Everything", False),
    ("First Aid for Soldiers", True), ("Recursion", True), ("Field Radio Basics", True),
])
def test_specific_link_texts(text, expected):
    assert build.specific(text) is expected


def test_qualifiers_and_tidying():
    assert build.qualifier("Download Lab Manual PDF") == "Lab manual"
    assert build.qualifier("Download PDF (2MB)") is None
    assert build.tidy("2026-07-01 A_Biographical_Dictionary-Containing_All_The_Engravers_1785 42 mb",
                      {"yearSuffix": True}) == "A Biographical Dictionary – Containing All The Engravers (1785)"
    assert build.tidy("Scientific_American_1906-01-20 3 mb", {}) == "Scientific American 1906-01-20"
    assert build.tidy("Effects_Of_Nuclear_Weapons_3Rd_Ed 40Mm", {}) == "Effects Of Nuclear Weapons 3rd Ed 40mm"
    assert build.tidy("Aerial_Flight_Vol_1-Aerodynamics_1907", {"yearSuffix": True}) == "Aerial Flight Vol 1 – Aerodynamics (1907)"
    assert build.tidy("Review_Vol_11-14_1897", {"yearSuffix": True}) == "Review Vol 11-14 (1897)"


def test_pdf_titles_come_from_the_info_dictionary_only():
    info = b"1 0 obj << /Title (Table 1) >> endobj 9 0 obj << /Title (Real \\(Title\\) (2nd)) /Producer (X) >> endobj"
    assert build.pdf_title(info, b"") == "Real (Title) (2nd)"
    assert build.pdf_title(b"<< /Title (Total) >>", b"") is None
    xmp = b"<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>Sea &amp; Shore</rdf:li></rdf:Alt></dc:title>"
    assert build.pdf_title(b"", xmp) == "Sea & Shore"
    assert build.plausible_pdf_title("Microsoft Word - Hospital Corpsman.doc") == "Hospital Corpsman"
    assert build.plausible_pdf_title("staircase.graffle") is None


def test_keys_and_path_titles():
    assert build.key_of("https://x.org/download/a/?tmstv=1&dlm-dp-dl-nonce=z") == "x.org/download/a/"
    assert build.key_of("x.org/cgi/viewcontent.cgi?article=1028&context=oer") == \
        "x.org/cgi/viewcontent.cgi?article=1028&context=oer"
    rule = {"match": r"hwex/(?P<t>[fs])(?P<yy>\d\d)/(?P<kind>hw|lab)(?P<n>\w*)\.pdf$", "title": "{t} {yy} · {kind} {n}",
            "maps": {"t": {"f": "Fall", "s": "Spring"}, "kind": {"hw": "Homework", "lab": "Lab"}}}
    assert build.path_title("a/hwex/f24/hw2.pdf", [rule]) == "Fall 2024 · Homework 2"
    assert build.path_title("a/hwex/s98/lab1.pdf", [rule]) == "Spring 1998 · Lab 1"
    assert build.path_title("a/hwex/s98/lab1.pdf", [rule], fallback=True) is None


def test_every_configured_pack_names_a_known_extractor_and_shelf():
    cfg = json.loads((HERE / "book_packs.json").read_text(encoding="utf-8"))["packs"]
    assert cfg
    for name, pack in cfg.items():
        assert pack["extractor"] in build.EXTRACTORS or pack["extractor"] in build.WHOLE_BUILDERS, name
        assert pack["shelf"] in {"literature", "children", "manuals", "learning"}, name
        assert pack.get("noun") in {"books", "documents"}, name


def test_the_pack_name_and_catalog_lookups(tmp_path):
    assert build.zim_name_of("https://x/zim/zimit/irp.fas.org_en_military-medicine_2026-10.zim") == \
        "irp.fas.org_en_military-medicine"
    assert build.zim_name_of("/a/storybooks_mul_all_2025-01.zim") == "storybooks_mul_all"
    catalog = tmp_path / "catalog.json"
    catalog.write_text(json.dumps({"packs": [{"zimName": "storybooks_mul_all", "sha256": "abc",
        "urls": ["https://d/zim/other/storybooks_mul_all_2025-01.zim"],
        "sidecars": [{"kind": "gqid", "url": "https://r/q.gqid"}, {"kind": "gbooks", "url": "https://r/s.gbooks"}]}]}))
    assert build.from_catalog(catalog, "storybooks_mul_all", "https://m/storybooks_mul_all_2025-01.zim") == \
        ("abc", "https://r/s.gbooks")
    assert build.from_catalog(catalog, "storybooks_mul_all", "https://m/storybooks_mul_all_2026-05.zim") == \
        (None, "https://r/s.gbooks")


def test_configured_groups_keep_their_order_and_path_order_keeps_the_sites():
    cfg = dict(ZIMIT_CFG, groups=[{"key": "m", "title": "Manuals", "match": "/manuals/"},
                                  {"key": "l", "title": "Library", "match": "/library/"}], order="path")
    m = build.build("example.org_en_all", ZIMIT, cfg)
    groups = [i["group"] for i in m["items"]]
    assert groups.index("Manuals") < groups.index("Library") and groups[0] == ""
    manuals = [i["key"].rsplit("/", 1)[-1] for i in m["items"] if i["group"] == "Manuals"]
    assert manuals == sorted(manuals)


# ---------- online reads (Plan BK) ----------

def test_every_book_is_located_by_its_byte_range_in_the_zim(zimit):
    raw = pathlib.Path(ZIMIT).read_bytes()
    located = [i for i in zimit["items"] if "zimOffset" in i]
    assert located and len(located) == len(zimit["items"])  # the fixture's PDFs sit in stored clusters
    for i in located:
        assert raw[i["zimOffset"]:i["zimOffset"] + 4] == b"%PDF"
    assert zimit["zimUuid"] and len(zimit["zimUuid"]) == 32


def test_hashes_and_editions_round_trip_through_the_sidecar(tmp_path):
    import hashlib
    key = "www.example.org/manuals/files/knots.pdf"
    ed = {"url": "https://example.org/knots.epub", "sha256": "ab" * 32, "bytes": 1234, "title": "Knots"}
    m = build.build("example.org_en_all", ZIMIT, ZIMIT_CFG, hash_docs=True, editions={key: ed})
    raw = pathlib.Path(ZIMIT).read_bytes()
    for i in m["items"]:
        assert i["sha256"] == hashlib.sha256(raw[i["zimOffset"]:i["zimOffset"] + i["bytes"]]).hexdigest()
    out = tmp_path / "example.org_en_all_2026-10.gbooks"
    build.write_gbooks(m, out, "example.org_en_all_2026-10.zim", meta.sha256(ZIMIT))
    back = build.read_gbooks(out)
    assert back["meta"]["schemaVersion"] == "1"  # added columns: old phones ignore them
    assert back["zimUuid"] == m["zimUuid"]
    items = by_key(back)
    assert items[key]["edition"] == ed
    assert all(items[i["key"]]["zimOffset"] == i["zimOffset"] and items[i["key"]]["sha256"] == i["sha256"]
               for i in m["items"])


def test_an_edition_for_a_missing_item_fails():
    with pytest.raises(SystemExit):
        build.build("example.org_en_all", ZIMIT, ZIMIT_CFG, editions={"nope": {"url": "x"}})


def test_the_online_check_reads_books_by_range_and_catches_a_wrong_offset(tmp_path):
    m = build.build("example.org_en_all", ZIMIT, ZIMIT_CFG, hash_docs=True)
    assert check.online_problems(m, ZIMIT) == []
    bad = copy.deepcopy(m)
    bad["items"][0]["zimOffset"] += 7
    assert any("sha256 differs" in p or "starts" in p for p in check.online_problems(bad, ZIMIT, sample=50))
    bad = copy.deepcopy(m)
    bad["zimUuid"] = "0" * 32
    assert "UUID" in check.online_problems(bad, ZIMIT)[0]


def test_nautilus_records_read_as_the_app_reads_them():
    js = """var DATABASE = [
{'_id': '00000', 'ti': 'Encyclopedia of Knots', 'dsc': 'Knots and sutures', 'aut': '-', 'fp': ['Knots (1).pdf']},
{'_id': '00001', 'ti': "Sailor's Knots", 'dsc': '', 'aut': 'Various', 'fp': ['a.pdf', 'b.epub']},
{'_id': '00002', 'ti': '', 'dsc': 'no title', 'aut': 'x', 'fp': ['c.pdf']},
{'_id': '00003', 'ti': 'No files', 'dsc': '', 'aut': 'x', 'fp': []},
];"""
    rs = build.nautilus_records(js)
    assert [r["title"] for r in rs] == ["Encyclopedia of Knots", "Sailor's Knots"]
    assert rs[0]["author"] == "" and rs[1]["files"] == ["a.pdf", "b.epub"]


def test_attach_replaces_only_the_gbooks_sidecar_of_every_flavour_of_its_source(tmp_path):
    import attach
    out = tmp_path / "example.org_en_all_2026-10.gbooks"
    build.write_gbooks(build.build("example.org_en_all", ZIMIT, ZIMIT_CFG), out, "example.org_en_all_2026-10.zim", meta.sha256(ZIMIT))
    sha = meta.sha256(ZIMIT)
    catalog = {"packs": [
        {"zimName": "example.org_en_all", "snapshotDate": "2026-10", "sha256": sha,
         "sidecars": [{"kind": "gqid", "url": "https://x/q"}, {"kind": "gbooks", "url": "https://x/old"}]},
        {"zimName": "example.org_en_all", "snapshotDate": "2026-10", "sha256": "other-flavour", "sidecars": []},
        {"zimName": "else", "snapshotDate": "2026-10", "sha256": "e", "sidecars": []}]}
    n, lines = attach.attach(catalog, [out], "https://github.com/x/releases/download/bookpacks-1/")
    assert n == 2
    first = catalog["packs"][0]["sidecars"]
    assert [s["kind"] for s in first] == ["gqid", "gbooks"]
    assert first[1]["url"] == "https://github.com/x/releases/download/bookpacks-1/" + out.name
    assert catalog["packs"][1]["sidecars"][0]["sha256"] == first[1]["sha256"]
    assert catalog["packs"][2]["sidecars"] == []


# ---------- mindtouch (Plan LB3): LibreTexts packs as shelves of textbooks ----------

MINDTOUCH_CFG = {"extractor": "mindtouch", "title": "Test LibreTexts", "noun": "books", "provider": "LibreTexts",
                 "shelf": "learning"}


@pytest.fixture(scope="module")
def mindtouch(tmp_path_factory):
    sys.path.insert(0, str(HERE.parent / "test-zim"))
    import make_mindtouch_zim
    zim = make_mindtouch_zim.build(tmp_path_factory.mktemp("mt") / "libretexts-test.zim")
    return str(zim), build.build("libretexts.org_en_test", str(zim), MINDTOUCH_CFG)


def test_textbooks_are_the_shelved_pages_with_front_matter(mindtouch):
    _, m = mindtouch
    assert [(i["title"], i["author"], i["group"], i["pageCount"]) for i in m["items"]] == [
        ("Algebra", "", "Mathematics", 8),
        ("Economics", "", "", 2),
        ("Digital Photography Basics", "Politzer", "Photography", 2),   # the inner book, "Book:" and "(Author)" off
    ]
    assert all(i["format"] == "pages" and i["key"] == i["path"] for i in m["items"])
    assert m["stats"]["skipped"] == ["Under_Construction/Draft_Book"]
    assert m["stats"]["courses"] == ["Courses/Some_College"]
    assert m["stats"]["nestedOuter"] == ["Bookshelves/Photography"]


def test_reading_order_leaves_front_matter_out_and_back_matter_last(mindtouch):
    _, m = mindtouch
    algebra = by_key(m)["Bookshelves/Mathematics/Algebra"]
    assert [(p["ord"], p["depth"], p["pageId"]) for p in algebra["pages"]] == [
        (0, 0, "13"), (1, 1, "14"), (2, 1, "15"), (3, 2, "16"), (4, 0, "17"), (5, 1, "18"), (6, 0, "19"), (7, 1, "20")]
    assert algebra["pages"][1]["title"] == "1.1: Integers"


def test_a_book_with_only_front_matter_reads_its_front_matter():
    shared = {"pages": [{"id": 1, "title": "Shelf", "path": "Bookshelves"},
                        {"id": 2, "title": "Thin", "path": "Bookshelves/Thin"},
                        {"id": 3, "title": "Front Matter", "path": "Bookshelves/Thin/00:_Front_Matter"},
                        {"id": 4, "title": "TitlePage", "path": "Bookshelves/Thin/00:_Front_Matter/01:_TitlePage"}]}
    items, report = build.mindtouch_books(shared)
    assert [(p["pageId"], p["depth"]) for p in items[0]["pages"]] == [("3", 0), ("4", 1)]
    assert report["books"] == 1


def test_only_a_book_with_nothing_on_any_page_counts_as_empty():
    listing = ('<div class="mt-guide-content"><ul><li><dl><dt class="mt-listing-detailed-title"><a href="#/x">1.1: Sets'
               '</a></dt></dl></li></ul></div><script>var a = 1;</script>')
    bodies = {"blank": listing, "word": listing + "<p>Sets.</p>", "picture": '<p><img src="content/a.png"/></p>'}

    def book(key, *pages):
        return {"key": key, "pages": [{"pageId": pid, "depth": depth} for pid, depth in pages]}

    books = [book("empty", ("blank", 0), ("blank", 1)),
             book("intro only", ("word", 0), ("blank", 1), ("blank", 1), ("blank", 1)),
             book("a picture", ("blank", 0), ("picture", 1)),
             book("unread", ("blank", 0), ("lost", 1))]
    assert build.empty_books(books, lambda ids: {i: bodies[i] for i in ids if i in bodies}) == ["empty"]


def test_titles_lose_book_and_author_but_keep_numbers():
    assert build.mt_title("Book: Physics - From Stargazers to Starships (CK-12)") == (
        "Physics - From Stargazers to Starships", "CK-12")
    assert build.mt_title("Engineering: An Introduction for High School") == (
        "Engineering: An Introduction for High School", "")
    assert build.mt_title("(Untitled)") == ("(Untitled)", "")


def test_a_pack_not_built_by_mindtouch2zim_is_left_alone():
    with pytest.raises(SystemExit, match="not built by mindtouch2zim"):
        build.build("example.org_en_all", ZIMIT, MINDTOUCH_CFG)


def test_textbooks_round_trip_through_the_sidecar_as_schema_2(mindtouch, tmp_path):
    zim, m = mindtouch
    out = tmp_path / "t.gbooks"
    build.write_gbooks(m, out, "libretexts-test.zim", meta.sha256(zim))
    back = build.read_gbooks(out)
    assert back["meta"]["schemaVersion"] == "2"
    assert [(i["key"], i["pageCount"], len(i["pages"])) for i in back["items"]] == [
        (i["key"], i["pageCount"], len(i["pages"])) for i in m["items"]]
    assert back["items"][0]["pages"][3] == {"ord": 3, "depth": 2, "pageId": "16", "title": "1.2.1: Mixed numbers",
                                            "path": m["items"][0]["pages"][3]["path"]}
    assert check.main([str(out), "--source", zim]) == 0


def test_a_book_without_pages_still_writes_schema_1(zimit, tmp_path):
    out = tmp_path / "z.gbooks"
    build.write_gbooks(zimit, out, "zimit-books.zim", "0" * 64)
    assert build.read_gbooks(out)["meta"]["schemaVersion"] == "1"


def test_check_catches_broken_textbooks_and_page_drift(mindtouch):
    zim, m = mindtouch
    broken = copy.deepcopy(m)
    algebra = broken["items"][0]
    algebra["pages"][2]["ord"] = 9
    algebra["pages"][3]["pageId"] = algebra["pages"][1]["pageId"]
    algebra["pages"][4]["pageId"] = "9999"
    problems = check.problems_of(broken, zim)
    assert any("aren't in order" in p for p in problems)
    assert any("pages twice" in p for p in problems)
    assert any("page 9999" in p for p in problems)
    fewer = copy.deepcopy(m)
    fewer["items"][0]["pages"] = fewer["items"][0]["pages"][:2]
    assert any("textbook pages 12 -> 6" in d for d in check.drift_of(fewer, m))
    assert check.drift_of(m, m) == []


# ---------- Courses (Plan LB3 round 2): the rule, the body check, the other packs ----------

def _tree(*books):
    """A shared.json from (root, root title, [(chapter title, [section titles])], front?, back?) books: ids in order."""
    pages, n = [], [100]

    def add(title, path):
        n[0] += 1
        pages.append({"id": n[0], "title": title, "path": path})
        return path

    seen = set()
    for root, title, chapters in books:
        parts = root.split("/")
        for k in range(1, len(parts)):
            parent = "/".join(parts[:k])
            if parent not in seen:
                seen.add(parent)
                add(parts[k - 1].replace("_", " "), parent)
        add(title, root)
        add("Front Matter", root + "/00:_Front_Matter")
        add("TitlePage", root + "/00:_Front_Matter/01:_TitlePage")
        for c, (chapter, sections) in enumerate(chapters, 1):
            cp = add(f"{c}: {chapter}", f"{root}/{c:02d}:_{chapter.replace(' ', '_')}")
            for s, section in enumerate(sections, 1):
                add(f"{c}.{s}: {section}", f"{cp}/{c}.{s:02d}:_{section.replace(' ', '_')}")
        add("Back Matter", root + "/zz:_Back_Matter")
        add("Index", root + "/zz:_Back_Matter/10:_Index")
    return {"pages": pages}


def _titles(prefix, n):
    return [f"{prefix} topic {k}" for k in range(n)]


SHELF_ALGEBRA = ("Bookshelves/Mathematics/Algebra", "Algebra",
                 [("Numbers", _titles("Algebra", 10)), ("Equations", _titles("Equation", 10))])


def _course(path, title, sections, chapter="Unit"):
    return (path, title, [(f"{chapter} {k}", sections[k * 10:(k + 1) * 10]) for k in range((len(sections) + 9) // 10)])


def _courses(*courses, shelf=(SHELF_ALGEBRA,), cfg=None):
    items, report = build.mindtouch_books(_tree(*shelf, *courses), cfg)
    return [i for i in items if i["key"].startswith("Courses/")], report


def test_an_original_course_joins_after_the_shelf_books_with_its_institution():
    items, report = build.mindtouch_books(_tree(SHELF_ALGEBRA, _course(
        "Courses/Some_College/Botany_101", "Botany 101", _titles("Botany", 30))))
    assert [i["key"] for i in items] == ["Bookshelves/Mathematics/Algebra", "Courses/Some_College/Botany_101"]
    course = items[1]
    assert (course["title"], course["author"], course["group"], course["format"]) == (
        "Botany 101", "Some College", "Courses", "pages")
    # Front Matter out, Back Matter last, as for the shelf books: 3 chapters + 30 sections + 2 back.
    assert course["pageCount"] == 35 and course["pages"][-1]["title"] == "Index"
    assert report["coursesConsidered"] == 1 and report["books"] == 2


def test_a_course_needs_twenty_content_pages_without_generic_titles():
    generic = ["Introduction", "Exercises", "Summary", "Key Terms", "Glossary"] * 2
    # 19 specific sections + 3 chapters named "Unit k" (specific) = 22: in. 14 + 10 generic + 2 = 16: out.
    small, report = _courses(_course("Courses/A/Small", "Small", _titles("Small", 14) + generic))
    assert small == [] and report["coursesSmall"] == 1
    enough, _ = _courses(_course("Courses/A/Enough", "Enough", _titles("Enough", 18)))
    assert [c["title"] for c in enough] == ["Enough"]


def test_a_title_in_four_shelf_books_is_generic():
    shelf = [(f"Bookshelves/S/Book_{k}", f"Book {k}", [("Basics", ["Shared Topic"] + _titles(f"B{k}", 5))])
             for k in range(4)]
    # 17 own titles + 2 chapters + "Shared Topic" three times: the shared one is generic, so 19 specific: out.
    course = _course("Courses/A/C", "C", _titles("Own", 17) + ["Shared Topic"] * 3)
    got, report = _courses(course, shelf=shelf)
    assert got == [] and report["coursesSmall"] == 1


def test_a_course_mostly_on_the_shelves_stays_out_and_forty_percent_is_in():
    # 30 sections + 3 chapters = 33 specific; 13 of them shelf titles = 39%: in. 14 = 42%: out.
    shelf_titles = _titles("Algebra", 10) + _titles("Equation", 10)
    ok, _ = _courses(_course("Courses/A/Mixed", "Mixed", shelf_titles[:13] + _titles("Own", 17)))
    assert [c["title"] for c in ok] == ["Mixed"]
    over, report = _courses(_course("Courses/A/Remix", "Remix", shelf_titles[:14] + _titles("Own", 16)))
    assert over == [] and report["coursesOnShelves"] == 1
    # Numbers and case don't hide a match ("3.4: algebra TOPIC 1" is "Algebra topic 1").
    assert build.mt_norm("3.4: algebra TOPIC 1") == build.mt_norm("1.2: Algebra topic 1") == "algebra topic 1"
    assert build.mt_norm("Chapter 3: Cells & Tissues") == "cells and tissues"


def test_meta_instructor_and_scratch_copies_are_not_books():
    names = ["Construction Guide for LibreTexts", "Mastering ADAPT", "Instructor Resources", "Jen Test Copy",
             "Draft Custom Version", "Old Textbook for Chemistry", "Participant Sandbox", "Course Syllabus",
             "Database Design - NOT GOOD"]
    courses = [_course(f"Courses/A/B{k}", n, _titles(f"N{k}", 30)) for k, n in enumerate(names)]
    got, report = _courses(*courses, _course("Courses/Remixer_University/Guide", "Guide", _titles("R", 30)),
                           _course("Courses/A/Adaptive_Optics", "Adaptive Optics", _titles("Optics", 30)))
    assert [c["title"] for c in got] == ["Adaptive Optics"]   # "adapt" only as a word
    assert len(report["coursesNotBooks"]) == len(names) + 1


def test_a_copy_of_a_larger_course_goes():
    big = _course("Courses/A/Nutrition", "Nutrition", _titles("Food", 40))
    copy_ = _course("Courses/B/Nutrition_Again", "Nutrition (again)", _titles("Food", 30))
    other = _course("Courses/C/Soils", "Soils", _titles("Food", 10) + _titles("Soil", 20))
    got, report = _courses(copy_, big, other)
    assert [c["title"] for c in got] == ["Nutrition", "Soils"]
    assert report["coursesCopies"] == ["Courses/B/Nutrition_Again"]


def test_course_titles_sections_and_order():
    got, _ = _courses(
        _course("Courses/UC_Davis/Chem_2A/Text", "Text", _titles("Gen chem", 25)),
        _course("Courses/Lumen_Learning/Biology_for_Majors_I_(Lumen)", "Biology for Majors I (Lumen)", _titles("Bio", 25)),
        _course("Courses/Lumen_Learning/Abnormal_Psychology", "Abnormal Psychology", _titles("Psy", 25)),
        _course("Courses/Some_College/Zoology_(Smith)", "Book: Zoology (Smith)", _titles("Zoo", 25)),
        _course("Courses/Some_College/ESL_304", "ESL 304: Intermediate High (Fall 2025)", _titles("ESL", 25)),
    )
    assert [(c["title"], c["author"], c["group"]) for c in got] == [
        ("Chem 2A", "UC Davis", "Courses"),                      # a root named "Text" takes its course's title
        ("ESL 304: Intermediate High", "Some College", "Courses"),
        ("Zoology", "Smith · Some College", "Courses"),
        ("Abnormal Psychology", "Lumen Learning", "Lumen Learning"),
        ("Biology for Majors I", "Lumen Learning", "Lumen Learning"),  # "(Lumen)" is the institution already
    ]


@pytest.mark.parametrize("title,expected", [
    ("S23 Chem 1403L: General Chemistry II Lab", "Chem 1403L: General Chemistry II Lab"),
    ("CH 215: Chemistry of the Elements, Fall 2024", "CH 215: Chemistry of the Elements"),
    ("Spring 2024: Physical Computing Class", "Physical Computing Class"),
    ("CEEG 445: Environmental Engineering Chemistry (Fall 2021)", "CEEG 445: Environmental Engineering Chemistry"),
    ("Fall 2025", "Fall 2025"),                                # nothing left: kept
    ("Readings for Fall 2025", "Readings for Fall 2025"),      # "Readings for": kept
    ("Fall 2025 Seminar Notes", "Fall 2025 Seminar Notes"),    # not at an edge with a separator: kept
    ("Spring Wildflowers", "Spring Wildflowers"),
])
def test_a_term_goes_from_a_title_only_where_that_is_clean(title, expected):
    assert build.mt_term_stripped(title) == expected


@pytest.mark.parametrize("title,expected", [
    ("11.2: Bioinorganic Chemistry (Bertini et al.)", "Bioinorganic Chemistry (Bertini et al.)"),
    ("2: Book- Conceptual Physics (Crowell)", "Conceptual Physics (Crowell)"),
    ("030.356 Advanced Inorganic Laboratory", "030.356 Advanced Inorganic Laboratory"),   # a course number, no colon
    ("1: 2", "1: 2"),
])
def test_a_nested_course_book_loses_its_chapter_number(title, expected):
    assert build.mt_unnumbered(title) == expected


def test_workbench_learning_objects_and_ancillaries_stay_out():
    got, report = _courses(*[_course(f"{top}/A/Book", "Book", _titles("W", 30))
                             for top in ("Workbench", "Learning_Objects", "Ancillary_Materials")])
    assert got == [] and report["coursesConsidered"] == 0
    assert len(report["courses"]) == 3   # still reported


def test_courses_can_be_turned_off_and_a_drift_check_keeps_the_previous_choice():
    tree = _tree(SHELF_ALGEBRA, _course("Courses/A/One", "One", _titles("One", 25)),
                 _course("Courses/A/Two", "Two", _titles("Two", 25)))
    items, _ = build.mindtouch_books(tree, {"courses": False})
    assert [i["key"] for i in items] == ["Bookshelves/Mathematics/Algebra"]
    items, report = build.mindtouch_books(tree, None, previous_keys={"Bookshelves/Mathematics/Algebra", "Courses/A/Two"})
    assert [i["key"] for i in items] == ["Bookshelves/Mathematics/Algebra", "Courses/A/Two"]
    assert report["coursesNotBefore"] == 1


def _body(*parts):
    """An htmlBody of (text, origin) parts: origin "lib-id" puts the text in an `lt-lib-id` element."""
    out = []
    for text, origin in parts:
        out.append(f'<p class="mt-include lt-{origin}">{text}</p>' if origin else f"<p>{text}</p>")
    return '<div class="mt-section">' + "".join(out) + "</div>"


def test_the_body_check_drops_a_course_mostly_made_of_shelf_pages():
    tree = _tree(SHELF_ALGEBRA, _course("Courses/A/Remix", "Remix", _titles("R", 30)),
                 _course("Courses/A/Own", "Own", _titles("O", 30)), _course("Courses/A/Twin", "Twin", _titles("T", 30)))
    items, _ = build.mindtouch_books(tree)
    courses = [i for i in items if "_specific" in i]
    shelf = items[0]
    shelf_ids = {("test", p["pageId"]) for p in shelf["pages"]}
    copied_text = " ".join(f"word{k}" for k in range(120))
    twin_id = shelf["pages"][1]["pageId"]
    shelf_titles = {"twin page": twin_id}
    by_key = {c["key"]: c for c in courses}
    twin_course = by_key["Courses/A/Twin"]
    for r in build.body_sample(twin_course):
        r["title"] = "5.1: Twin page"   # each sampled page has a shelf twin
    bodies = {twin_id: _body((copied_text, None))}
    for r in build.body_sample(by_key["Courses/A/Remix"]):
        bodies[r["pageId"]] = _body(("own words " * 10, None), ("shelf text " * 20, f"test-{shelf['pages'][2]['pageId']}"))
    for r in build.body_sample(by_key["Courses/A/Own"]):
        # A transclusion from a Course page or another library's unknown page isn't shelf text.
        bodies[r["pageId"]] = _body(("written here " * 20, None), ("from a course " * 5, "test-99999"),
                                    ("its own id " * 5, f"test-{r['pageId']}"))
    for r in build.body_sample(twin_course):
        bodies[r["pageId"]] = _body((copied_text, None))
    asked = []

    def read(ids):
        asked.append(list(ids))
        return {i: bodies[i] for i in ids if i in bodies}

    drop, shares = build.body_check(courses, "test", shelf_ids, shelf_titles, read)
    assert set(drop) == {"Courses/A/Remix", "Courses/A/Twin"}
    assert shares["Courses/A/Own"] == 0.0 and shares["Courses/A/Remix"] > 0.5
    assert len(asked[0]) == 3 * build.BODY_SAMPLE and asked[1] == [twin_id]   # 6 pages each, then the twin once


def test_the_body_sample_spreads_through_the_sections():
    items, _ = build.mindtouch_books(_tree(SHELF_ALGEBRA, _course("Courses/A/C", "C", _titles("C", 30))))
    sample = build.body_sample(items[1])
    assert len(sample) == 6 and all(r["depth"] == 1 for r in sample)
    assert len({r["pageId"] for r in sample}) == 6 and sample[0]["title"] != sample[-1]["title"]


def test_the_other_packs_give_shelf_pages_and_the_courses_they_took(tmp_path):
    items, _ = build.mindtouch_books(_tree(SHELF_ALGEBRA, _course("Courses/Lumen_Learning/Spanish_101", "Spanish 101",
                                                                  _titles("Hola", 25))))
    for i in items:
        i.pop("_specific", None), i.pop("_overlap", None)
    m = {"zimName": "libretexts.org_en_human", "collection": {"title": "Humanities"}, "items": items}
    build.write_gbooks(m, tmp_path / "libretexts.org_en_human_2026-07.gbooks", "h.zim", "0" * 64)
    build.write_gbooks(dict(m, zimName="libretexts.org_en_chem"), tmp_path / "chem.gbooks", "c.zim", "0" * 64)
    got = build.load_elsewhere(tmp_path, "libretexts.org_en_chem")
    assert got["packs"] == ["libretexts.org_en_human"]
    assert got["courseKeys"] == {"Courses/Lumen_Learning/Spanish_101"}
    assert ("human", items[0]["pages"][0]["pageId"]) in got["shelfIds"]
    assert not any(pid == items[1]["pages"][0]["pageId"] for _, pid in got["shelfIds"])   # a Course's pages aren't shelf
    chem, _ = build.mindtouch_books(_tree(SHELF_ALGEBRA, _course("Courses/Lumen_Learning/Spanish_101", "Spanish 101",
                                                                 _titles("Hola", 25)),
                                          _course("Courses/A/Chem_Lab", "Chem Lab", _titles("Lab", 25))))
    assert build.courses_elsewhere([c for c in chem if "_specific" in c], got) == {"Courses/Lumen_Learning/Spanish_101"}
    assert build.mt_library("libretexts.org_en_socialsci") == "socialsci"


def test_chemistry_drops_courses_its_subject_packs_took():
    packs = json.loads((HERE / "book_packs.json").read_text())["packs"]
    assert packs["libretexts.org_en_chem"].get("coursesDropElsewhere") is True
    assert not any(c.get("coursesDropElsewhere") for n, c in packs.items() if n != "libretexts.org_en_chem")


def test_pages_the_pack_lacks_leave_the_reading_order():
    items, _ = build.mindtouch_books(_tree(SHELF_ALGEBRA, ("Bookshelves/S/Gone", "Gone", [("Only", [])])))
    algebra, gone = items
    have = {p["pageId"]: {} for p in algebra["pages"]}
    lost = algebra["pages"][3]["pageId"]
    del have[lost]
    gone_ids = [p["pageId"] for p in gone["pages"]]
    kept, missing = build.without_missing_pages(items, have)
    assert [i["key"] for i in kept] == [algebra["key"]]          # a book with none of its pages goes
    assert missing == {algebra["key"]: [lost], gone["key"]: gone_ids}
    assert [p["ord"] for p in kept[0]["pages"]] == list(range(kept[0]["pageCount"])) and kept[0]["pageCount"] == 23
    assert build.without_missing_pages(items, {}) == (items, {})   # not read: as it was
