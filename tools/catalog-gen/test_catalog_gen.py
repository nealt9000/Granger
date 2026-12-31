import base64
import datetime
import json
import pathlib

import pytest

import catalog_gen as cg

HERE = pathlib.Path(__file__).resolve().parent

RFC_SEED = bytes.fromhex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
RFC_PUBLIC = bytes.fromhex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
RFC_EMPTY_SIG = bytes.fromhex(
    "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
    "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
)

OPDS = """<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <entry>
    <id>urn:uuid:1f8cf2fe-e076-e018-2e09-004387350cba</id>
    <title>WikiMed Medical Encyclopedia</title>
    <updated>2026-10-10T00:00:00Z</updated>
    <summary>The largest medical encyclopedia, from Wikipedia</summary>
    <language>eng</language>
    <name>wikipedia_en_medicine</name>
    <flavour>nopic</flavour>
    <tags>medical;wikipedia;_pictures:no;_ftindex:yes</tags>
    <link rel="http://opds-spec.org/acquisition/open-access" type="application/x-zim"
          href="https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim.meta4" length="1047708672" />
  </entry>
  <entry>
    <id>urn:uuid:f0902c7c-81ad-0490-6f91-fecc14810992</id>
    <title>WikiMed Medical Encyclopedia</title>
    <updated>2026-10-10T00:00:00Z</updated>
    <summary>The largest medical encyclopedia, from Wikipedia</summary>
    <language>eng</language>
    <name>wikipedia_en_medicine</name>
    <flavour>maxi</flavour>
    <tags>medical;wikipedia;_pictures:yes</tags>
    <link rel="http://opds-spec.org/acquisition/open-access" type="application/x-zim"
          href="https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_maxi_2026-10.zim.meta4" length="1864210432" />
  </entry>
</feed>"""

META4 = """<?xml version="1.0" encoding="UTF-8"?>
<metalink xmlns="urn:ietf:params:xml:ns:metalink">
  <file name="wikipedia_en_medicine_nopic_2026-10.zim">
    <size>1047708672</size>
    <hash type="md5">5c2bd306a75683d1c2bc5ff4858ed170</hash>
    <hash type="sha-256">74f9d80ad6183ede02e5c6f4a023676444c0c212889ed0dd9496f3738f72b976</hash>
    <url location="us" priority="2">https://ftpmirror.your.org/pub/kiwix/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim</url>
    <url location="us" priority="1">https://ny.mirror.driftle.ss/kiwix/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim</url>
    <url location="us" priority="5">https://dumps.wikimedia.org/kiwix/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim</url>
    <url location="de" priority="6">http://insecure.example/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim</url>
  </file>
</metalink>"""

MODEL = {
    "id": "gemma-4-e2b-gpu", "title": "Gemma 4 E2B", "role": "small", "fileName": "gemma-4-E2B-it-gpu.litertlm",
    "sizeBytes": 2008432640, "minRamGb": 6,
    "sha256": "a53a59001894c58e6bdb5b9b227709f91a2e3e556baa7d85acf9c55402ba5cf5",
    "url": "https://huggingface.co/x/resolve/abc/gemma-4-E2B-it-gpu.litertlm", "license": "Apache-2.0",
    "evalPassed": False,
}


def fake_fetch(routes):
    def fetch(url):
        for prefix, body in routes.items():
            if url.startswith(prefix):
                return body.encode()
        raise AssertionError(f"unexpected fetch {url}")
    return fetch


ROUTES = {
    "https://library.kiwix.org/catalog/v2/entries?name=wikipedia_en_medicine": OPDS,
    "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim.meta4": META4,
}
CURATED_MED = {"name": "wikipedia_en_medicine", "flavour": "nopic", "category": "Medical", "license": "CC BY-SA 4.0"}


def test_rfc8032_vector():
    assert cg.public_key(RFC_SEED) == RFC_PUBLIC
    assert cg.sign_bytes(RFC_SEED, b"") == RFC_EMPTY_SIG


def test_opds_entries():
    entries = cg.opds_entries(OPDS.encode())
    assert [(e["name"], e["flavour"]) for e in entries] == [
        ("wikipedia_en_medicine", "nopic"), ("wikipedia_en_medicine", "maxi")]
    assert entries[0]["uuid"] == "1f8cf2fe-e076-e018-2e09-004387350cba"
    assert entries[0]["length"] == 1047708672
    assert "_ftindex:yes" in entries[0]["tags"]
    assert entries[0]["language"] == "en"  # Kiwix's "eng" as BCP-47 (Plan L3)


def test_metalink_sorts_mirrors_by_priority():
    m = cg.metalink(META4.encode())
    assert m["size"] == 1047708672
    assert m["sha256"] == "74f9d80ad6183ede02e5c6f4a023676444c0c212889ed0dd9496f3738f72b976"
    assert m["mirrors"][0].startswith("https://ny.mirror.driftle.ss/")


def test_pack_entry_picks_the_flavour_and_builds_urls():
    p = cg.pack_entry(CURATED_MED, fake_fetch(ROUTES))
    assert p["id"] == "wikipedia_en_medicine_nopic"
    assert p["zimName"] == "wikipedia_en_medicine"
    assert p["zimUuid"] == "1f8cf2fe-e076-e018-2e09-004387350cba"
    assert p["snapshotDate"] == "2026-10-10"
    assert p["hasFulltextIndex"] is True
    assert p["category"] == "Medical" and p["license"] == "CC BY-SA 4.0"
    # The canonical Kiwix URL first (it redirects to a nearby mirror), then stable https mirrors only.
    assert p["urls"] == [
        "https://download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim",
        "https://ftpmirror.your.org/pub/kiwix/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim",
        "https://dumps.wikimedia.org/kiwix/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim",
    ]


@pytest.mark.parametrize("suffix", [".zim.meta4", ".zim"])
def test_the_feed_may_link_the_metalink_or_the_zim(suffix):
    # Kiwix's feed linked the metalink until 2026-12, then the ZIM itself. Both must pin from the metalink.
    linked = OPDS.replace(".zim.meta4", suffix)
    assert [e["meta4"] for e in cg.opds_entries(linked.encode())] == [
        "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim.meta4",
        "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_maxi_2026-10.zim.meta4"]
    routes = {**ROUTES, "https://library.kiwix.org/catalog/v2/entries?name=wikipedia_en_medicine": linked}
    assert cg.pack_entry(CURATED_MED, fake_fetch(routes)) == cg.pack_entry(CURATED_MED, fake_fetch(ROUTES))


def test_non_commercial_flag_passes_through():
    plain = cg.pack_entry(CURATED_MED, fake_fetch(ROUTES))
    assert "nonCommercial" not in plain
    flagged = cg.pack_entry({**CURATED_MED, "nonCommercial": True}, fake_fetch(ROUTES))
    assert flagged["nonCommercial"] is True


def test_maxi_without_ftindex_tag():
    meta4_maxi = META4.replace("nopic", "maxi").replace("1047708672", "1864210432")
    routes = {**ROUTES, "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_maxi": meta4_maxi}
    p = cg.pack_entry({**CURATED_MED, "flavour": "maxi"}, fake_fetch(routes))
    assert p["id"] == "wikipedia_en_medicine_maxi"
    assert p["hasFulltextIndex"] is False


def test_missing_flavour_fails():
    with pytest.raises(SystemExit):
        cg.pack_entry({**CURATED_MED, "flavour": "mini"}, fake_fetch(ROUTES))


def test_metalink_size_is_exact():
    # Seen live: OPDS 1047708672 (rounded to KiB) vs metalink 1047708415.
    routes = {**ROUTES, ROUTES_META4_KEY: META4.replace("<size>1047708672", "<size>1047708415")}
    assert cg.pack_entry(CURATED_MED, fake_fetch(routes))["sizeBytes"] == 1047708415


def test_size_disagreement_fails():
    routes = {**ROUTES, ROUTES_META4_KEY: META4.replace("<size>1047708672", "<size>5")}
    with pytest.raises(SystemExit):
        cg.pack_entry(CURATED_MED, fake_fetch(routes))


ROUTES_META4_KEY = "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim.meta4"


def test_build_checks_presets_and_ids():
    curated = {"packs": [CURATED_MED], "models": [MODEL],
               "presets": [{"id": "starter", "title": "Starter", "items": ["gemma-4-e2b-gpu", "wikipedia_en_medicine_nopic"]}]}
    now = datetime.datetime(2026, 10, 16, 12, 0, tzinfo=datetime.timezone.utc)
    catalog = cg.build(curated, fake_fetch(ROUTES), now)
    assert catalog["formatVersion"] == 1
    assert catalog["generatedAt"] == "2026-10-16T12:00:00Z"
    assert [p["id"] for p in catalog["packs"]] == ["wikipedia_en_medicine_nopic"]
    assert catalog["models"] == [MODEL]

    bad = {**curated, "presets": [{"id": "starter", "title": "Starter", "items": ["nope"]}]}
    with pytest.raises(SystemExit):
        cg.build(bad, fake_fetch(ROUTES), now)


def test_build_rejects_unsafe_ids():
    curated = {"packs": [], "models": [{**MODEL, "fileName": "../evil.litertlm"}], "presets": []}
    with pytest.raises(SystemExit):
        cg.build(curated, fake_fetch(ROUTES), datetime.datetime.now(datetime.timezone.utc))


def test_sign_and_verify_round_trip(tmp_path):
    catalog = tmp_path / "catalog.json"
    catalog.write_text('{"formatVersion": 1}\n')
    cg.sign_file(RFC_SEED, catalog)
    sig = (tmp_path / "catalog.json.sig").read_text()
    assert len(base64.b64decode(sig.strip())) == 64
    assert cg.verify_file(RFC_PUBLIC, catalog)

    catalog.write_text('{"formatVersion": 2}\n')
    assert not cg.verify_file(RFC_PUBLIC, catalog)


def test_keygen_writes_private_seed(tmp_path):
    key = tmp_path / "k.key"
    public_b64 = cg.keygen(key)
    seed = bytes.fromhex(key.read_text().strip())
    assert len(seed) == 32
    assert base64.b64decode(public_b64) == cg.public_key(seed)
    assert oct(key.stat().st_mode & 0o777) == "0o600"


DESCRIPTOR = {
    "id": "granger_classics_en", "description": "Scripture, philosophy, drama, libretti and novels to 1930",
    "language": "eng", "sizeBytes": 123,
    "sha256": "718fadad40b3491be3fa8f95181a948e4d726f97a79a14e0ef1b90c6b2b03625",
    "urls": ["https://github.com/nealt9000/Granger/releases/download/classics-2026-10-16/granger_classics_en_2026-10-16.zim"],
    "snapshotDate": "2026-10-16", "hasFulltextIndex": True,
    "zimUuid": "0b5c1f2e-0000-4000-8000-000000000001", "zimName": "granger_classics_en",
}
RELEASE_ROW = {"release": "rel.json", "category": "Literature & Drama", "license": "Public domain (US)",
               "title": "Granger Classics"}


def write_descriptor(path, **changes):
    path.write_text(json.dumps({**DESCRIPTOR, **changes}))


def test_release_pack_comes_from_its_descriptor(tmp_path):
    write_descriptor(tmp_path / "rel.json")
    entry = cg.release_entry(RELEASE_ROW, head=lambda url: 123, root=tmp_path)
    assert entry["id"] == "granger_classics_en" and entry["category"] == "Literature & Drama"
    assert entry["title"] == "Granger Classics" and entry["license"] == "Public domain (US)"
    assert set(entry) == set(cg.pack_entry(CURATED_MED, fake_fetch(ROUTES)))  # same keys as a Kiwix pack
    assert entry["topics"] == [] and entry["zimUuid"] == DESCRIPTOR["zimUuid"]
    assert entry["language"] == "en"  # the descriptor's "eng" as BCP-47 (Plan L3)


def test_release_size_mismatch_fails(tmp_path):
    write_descriptor(tmp_path / "rel.json")
    with pytest.raises(SystemExit, match="123"):
        cg.release_entry(RELEASE_ROW, head=lambda url: 999, root=tmp_path)


def test_release_with_non_https_url_fails(tmp_path):
    write_descriptor(tmp_path / "rel.json", urls=["http://example.com/x.zim"])
    with pytest.raises(SystemExit):
        cg.release_entry(RELEASE_ROW, head=lambda url: 123, root=tmp_path)


def test_build_mixes_kiwix_and_release_packs(tmp_path, monkeypatch):
    write_descriptor(tmp_path / "rel.json")
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    curated = {"packs": [CURATED_MED, RELEASE_ROW], "models": [],
               "presets": [{"id": "starter", "title": "Starter", "items": ["granger_classics_en"]}]}
    catalog = cg.build(curated, fake_fetch(ROUTES), head=lambda url: 123)
    assert [p["id"] for p in catalog["packs"]] == ["wikipedia_en_medicine_nopic", "granger_classics_en"]


BOOKS = {"releaseDate": "2026-10-17", "collection": "granger-classics", "books": [
    {"id": f"gc-{slug}", "title": title, "author": "W. Shakespeare", "translator": None, "published": 1603,
     "section": "Drama", "language": "en", "sizeBytes": 10 + i, "sha256": "ab" * 32,
     "urls": [f"https://github.com/nealt9000/Granger/releases/download/classics-2026-10-17/gc-{slug}_2026-10-17.epub"]}
    for i, (slug, title) in enumerate([("hamlet", "Hamlet"), ("macbeth", "Macbeth")])]}
BOOK_ROW = {"bookRelease": "books.json", "license": "Public domain (US)"}


def test_book_release_adds_books_and_preset(tmp_path, monkeypatch):
    (tmp_path / "books.json").write_text(json.dumps(BOOKS))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in BOOKS["books"]}
    curated = {"packs": [], "models": [], "books": [BOOK_ROW], "presets": []}
    catalog = cg.build(curated, fake_fetch(ROUTES), head=lambda url: sizes[url])
    hamlet = catalog["books"][0]
    assert hamlet == {"id": "gc-hamlet", "title": "Hamlet", "author": "W. Shakespeare", "description": "",
                      "category": "Drama", "language": "en", "sizeBytes": 10, "sha256": "ab" * 32,
                      "urls": BOOKS["books"][0]["urls"], "releaseDate": "2026-10-17",
                      "license": "Public domain (US)", "collection": "granger-classics", "published": 1603,
                      "domain": "literature", "subjects": ["literature"]}
    assert [b["id"] for b in catalog["books"]] == ["gc-hamlet", "gc-macbeth"]
    assert {"id": "granger-classics", "title": "Granger Classics: all books",
            "items": ["gc-hamlet", "gc-macbeth"]} in catalog["presets"]


def test_book_domain_from_the_descriptor_wins_over_the_section_title(tmp_path, monkeypatch):
    # Clásicos Granger: Spanish section titles aren't in BOOK_DOMAINS, so the manifest's domain rides on each book.
    books = {"releaseDate": "2026-10-30", "collection": "clasicos-granger", "books": [
        {**BOOKS["books"][0], "id": "gc-es-criterio", "section": "Ensayo y pensamiento", "language": "es",
         "domain": "thought"},
        {**BOOKS["books"][1], "id": "gc-es-marianela", "section": "Novelas", "language": "es"}]}
    (tmp_path / "books.json").write_text(json.dumps(books))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in books["books"]}
    catalog = cg.build({"packs": [], "models": [], "books": [BOOK_ROW], "presets": []}, fake_fetch(ROUTES),
                       head=lambda url: sizes[url])
    assert {b["id"]: b["domain"] for b in catalog["books"]} == {"gc-es-criterio": "thought",
                                                                "gc-es-marianela": "literature"}


def test_a_book_replaced_after_the_release_keeps_its_own_date(tmp_path, monkeypatch):
    books = {**BOOKS, "books": [{**BOOKS["books"][0], "releaseDate": "2026-12-28"}, BOOKS["books"][1]]}
    (tmp_path / "books.json").write_text(json.dumps(books))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in books["books"]}
    catalog = cg.build({"packs": [], "models": [], "books": [BOOK_ROW], "presets": []}, fake_fetch(ROUTES),
                       head=lambda url: sizes[url])
    assert [b["releaseDate"] for b in catalog["books"]] == ["2026-12-28", "2026-10-17"]


def test_book_size_mismatch_fails(tmp_path, monkeypatch):
    (tmp_path / "books.json").write_text(json.dumps(BOOKS))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    with pytest.raises(SystemExit, match="serves"):
        cg.build({"packs": [], "models": [], "books": [BOOK_ROW], "presets": []}, fake_fetch(ROUTES),
                 head=lambda url: 1)


def test_starter_preset_swaps_classics_zim_for_books():
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text())
    assert not any(p.get("release", "").endswith("granger_classics_en.json") for p in curated["packs"])
    assert any("bookRelease" in b for b in curated["books"])
    starter = next(p for p in curated["presets"] if p["id"] == "starter")
    assert "granger_classics_en" not in starter["items"]
    assert "@granger-classics" in starter["items"]


def test_collection_token_expands_to_book_ids_in_presets(tmp_path, monkeypatch):
    (tmp_path / "books.json").write_text(json.dumps(BOOKS))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    curated = {"packs": [], "models": [], "books": [BOOK_ROW],
               "presets": [{"id": "starter", "title": "Starter", "items": ["@granger-classics"]}]}
    catalog = cg.build(curated, fake_fetch(ROUTES), head=lambda url: 10 if "hamlet" in url else 11)
    starter = next(p for p in catalog["presets"] if p["id"] == "starter")
    assert starter["items"] == ["gc-hamlet", "gc-macbeth"]


ASB = {"releaseDate": "2026-11-16", "collection": "african-storybook-en", "provider": "African Storybook Initiative",
       "books": [
    {"id": f"asb-en-{c * 32}", "title": f"Story {c}", "author": "A. Writer", "translator": None, "published": 2014,
     "section": f"Level {lvl}", "language": "en", "sizeBytes": 100 + i, "sha256": "cd" * 32,
     "urls": [f"https://github.com/nealt9000/Granger/releases/download/asb-en-2026-11-16/asb-en-{c * 32}.epub"],
     "domain": "literature", "description": f"About story {c}.", "level": lvl}
    for i, (c, lvl) in enumerate([("a", 1), ("b", 2), ("c", 1)])]}
ASB_ROW = {"bookRelease": "asb.json", "license": "CC BY 4.0, African Storybook Initiative",
           "title": "African Storybook · English", "language": "en", "shelf": "children",
           "i18n": {"es": {"title": "African Storybook · inglés"}},
           "levelSets": {"label": "Level {n}", "i18n": {"es": "Nivel {n}"}}}


def asb_build(tmp_path, monkeypatch, row=ASB_ROW, books=ASB, key="bookSets"):
    (tmp_path / "asb.json").write_text(json.dumps(books))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in books["books"]}
    curated = {"packs": [], "models": [], key: [row], "presets": []}
    return cg.build(curated, fake_fetch(ROUTES), head=lambda url: sizes[url])


def test_a_book_set_is_its_own_array_and_leaves_books_and_presets_alone(tmp_path, monkeypatch):
    """Plan KB2 Task 3.2: released apps file every `books` entry into Granger Classics, so a set lives elsewhere."""
    catalog = asb_build(tmp_path, monkeypatch)
    assert catalog["books"] == [] and catalog["presets"] == []
    [book_set] = catalog["bookSets"]
    assert {k: v for k, v in book_set.items() if k not in ("presets", "books")} == {
        "id": "african-storybook-en", "title": "African Storybook · English", "language": "en", "shelf": "children",
        "provider": "African Storybook Initiative", "license": "CC BY 4.0, African Storybook Initiative",
        "description": "", "i18n": {"es": {"title": "African Storybook · inglés"}}}
    assert [b["id"] for b in book_set["books"]] == [f"asb-en-{x * 32}" for x in "abc"]
    assert cg.catalog_urls(catalog) == [b["urls"][0] for b in ASB["books"]]


def test_without_book_sets_the_catalog_has_no_book_sets_key(tmp_path, monkeypatch):
    (tmp_path / "books.json").write_text(json.dumps(BOOKS))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in BOOKS["books"]}
    catalog = cg.build({"packs": [], "models": [], "books": [BOOK_ROW], "presets": []}, fake_fetch(ROUTES),
                       head=lambda url: sizes[url])
    assert "bookSets" not in catalog


def test_a_book_set_carries_descriptions_and_levels(tmp_path, monkeypatch):
    first = asb_build(tmp_path, monkeypatch)["bookSets"][0]["books"][0]
    assert first["description"] == "About story a." and first["level"] == 1 and "shelf" not in first
    assert first["category"] == "Level 1" and first["collection"] == "african-storybook-en"
    assert first["license"] == "CC BY 4.0, African Storybook Initiative" and first["domain"] == "literature"


def test_a_book_set_gets_an_all_levels_preset_and_one_per_level_with_spanish_copy(tmp_path, monkeypatch):
    presets = {p["id"]: p for p in asb_build(tmp_path, monkeypatch)["bookSets"][0]["presets"]}
    a, b, c = (f"asb-en-{x * 32}" for x in "abc")
    assert presets["african-storybook-en"] == {"id": "african-storybook-en", "title": "African Storybook · English",
                                               "items": [a, b, c], "language": "en",
                                               "i18n": {"es": {"title": "African Storybook · inglés"}}}
    assert presets["african-storybook-en-level-1"] == {
        "id": "african-storybook-en-level-1", "title": "African Storybook · English: Level 1", "items": [a, c],
        "level": 1, "setOf": "african-storybook-en", "language": "en",
        "i18n": {"es": {"title": "African Storybook · inglés: Nivel 1"}}}
    assert presets["african-storybook-en-level-2"]["items"] == [b]
    assert "african-storybook-en-level-3" not in presets


def test_level_sets_need_a_level_on_every_book(tmp_path, monkeypatch):
    books = {**ASB, "books": [{k: v for k, v in ASB["books"][0].items() if k != "level"}]}
    with pytest.raises(SystemExit, match="has no level"):
        asb_build(tmp_path, monkeypatch, books=books)


def test_a_book_set_without_level_sets_has_only_its_all_books_preset(tmp_path, monkeypatch):
    row = {k: v for k, v in ASB_ROW.items() if k != "levelSets"}
    book_set = asb_build(tmp_path, monkeypatch, row=row)["bookSets"][0]
    assert [p["id"] for p in book_set["presets"]] == ["african-storybook-en"]


def test_book_sets_go_onto_a_built_catalog_in_place_and_leave_the_rest_alone(tmp_path, monkeypatch):
    """Plan KB2: `booksets` adds the sets without a full `build --previous` (which would move Kiwix packs too)."""
    built = asb_build(tmp_path, monkeypatch)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in ASB["books"]}
    catalog = {"packs": [{"id": "p1"}], "models": [], "books": [{"id": "gc-hamlet"}], "presets": [{"id": "starter"}]}
    sets = cg.apply_book_sets(catalog, {"bookSets": [ASB_ROW]}, head=lambda url: sizes[url])
    assert catalog["bookSets"] == sets == built["bookSets"]
    assert catalog["packs"] == [{"id": "p1"}] and catalog["books"] == [{"id": "gc-hamlet"}]
    assert cg.apply_book_sets(catalog, {"bookSets": []}) == [] and "bookSets" not in catalog


def test_book_sets_in_place_refuse_an_id_the_catalog_already_has(tmp_path, monkeypatch):
    asb_build(tmp_path, monkeypatch)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in ASB["books"]}
    catalog = {"packs": [], "books": [{"id": f"asb-en-{'a' * 32}"}], "presets": []}
    with pytest.raises(SystemExit, match="duplicate ids"):
        cg.apply_book_sets(catalog, {"bookSets": [ASB_ROW]}, head=lambda url: sizes[url])


def test_a_set_in_books_fails_the_build(tmp_path, monkeypatch):
    with pytest.raises(SystemExit, match="goes under bookSets"):
        asb_build(tmp_path, monkeypatch, key="books")


def test_a_book_set_needs_its_shelf_and_a_provider(tmp_path, monkeypatch):
    with pytest.raises(SystemExit, match="missing \\['shelf'\\]"):
        asb_build(tmp_path, monkeypatch, row={k: v for k, v in ASB_ROW.items() if k != "shelf"})
    with pytest.raises(SystemExit, match="no provider"):
        asb_build(tmp_path, monkeypatch, books={k: v for k, v in ASB.items() if k != "provider"})


def test_a_set_book_id_may_not_clash_with_another_item(tmp_path, monkeypatch):
    books = {**ASB, "books": [{**ASB["books"][0], "id": "african-storybook-en-level-1"}]}
    with pytest.raises(SystemExit, match="duplicate ids"):
        asb_build(tmp_path, monkeypatch, books=books)


def feed_entry(name, flavour="", language="eng", category="", updated="2026-10-01", title=None):
    return f"""
  <entry>
    <id>urn:uuid:{name}-{flavour}-{updated}</id>
    <title>{title or name}</title>
    <updated>{updated}T00:00:00Z</updated>
    <summary>About {name}</summary>
    <language>{language}</language>
    <name>{name}</name>
    <flavour>{flavour}</flavour>
    <category>{category}</category>
    <tags>_ftindex:yes</tags>
    <link rel="http://opds-spec.org/acquisition/open-access" type="application/x-zim"
          href="https://lb.download.kiwix.org/zim/x/{name}_{flavour}_{updated}.zim.meta4" length="1000" />
  </entry>"""


def feed(*entries):
    return '<?xml version="1.0" encoding="UTF-8"?>\n<feed xmlns="http://www.w3.org/2005/Atom">' + "".join(entries) + "\n</feed>"


def meta4_for(url):
    name = url.rsplit("/", 1)[1].removesuffix(".meta4")
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<metalink xmlns="urn:ietf:params:xml:ns:metalink"><file name="{name}"><size>1000</size>
<hash type="sha-256">{"ab" * 32}</hash>
<url priority="1">https://ftpmirror.your.org/pub/kiwix/zim/x/{name}</url></file></metalink>"""


FAMILIES = [
    {"family": "wikipedia", "match": "^wikipedia_", "category": "Reference", "license": "CC BY-SA 4.0"},
    {"family": "stack_exchange", "match": {"kiwixCategory": "stack_exchange"}, "category": "Q&A",
     "license": "CC BY-SA 4.0"},
    {"family": "libretexts", "match": "^libretexts\\.org_", "category": "Science & Math", "license": "CC BY-NC-SA 4.0",
     "nonCommercial": True},
    {"family": "ted", "match": "^ted_", "category": "Other", "license": "CC BY-NC-ND 4.0", "hold": "video"},
    {"family": "devdocs", "match": "^devdocs_", "category": "Programming", "license": None},
]


def feed_fetch(xml, broken=()):
    def fetch(url):
        if url.startswith(cg.OPDS_ENTRIES + "?count=-1"):
            return xml.encode()
        if url.endswith(".meta4"):
            if any(b in url for b in broken):
                raise OSError("connection reset")
            return meta4_for(url).encode()
        raise AssertionError(f"unexpected fetch {url}")
    return fetch


def kiwix(xml, curated_keys=frozenset(), broken=()):
    return cg.kiwix_entries({"languages": ["eng"]}, FAMILIES, cg.kiwix_feed(feed_fetch(xml, broken)), set(curated_keys),
                            feed_fetch(xml, broken), workers=2, sleep=lambda s: None)


def test_kiwix_keeps_licensed_english_families():
    xml = feed(feed_entry("wikipedia_en_physics", "maxi"),
               feed_entry("wikipedia_fr_physique", "maxi", language="fra"),
               feed_entry("wikipedia_mul_x", "maxi", language="fra,eng"),
               feed_entry("tezos.stackexchange.com_en_all", category="stack_exchange"),
               feed_entry("libretexts.org_en_math"),
               feed_entry("ted_en_science"),
               feed_entry("devdocs_en_python"),
               feed_entry("xkcd.com_en_all"))
    packs, report = kiwix(xml)
    by_id = {p["id"]: p for p in packs}
    assert set(by_id) == {"wikipedia_en_physics_maxi", "wikipedia_mul_x_maxi", "tezos.stackexchange.com_en_all",
                          "libretexts.org_en_math"}
    assert by_id["tezos.stackexchange.com_en_all"]["category"] == "Q&A"
    assert by_id["tezos.stackexchange.com_en_all"]["family"] == "stack_exchange"
    assert by_id["libretexts.org_en_math"]["nonCommercial"] is True
    assert "nonCommercial" not in by_id["wikipedia_en_physics_maxi"]
    assert all(p["featured"] is False for p in packs)
    text = "\n".join(report)
    assert "Held back (video): 1\n  ted: 1" in text
    assert "No license found: 1\n  devdocs: 1" in text
    assert "No family-table row: 1\n  xkcd.com: 1" in text


def test_kiwix_copy_replaces_a_title_on_every_flavour_without_featuring_it():
    xml = feed(feed_entry("wikipedia_en_computer", "maxi", title="Equipo"), feed_entry("wikipedia_en_computer", "nopic", title="Equipo"),
               feed_entry("wikipedia_en_physics", "maxi", title="Physics"))
    copy = {"wikipedia_en_computer": {"title": "Informática por Wikipedia", "description": "Sobre informática"}}
    packs, _ = cg.kiwix_entries({"languages": ["eng"], "copy": copy}, FAMILIES, cg.kiwix_feed(feed_fetch(xml)), set(),
                                feed_fetch(xml), workers=2, sleep=lambda s: None)
    by_id = {p["id"]: p for p in packs}
    for flavour in ("maxi", "nopic"):
        assert by_id[f"wikipedia_en_computer_{flavour}"]["title"] == "Informática por Wikipedia"
        assert by_id[f"wikipedia_en_computer_{flavour}"]["description"] == "Sobre informática"
        assert by_id[f"wikipedia_en_computer_{flavour}"]["featured"] is False
    assert by_id["wikipedia_en_physics_maxi"]["title"] == "Physics"


def test_a_renamed_zim_keeps_its_id_and_is_not_withdrawn():
    xml = feed(feed_entry("wikipedia.org_en_physics", "full"))
    renamed = {"wikipedia.org_en_physics_full": "wikipedia_en_physics"}
    families = [{**row, "match": "^wikipedia"} for row in FAMILIES[:1]]
    previous = {"packs": [{"id": "wikipedia_en_physics", "urls": ["https://download.kiwix.org/zim/old.zim"]}]}
    assert cg.withdrawn_packs(cg.kiwix_feed(feed_fetch(xml)), previous, renamed=renamed) == ({}, [])
    packs, _ = cg.kiwix_entries({"languages": ["eng"], "renamed": renamed}, families,
                                cg.kiwix_feed(feed_fetch(xml)), set(), feed_fetch(xml), workers=2, sleep=lambda s: None)
    assert [(p["id"], p["zimName"]) for p in packs] == [("wikipedia_en_physics", "wikipedia.org_en_physics")]


def test_kiwix_copy_takes_only_a_title_and_description():
    with pytest.raises(SystemExit):
        cg.kiwix_copy("x", {"category": "Medical"})
    with pytest.raises(SystemExit):
        cg.kiwix_copy("x", {"title": " "})


def test_kiwix_takes_the_newest_snapshot_and_sorts():
    xml = feed(feed_entry("wikipedia_en_b", updated="2026-09-01", title="Beta"),
               feed_entry("wikipedia_en_b", updated="2026-10-01", title="Beta"),
               feed_entry("wikipedia_en_a", title="alpha"),
               feed_entry("serverfault.com_en_all", category="stack_exchange", title="Server Fault"))
    packs, _ = kiwix(xml)
    assert [p["id"] for p in packs] == ["serverfault.com_en_all", "wikipedia_en_a", "wikipedia_en_b"]
    assert packs[2]["snapshotDate"] == "2026-10-01"


def test_kiwix_skips_curated_packs():
    xml = feed(feed_entry("wikipedia_en_top", "nopic"), feed_entry("wikipedia_en_top", "maxi"))
    packs, _ = kiwix(xml, curated_keys={("wikipedia_en_top", "nopic")})
    assert [p["id"] for p in packs] == ["wikipedia_en_top_maxi"]


def test_kiwix_reports_a_pack_that_wont_pin():
    xml = feed(feed_entry("wikipedia_en_a"), feed_entry("wikipedia_en_b"))
    packs, report = kiwix(xml, broken=("wikipedia_en_b",))
    assert [p["id"] for p in packs] == ["wikipedia_en_a"]
    assert "Failed to pin: 1" in "\n".join(report)


def test_kiwix_skips_unsafe_ids():
    packs, report = kiwix(feed(feed_entry("wikipedia_en_a b")))
    assert packs == []
    assert "Unsafe ids: 1" in "\n".join(report)


def test_build_with_kiwix_features_the_curated_rows(tmp_path):
    (tmp_path / "families.json").write_text(json.dumps({"families": FAMILIES}))
    xml = feed(feed_entry("wikipedia_en_top", "nopic"), feed_entry("wikipedia_en_physics", "maxi"),
               feed_entry("ifixit_en_all"))
    curated = {"kiwix": {"languages": ["eng"], "families": "families.json"},
               "packs": [{"name": "wikipedia_en_top", "flavour": "nopic", "category": "Reference",
                          "license": "CC BY-SA 4.0", "title": "Wikipedia: best articles", "description": "Curated"},
                         {"name": "ifixit_en_all", "category": "How-to", "license": "CC BY-NC-SA 3.0",
                          "nonCommercial": True}],
               "models": [], "presets": []}
    report = []
    catalog = cg.build(curated, feed_fetch(xml), report=report, root=tmp_path)
    packs = catalog["packs"]
    assert [p["id"] for p in packs] == ["wikipedia_en_top_nopic", "ifixit_en_all", "wikipedia_en_physics_maxi"]
    top, ifixit, physics = packs
    assert top["featured"] and top["family"] == "wikipedia"
    assert top["title"] == "Wikipedia: best articles" and top["description"] == "Curated"
    # A curated pack needs no family-table row of its own.
    assert ifixit["featured"] and ifixit["family"] == "" and ifixit["nonCommercial"]
    assert not physics["featured"] and physics["description"] == "About wikipedia_en_physics"
    assert report and report[0].startswith("Kiwix packs in eng: 3; listed 1, curated 2")


def test_build_with_kiwix_fails_on_a_missing_curated_pack(tmp_path):
    (tmp_path / "families.json").write_text(json.dumps({"families": FAMILIES}))
    curated = {"kiwix": {"languages": ["eng"], "families": "families.json"},
               "packs": [{"name": "wikipedia_en_gone", "category": "Reference", "license": "CC BY-SA 4.0"}],
               "models": [], "presets": []}
    with pytest.raises(SystemExit, match="not in the Kiwix catalog"):
        cg.build(curated, feed_fetch(feed(feed_entry("wikipedia_en_a"))), root=tmp_path)


# --- Plan H1: domains and the readiness tiers ---

DOMAIN_FAMILIES = [
    {"family": "wikipedia", "match": "^wikipedia_en_medicine", "category": "Medical", "license": "CC BY-SA 4.0",
     "domain": "medicine"},
    {"family": "wikipedia", "match": "^wikipedia_", "category": "Reference", "license": "CC BY-SA 4.0",
     "domain": "reference"},
    {"family": "stack_exchange", "match": "^(cooking|gardening)\\.stackexchange\\.com_", "category": "Q&A",
     "license": "CC BY-SA 4.0", "domain": "food"},
    {"family": "stack_exchange", "match": {"kiwixCategory": "stack_exchange"}, "category": "Q&A",
     "license": "CC BY-SA 4.0", "domain": "technology"},
    {"family": "maps", "match": "^maps_", "category": "Maps", "license": "ODbL", "domain": "maps"},
    {"family": "xkcd.com", "match": "^xkcd\\.com_", "category": "Literature & Drama", "license": "CC BY-NC 2.5",
     "nonCommercial": True, "domain": None},
]


def domain_kiwix(xml):
    return cg.kiwix_entries({"languages": ["eng"]}, DOMAIN_FAMILIES, cg.kiwix_feed(feed_fetch(xml)), set(),
                            feed_fetch(xml), workers=2, sleep=lambda s: None)[0]


def test_pin_carries_the_rows_domain():
    packs = domain_kiwix(feed(feed_entry("wikipedia_en_physics", "maxi"), feed_entry("xkcd.com_en_all")))
    by_id = {p["id"]: p for p in packs}
    assert by_id["wikipedia_en_physics_maxi"]["domain"] == "reference"
    # A null domain is written blank: the pack counts in storage only.
    assert by_id["xkcd.com_en_all"]["domain"] == ""


def test_family_sub_rows_split_a_family_across_domains():
    packs = domain_kiwix(feed(feed_entry("wikipedia_en_medicine", "nopic"), feed_entry("wikipedia_en_top", "nopic")))
    by_id = {p["id"]: p for p in packs}
    assert by_id["wikipedia_en_medicine_nopic"]["domain"] == "medicine"
    assert by_id["wikipedia_en_top_nopic"]["domain"] == "reference"
    assert {p["family"] for p in packs} == {"wikipedia"}


def test_stack_exchange_sites_split_by_their_own_rows():
    xml = feed(feed_entry("cooking.stackexchange.com_en_all", category="stack_exchange"),
               feed_entry("python.stackexchange.com_en_all", category="stack_exchange"))
    packs = domain_kiwix(xml)
    by_id = {p["id"]: p for p in packs}
    assert by_id["cooking.stackexchange.com_en_all"]["domain"] == "food"
    assert by_id["python.stackexchange.com_en_all"]["domain"] == "technology"
    assert {p["family"] for p in packs} == {"stack_exchange"}


THOUGHT_BOOKS = {"releaseDate": "2026-10-17", "collection": "granger-classics", "books": [
    {"id": f"gc-{slug}", "title": title, "author": "", "translator": None, "published": 1600,
     "section": section, "language": "en", "sizeBytes": 10 + i, "sha256": "ab" * 32,
     "urls": [f"https://github.com/nealt9000/Granger/releases/download/classics-2026-10-17/gc-{slug}_2026-10-17.epub"]}
    for i, (slug, title, section) in enumerate([("bible", "Bible", "Scripture & religion"),
                                                 ("republic", "Republic", "Philosophy"),
                                                 ("hamlet", "Hamlet", "Drama"),
                                                 ("iliad", "Iliad", "Epic & poetry")])]}

READINESS = {"domains": [
    {"id": "medicine", "title": "Medicine & first aid",
     "essential": ["wikipedia_en_medicine_nopic"], "comprehensive": ["wikipedia_en_medicine_nopic"]},
    {"id": "maps", "title": "Maps, places & travel", "essential": ["family:maps"], "comprehensive": []},
    {"id": "reference", "title": "General reference", "essential": ["wikipedia_en_top_nopic"], "comprehensive": []},
    {"id": "literature", "title": "Literature & the arts", "essential": ["@granger-classics"], "comprehensive": []},
    {"id": "thought", "title": "Religion, philosophy & history", "essential": ["@granger-classics"],
     "comprehensive": ["wikipedia_en_top_nopic"]},
]}


def readiness_build(tmp_path, monkeypatch, readiness=READINESS, families=DOMAIN_FAMILIES, books=THOUGHT_BOOKS, onboarding=None,
                    extra=(), languages=("eng",)):
    (tmp_path / "families.json").write_text(json.dumps({"families": families}))
    (tmp_path / "books.json").write_text(json.dumps(books))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    xml = feed(feed_entry("wikipedia_en_medicine", "nopic"), feed_entry("wikipedia_en_top", "nopic"),
               feed_entry("maps_en_france"), feed_entry("maps_en_spain"), *extra)
    curated = {"kiwix": {"languages": list(languages), "families": "families.json"}, "packs": [], "models": [],
               "books": [BOOK_ROW], "presets": [], "readiness": readiness}
    if onboarding is not None:
        curated["onboarding"] = onboarding
    sizes = {b["urls"][0]: b["sizeBytes"] for b in books["books"]}
    return cg.build(curated, feed_fetch(xml), head=lambda url: sizes[url], root=tmp_path)


def test_books_take_their_domain_from_their_category(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch)
    domains = {b["id"]: b["domain"] for b in catalog["books"]}
    assert domains == {"gc-bible": "thought", "gc-republic": "thought", "gc-hamlet": "literature", "gc-iliad": "literature"}


def test_readiness_block_is_written_with_essential_folded_into_comprehensive(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch)
    domains = {d["id"]: d for d in catalog["readiness"]["domains"]}
    assert [d["id"] for d in catalog["readiness"]["domains"]] == ["medicine", "maps", "reference", "literature", "thought"]
    assert domains["maps"]["comprehensive"] == ["family:maps"]
    assert domains["thought"]["comprehensive"] == ["@granger-classics", "wikipedia_en_top_nopic"]
    # Already there: not doubled.
    assert domains["medicine"]["comprehensive"] == ["wikipedia_en_medicine_nopic"]
    assert domains["literature"]["title"] == "Literature & the arts"


def test_readiness_rejects_an_unknown_token(tmp_path, monkeypatch):
    bad = {"domains": [{"id": "maps", "title": "Maps", "essential": ["maps_en_atlantis"], "comprehensive": []}]}
    with pytest.raises(SystemExit, match="maps_en_atlantis"):
        readiness_build(tmp_path, monkeypatch, readiness=bad)
    bad = {"domains": [{"id": "maps", "title": "Maps", "essential": ["family:atlas"], "comprehensive": []}]}
    with pytest.raises(SystemExit, match="family:atlas"):
        readiness_build(tmp_path, monkeypatch, readiness=bad)
    bad = {"domains": [{"id": "maps", "title": "Maps", "essential": ["@lost-books"], "comprehensive": []}]}
    with pytest.raises(SystemExit, match="@lost-books"):
        readiness_build(tmp_path, monkeypatch, readiness=bad)


def test_readiness_rejects_a_pack_with_an_unknown_domain(tmp_path, monkeypatch):
    families = [dict(DOMAIN_FAMILIES[1], domain="encyclopaedia")] + DOMAIN_FAMILIES[2:]
    with pytest.raises(SystemExit, match="encyclopaedia"):
        readiness_build(tmp_path, monkeypatch, families=families)


def test_a_games_pack_is_a_shelf_not_a_readiness_domain(tmp_path, monkeypatch):
    """Plan LB call 9a: "games" is Library's tenth shelf, allowed on a pack though the readiness block doesn't name it."""
    families = [dict(DOMAIN_FAMILIES[1], domain="games")] + DOMAIN_FAMILIES[2:]
    catalog = readiness_build(tmp_path, monkeypatch, families=families)
    assert "games" in {p["domain"] for p in catalog["packs"]}
    assert "games" not in {d["id"] for d in catalog["readiness"]["domains"]}


def test_domains_tags_a_built_catalogs_untagged_packs_from_the_family_table():
    """Plan LB call 9a: `domains` stamps the family table's domain on each untagged pack, matched on its ZIM name."""
    catalog = {"packs": [
        {"id": "a", "zimName": "minecraft.wiki_en_all", "domain": ""},
        {"id": "b", "zimName": "wikimed_en_all", "domain": "medicine"},
        {"id": "c", "zimName": "unknown_en_all", "domain": ""},
    ]}
    families = [{"family": "minecraft.wiki", "match": "^minecraft\\.wiki_", "domain": "games"},
                {"family": "wikimed", "match": "^wikimed_", "domain": "reference"}]
    assert cg.apply_domains(catalog, families) == 1
    assert [p["domain"] for p in catalog["packs"]] == ["games", "medicine", ""]


def test_readiness_rejects_duplicate_or_blank_domain_ids(tmp_path, monkeypatch):
    bad = {"domains": [{"id": "maps", "title": "Maps", "essential": [], "comprehensive": []},
                       {"id": "maps", "title": "Maps again", "essential": [], "comprehensive": []}]}
    with pytest.raises(SystemExit, match="maps"):
        readiness_build(tmp_path, monkeypatch, readiness=bad)


def test_efficient_and_comprehensive_presets_come_from_the_tiers(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch)
    presets = {p["id"]: p for p in catalog["presets"]}
    # The Classics token expands to the domain's own books; family tokens are left out (H3 picks the region).
    assert presets["efficient"]["items"] == ["wikipedia_en_medicine_nopic", "wikipedia_en_top_nopic", "gc-hamlet", "gc-iliad",
                                             "gc-bible", "gc-republic"]
    assert presets["efficient"]["title"] == "Efficient start"
    # A pack listed in two domains' tiers appears once.
    assert presets["comprehensive"]["items"] == ["wikipedia_en_medicine_nopic", "wikipedia_en_top_nopic", "gc-hamlet",
                                                 "gc-iliad", "gc-bible", "gc-republic"]
    assert presets["comprehensive"]["title"] == "Comprehensive library"


CALIBRATED = {"domains": [
    {"id": "medicine", "title": "Medicine & first aid",
     "essential": ["wikipedia_en_medicine_nopic"], "comprehensive": ["wikipedia_en_medicine_maxi"]},
    {"id": "maps", "title": "Maps, places & travel", "essential": ["family:maps"], "comprehensive": []},
    {"id": "reference", "title": "General reference",
     "essential": ["wikipedia_en_top_nopic"], "comprehensive": ["wikipedia_en_top1m_nopic"]},
    {"id": "literature", "title": "Literature & the arts", "essential": [], "comprehensive": []},
    {"id": "thought", "title": "Religion, philosophy & history", "essential": [], "comprehensive": []},
], "contains": {"wikipedia_en_top1m": ["wikipedia_en_top", "wikipedia_en_100"], "wikipedia_en_all": ["wikipedia_en_*"]}}
CALIBRATED_FEED = (feed_entry("wikipedia_en_medicine", "maxi"), feed_entry("wikipedia_en_top1m", "nopic"),
                   feed_entry("wikipedia_en_100"), feed_entry("wikipedia_en_all", "nopic"))


def test_readiness_contains_is_written_and_checked(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch, readiness=CALIBRATED, extra=CALIBRATED_FEED)
    assert catalog["readiness"]["contains"] == CALIBRATED["contains"]
    # A key or a plain value naming no ZIM fails the build; a prefix that matches nothing yet is allowed.
    for contains in ({"wikipedia_en_atlantis": ["wikipedia_en_top"]}, {"wikipedia_en_top1m": ["wikipedia_en_atlantis"]}):
        with pytest.raises(SystemExit, match="wikipedia_en_atlantis"):
            readiness_build(tmp_path, monkeypatch, readiness={**CALIBRATED, "contains": contains}, extra=CALIBRATED_FEED)
    catalog = readiness_build(tmp_path, monkeypatch, readiness={**CALIBRATED, "contains": {"wikipedia_en_top1m": ["nothing_*"]}},
                              extra=CALIBRATED_FEED)
    assert catalog["readiness"]["contains"] == {"wikipedia_en_top1m": ["nothing_*"]}


def test_a_catalog_without_contains_writes_none(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch)
    assert "contains" not in catalog["readiness"]


def test_presets_carry_one_flavour_per_zim(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch, readiness=CALIBRATED, extra=CALIBRATED_FEED)
    presets = {p["id"]: p["items"] for p in catalog["presets"]}
    assert "wikipedia_en_medicine_nopic" in presets["efficient"]
    assert "wikipedia_en_medicine_maxi" not in presets["efficient"]
    assert "wikipedia_en_medicine_maxi" in presets["comprehensive"]
    assert "wikipedia_en_medicine_nopic" not in presets["comprehensive"]


def test_comprehensive_preset_leaves_out_contained_zims(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch, readiness=CALIBRATED, extra=CALIBRATED_FEED)
    presets = {p["id"]: p["items"] for p in catalog["presets"]}
    assert presets["efficient"] == ["wikipedia_en_medicine_nopic", "wikipedia_en_top_nopic"]
    assert presets["comprehensive"] == ["wikipedia_en_medicine_maxi", "wikipedia_en_top1m_nopic"]


def test_tier_sizes_count_each_zim_once_and_leave_out_contained_ones(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch, readiness=CALIBRATED, extra=CALIBRATED_FEED)
    sizes = cg.tier_sizes(catalog)
    # Every feed pack is 1000 bytes: medicine counts one flavour, reference counts Top 1M and not Top.
    assert sizes["medicine"] == (1000, 1000)
    assert sizes["reference"] == (1000, 1000)
    assert sizes["All"] == (2000, 2000)


def test_build_without_a_readiness_block_writes_none(tmp_path, monkeypatch):
    (tmp_path / "families.json").write_text(json.dumps({"families": DOMAIN_FAMILIES}))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    xml = feed(feed_entry("wikipedia_en_top", "nopic"))
    curated = {"kiwix": {"languages": ["eng"], "families": "families.json"}, "packs": [], "models": [], "presets": []}
    catalog = cg.build(curated, feed_fetch(xml), root=tmp_path)
    assert "readiness" not in catalog
    assert {p["id"] for p in catalog["presets"]} == set()


DOMAIN_IDS = ["medicine", "food", "making", "science", "technology", "maps", "reference", "literature", "thought"]


def test_real_family_table_has_a_domain_on_every_row():
    table = json.loads((cg.REPO_ROOT / "tools/catalog-gen/kiwix_families.json").read_text())
    rows = table["families"]
    for row in rows:
        assert "domain" in row, row["family"]
        assert row["domain"] in DOMAIN_IDS or row["domain"] in cg.SHELF_DOMAINS, (row["family"], row["domain"])
    # The first matching row wins, so each family's catch-all comes after its sub-rows.
    for family in ("stack_exchange", "wikipedia", "libretexts.org"):
        same = [r for r in rows if r["family"] == family]
        assert len(same) > 1, family
        catch_all = same[-1]["match"]
        assert isinstance(catch_all, dict) or catch_all.rstrip("_") == f"^{family.replace('.', chr(92) + '.')}", catch_all


# --- Plan H3: the onboarding block ---

ONBOARDING = {"useCases": [
    {"id": "medical", "title": "Medical work", "blurb": "Clinical references.",
     "items": ["wikipedia_en_medicine_nopic", "wikipedia_en_medicine_nopic", "family:maps"]},
    {"id": "faith", "title": "Faith & philosophy", "items": ["@granger-classics", "wikipedia_en_top_nopic"]},
], "regions": {"larger": ["maps_en_france"], "covered": {"maps_en_france": ["Corsica", " Corsica ", ""]}}}


def test_onboarding_block_is_written_with_tokens_checked(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch, onboarding=ONBOARDING)
    block = catalog["onboarding"]
    assert [u["id"] for u in block["useCases"]] == ["medical", "faith"]
    medical = block["useCases"][0]
    assert medical["items"] == ["wikipedia_en_medicine_nopic", "family:maps"]  # de-duplicated, order kept
    assert medical["blurb"] == "Clinical references."
    assert block["useCases"][1]["blurb"] == ""
    assert block["larger"] == ["maps_en_france"]
    assert block["covered"] == {"maps_en_france": ["Corsica"]}


def test_onboarding_rejects_bad_tokens_ids_and_areas(tmp_path, monkeypatch):
    bad = {"useCases": [{"id": "x", "title": "X", "items": ["nope"]}]}
    with pytest.raises(SystemExit, match="onboarding x: unknown item"):
        readiness_build(tmp_path, monkeypatch, onboarding=bad)
    bad = {"useCases": [{"id": "x", "title": "X", "items": ["family:atlas"]}]}
    with pytest.raises(SystemExit, match="unknown family"):
        readiness_build(tmp_path, monkeypatch, onboarding=bad)
    bad = {"useCases": [{"id": "x", "title": "X", "items": []}]}
    with pytest.raises(SystemExit, match="no items"):
        readiness_build(tmp_path, monkeypatch, onboarding=bad)
    bad = {"useCases": [{"id": "x", "title": "X", "items": ["wikipedia_en_top_nopic"]},
                        {"id": "x", "title": "Again", "items": ["wikipedia_en_top_nopic"]}]}
    with pytest.raises(SystemExit, match="duplicate use case"):
        readiness_build(tmp_path, monkeypatch, onboarding=bad)
    bad = {"useCases": [], "regions": {"larger": ["wikipedia_en_top_nopic"]}}
    with pytest.raises(SystemExit, match="not a maps pack"):
        readiness_build(tmp_path, monkeypatch, onboarding=bad)
    bad = {"useCases": [], "regions": {"covered": {"wikipedia_en_top_nopic": ["Nowhere"]}}}
    with pytest.raises(SystemExit, match="regions.covered"):
        readiness_build(tmp_path, monkeypatch, onboarding=bad)


def test_build_without_an_onboarding_block_writes_none(tmp_path, monkeypatch):
    assert "onboarding" not in readiness_build(tmp_path, monkeypatch)


def test_real_curated_onboarding_names_seven_use_cases_and_larger_areas():
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text())
    block = curated["onboarding"]
    assert [u["id"] for u in block["useCases"]] == ["offgrid", "travel", "study", "build", "medical", "software", "faith"]
    for u in block["useCases"]:
        assert u["title"] and u["blurb"] and u["items"], u["id"]
    assert len(block["regions"]["larger"]) >= 7
    assert all(p.startswith("maps_en_") for p in block["regions"]["larger"])
    assert "Puerto Rico" in block["regions"]["covered"]["maps_en_central-america"]


def test_real_curated_tiers_fit_the_target():
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text())
    published = json.loads((cg.REPO_ROOT / "catalog/catalog.json").read_text())
    tokens = [t for d in curated["readiness"]["domains"] for t in d["essential"] + d["comprehensive"]]
    assert "stackoverflow.com_en_all" not in tokens
    assert "contains" in published["readiness"]
    sizes = cg.tier_sizes(published)
    efficient, comprehensive = sizes["All"]
    # With pictures by default (Neal, 2026-10-28): 17.7 / 101.5 GB; the bigger Wiktionary accepted (Neal, 2026-11-09).
    assert efficient < cg.TIER_BUDGETS["en"][0]
    assert comprehensive < cg.TIER_BUDGETS["en"][1]


def test_real_curated_readiness_names_nine_domains_in_order():
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text())
    domains = curated["readiness"]["domains"]
    assert [d["id"] for d in domains] == DOMAIN_IDS
    for d in domains:
        assert d["title"] and d["essential"], d["id"]


# --- Plan R1: search vectors ---

EMB = "e" * 64


def _vcatalog():
    def pack(id, zim, date, sha):
        return {"id": id, "zimName": zim, "snapshotDate": date, "sha256": sha, "sizeBytes": 1000}
    return {
        "models": [{"id": "embeddinggemma", "role": "embedder", "sha256": EMB}],
        "packs": [pack("wikipedia_en_top_nopic", "wikipedia_en_top", "2026-09-14", "a" * 64),
                  pack("wikipedia_en_top_maxi", "wikipedia_en_top", "2026-09-14", "b" * 64),
                  pack("wikipedia_en_top_mini", "wikipedia_en_top", "2026-09-14", "c" * 64),
                  pack("wikipedia_en_knots_maxi", "wikipedia_en_knots", "2026-10-18", "d" * 64)],
        "books": [{"id": "gc-aeneid", "releaseDate": "2026-10-17", "sha256": "f" * 64, "sizeBytes": 500}],
    }


def _descriptor(id, kind, source, size=40, url=None, embedder=EMB):
    return {"id": id, "kind": kind, "fileName": f"{id}_x.gvec", "sizeBytes": size, "sha256": "9" * 64, "count": 3, "dims": 256,
            "dtype": "int8", "chunkerVersion": 1, "embedderSha256": embedder, "sourceSha256": source, "url": url}


def test_vectors_go_on_the_exact_source_and_its_flavours_but_not_mini():
    catalog = _vcatalog()
    used, lines = cg.attach_vectors(catalog, [_descriptor("wikipedia_en_top_nopic", "pack", "a" * 64),
                                              _descriptor("gc-aeneid", "book", "f" * 64)],
                                    release_url="https://github.com/x/releases/download/vectors-1/")
    by_id = {e["id"]: e.get("vectors") for e in catalog["packs"] + catalog["books"]}
    assert by_id["wikipedia_en_top_nopic"]["url"] == "https://github.com/x/releases/download/vectors-1/wikipedia_en_top_nopic_x.gvec"
    assert by_id["wikipedia_en_top_maxi"] == by_id["wikipedia_en_top_nopic"]
    assert by_id["wikipedia_en_top_mini"] is None
    assert by_id["gc-aeneid"] == {"url": "https://github.com/x/releases/download/vectors-1/gc-aeneid_x.gvec", "sha256": "9" * 64,
                                  "sizeBytes": 40, "embedderSha256": EMB, "dims": 256, "dtype": "int8", "chunkerVersion": 1}
    assert [d["id"] for d in used] == ["wikipedia_en_top_nopic", "gc-aeneid"]
    assert lines == []


def test_vectors_of_another_snapshot_are_reported_not_attached():
    catalog = _vcatalog()
    used, lines = cg.attach_vectors(catalog, [_descriptor("wikipedia_en_knots_maxi", "pack", "0" * 64, url="https://h/k.gvec")])
    assert used == [] and "vectors" not in catalog["packs"][3]
    assert lines == ["  wikipedia_en_knots_maxi: built from wikipedia_en_knots_maxi_x.gvec, but the catalog has 2026-10-18; rebuild it"]


def test_vectors_without_a_url_are_left_out_and_old_ones_replaced():
    catalog = _vcatalog()
    catalog["books"][0]["vectors"] = {"url": "https://old"}
    used, lines = cg.attach_vectors(catalog, [_descriptor("gc-aeneid", "book", "f" * 64)])
    assert used == [] and "vectors" not in catalog["books"][0]
    assert lines == ["  gc-aeneid: no https URL, left out"]


def test_vectors_from_another_embedder_fail():
    with pytest.raises(SystemExit):
        cg.attach_vectors(_vcatalog(), [_descriptor("gc-aeneid", "book", "f" * 64, url="https://h/a.gvec", embedder="0" * 64)])


def test_tier_sizes_count_vectors():
    catalog = {"packs": [{"id": "med", "zimName": "med", "sizeBytes": 1000, "vectors": {"sizeBytes": 50}}], "books": [],
               "readiness": {"domains": [{"id": "medicine", "essential": ["med"], "comprehensive": ["med"]}]}}
    assert cg.tier_sizes(catalog)["medicine"] == (1050, 1050)


def test_the_vectors_command_rewrites_the_catalog_with_a_fresh_date(tmp_path, capsys):
    catalog = _vcatalog() | {"generatedAt": "2026-10-22T00:00:00Z"}
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps(catalog))
    releases = tmp_path / "releases"
    releases.mkdir()
    (releases / "gc-aeneid.json").write_text(json.dumps(_descriptor("gc-aeneid", "book", "f" * 64)))
    cg.main(["vectors", "--releases", str(releases), "--release-url", "https://github.com/x/releases/download/v/", str(path)])
    out = json.loads(path.read_text())
    assert out["generatedAt"] > "2026-10-22T00:00:00Z"
    assert out["books"][0]["vectors"]["url"].endswith("/v/gc-aeneid_x.gvec")
    assert "vectors on 1 entries from 1 files" in capsys.readouterr().out


# --- Plan DL: dead links ---

import http.server
import threading


@pytest.fixture
def link_server():
    """Serves HEAD: /ok and /ok2 answer 200, /moved redirects to /ok, /gone 404s, /withdrawn 410s, /busy 503s."""
    asked = []

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_HEAD(self):
            asked.append(self.path)
            if self.path == "/moved":
                self.send_response(302)
                self.send_header("Location", "/ok")
            else:
                self.send_response({"/ok": 200, "/ok2": 200, "/gone": 404, "/withdrawn": 410}.get(self.path, 503))
            self.send_header("Content-Length", "0")
            self.end_headers()

        def log_message(self, *args):
            pass

    class Server(http.server.ThreadingHTTPServer):
        # check_links asks 16 at once; the default backlog of 5 could refuse one, and the retry changed the counts
        # the tests assert (failed 1 run in 7, 2026-12-18).
        request_queue_size = 64

    server = Server(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{server.server_address[1]}", asked
    server.shutdown()


def _link_catalog(base):
    return {
        "packs": [{"id": "a", "urls": [f"{base}/ok", f"{base}/gone"], "vectors": {"url": f"{base}/moved"}},
                  {"id": "b", "urls": [f"{base}/ok"]}],
        "models": [{"id": "m", "url": f"{base}/withdrawn"}],
        "books": [{"id": "c", "urls": [f"{base}/ok2"]}],
        "voices": [{"id": "v", "url": f"{base}/busy"}],
    }


def test_catalog_urls_lists_every_url_once_mirrors_and_vectors_included():
    assert cg.catalog_urls(_link_catalog("h")) == ["h/ok", "h/gone", "h/moved", "h/withdrawn", "h/ok2", "h/busy"]


def test_check_links_lists_the_dead_and_asks_a_busy_server_again(tmp_path, link_server):
    base, asked = link_server
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps(_link_catalog(base)))
    count, dead = cg.check_links(path, sleep=lambda s: None)
    assert count == 6
    assert sorted(dead) == [(f"{base}/busy", "HTTP 503"), (f"{base}/gone", "HTTP 404"), (f"{base}/withdrawn", "HTTP 410")]
    # 404 and 410 are dead at once; a 503 is asked three times.
    assert asked.count("/gone") == 1 and asked.count("/withdrawn") == 1 and asked.count("/busy") == 3
    assert not cg.links_checked(path)


def test_sign_needs_a_passing_check_of_the_same_file(tmp_path, link_server, capsys):
    base, _ = link_server
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps({"packs": [{"id": "a", "urls": [f"{base}/ok"], "vectors": {"url": f"{base}/moved"}}]}))
    with pytest.raises(SystemExit):
        cg.main(["sign", "--key-hex", RFC_SEED.hex(), str(path)])
    assert not (tmp_path / "catalog.json.sig").exists()

    cg.main(["check-links", str(path)])
    assert "all 2 links answer" in capsys.readouterr().out
    cg.main(["sign", "--key-hex", RFC_SEED.hex(), str(path)])
    assert cg.verify_file(RFC_PUBLIC, path)

    # Changed after the check: sign refuses again.
    path.write_text(json.dumps({"packs": [{"id": "a", "urls": [f"{base}/gone"]}]}))
    with pytest.raises(SystemExit):
        cg.main(["sign", "--key-hex", RFC_SEED.hex(), str(path)])
    with pytest.raises(SystemExit, match="1 of 1 links dead"):
        cg.main(["check-links", str(path)])
    assert "DEAD" in capsys.readouterr().out


# --- Plan GB: Gutenberg packs are named for their subject ---

GUTENBERG_FAMILIES = [
    {"family": "gutenberg", "match": "^gutenberg_", "category": "Literature & Drama", "license": "Public domain (US)",
     "domain": "literature"},
]


def gutenberg_entry(name, summary):
    return feed_entry(name).replace(f"<summary>About {name}</summary>", f"<summary>{summary}</summary>")


def test_gutenberg_packs_are_titled_by_their_subject():
    xml = feed(gutenberg_entry("gutenberg_en_lcc-m", "Music and books on music"),
               gutenberg_entry("gutenberg_en_lcc-pf", "west Germanic languages"),
               gutenberg_entry("gutenberg_en_all", "All books in English from the first producer of free Ebooks"),
               gutenberg_entry("gutenberg_mul_all", "All books in all languages from the first producer of free Ebooks"))
    packs = cg.kiwix_entries({"languages": ["eng"]}, GUTENBERG_FAMILIES, cg.kiwix_feed(feed_fetch(xml)), set(),
                             feed_fetch(xml), workers=2, sleep=lambda s: None)[0]
    by_id = {p["id"]: p for p in packs}
    assert by_id["gutenberg_en_lcc-m"]["title"] == "Music and books on music · Project Gutenberg"
    # The first letter is capitalised; the summary stays the description.
    assert by_id["gutenberg_en_lcc-pf"]["title"] == "West Germanic languages · Project Gutenberg"
    assert by_id["gutenberg_en_lcc-pf"]["description"] == "west Germanic languages"
    assert by_id["gutenberg_en_all"]["title"] == "Every English book · Project Gutenberg"
    assert by_id["gutenberg_mul_all"]["title"] == "Every book, all languages · Project Gutenberg"


def test_a_curated_gutenberg_pack_follows_the_same_rule(tmp_path):
    (tmp_path / "families.json").write_text(json.dumps({"families": GUTENBERG_FAMILIES}))
    xml = feed(gutenberg_entry("gutenberg_en_lcc-b", "Philosophy, psychology, religion"))
    curated = {"kiwix": {"languages": ["eng"], "families": "families.json"},
               "packs": [{"name": "gutenberg_en_lcc-b", "category": "Religion & Philosophy",
                          "license": "Public domain (US)", "title": "Project Gutenberg: Philosophy & Religion"}],
               "models": [], "presets": []}
    (pack,) = cg.build(curated, feed_fetch(xml), root=tmp_path)["packs"]
    assert pack["title"] == "Philosophy, psychology, religion · Project Gutenberg"
    assert pack["category"] == "Religion & Philosophy" and pack["featured"]


def test_gutenberg_title_without_a_summary():
    assert cg.gutenberg_title("gutenberg_en_lcc-x", "  ") == "Project Gutenberg"


def test_real_curated_gutenberg_rows_carry_no_title_of_their_own():
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text(encoding="utf-8"))
    rows = [p for p in curated["packs"] if p.get("name", "").startswith("gutenberg_")]
    assert rows and all("title" not in p for p in rows)


# --- Plan KB: which packs are books, and each pack's flavour ---

BOOK_FAMILIES = GUTENBERG_FAMILIES + [
    {"family": "zimgit-water", "match": "^zimgit-water_", "category": "Survival", "license": "Not stated",
     "domain": "food"},
    {"family": "wikipedia", "match": "^wikipedia_", "category": "Reference", "license": "CC BY-SA 4.0"},
]
CONTENTS = {"gutenberg_en_lcc-pf": "gutenberg2zim-3.0.1", "zimgit-water_en": "nautiluszim 1.1.1",
            "wikipedia_en_medicine": "mwoffliner 2.1.1"}


def test_book_scrapers_mark_a_pack_as_books():
    assert cg.content_of("gutenberg_en_lcc-pf", CONTENTS) == "books"
    assert cg.content_of("zimgit-water_en", CONTENTS) == "books"
    assert cg.content_of("wikipedia_en_medicine", CONTENTS) == ""
    assert cg.content_of("unknown_en_all", CONTENTS) == ""
    assert cg.content_of("zimgit-water_en", None) == ""


def test_bulk_packs_carry_content_and_flavour():
    xml = feed(gutenberg_entry("gutenberg_en_lcc-pf", "West Germanic languages"), feed_entry("zimgit-water_en"),
               feed_entry("wikipedia_en_medicine", "maxi"), feed_entry("wikipedia_en_medicine", "nopic"),
               feed_entry("wikipedia_en_medicine", "mini"), feed_entry("wikipedia_en_medicine", "odd"))
    packs = cg.kiwix_entries({"languages": ["eng"]}, BOOK_FAMILIES, cg.kiwix_feed(feed_fetch(xml)), set(),
                             feed_fetch(xml), workers=2, sleep=lambda s: None, contents=CONTENTS)[0]
    by_id = {p["id"]: p for p in packs}
    assert by_id["gutenberg_en_lcc-pf"]["content"] == "books"
    assert by_id["zimgit-water_en"]["content"] == "books"
    assert by_id["zimgit-water_en"]["flavour"] == ""
    assert by_id["wikipedia_en_medicine_maxi"]["content"] == ""
    assert [by_id[f"wikipedia_en_medicine_{f}"]["flavour"] for f in ("maxi", "nopic", "mini", "odd")] == \
        ["maxi", "nopic", "mini", ""]


def test_the_report_lists_the_book_packs():
    xml = feed(feed_entry("zimgit-water_en"), feed_entry("wikipedia_en_medicine", "maxi"))
    _, report = cg.kiwix_entries({"languages": ["eng"]}, BOOK_FAMILIES, cg.kiwix_feed(feed_fetch(xml)), set(),
                                 feed_fetch(xml), workers=2, sleep=lambda s: None, contents=CONTENTS)
    at = report.index("Book packs (Plan KB): 1")
    assert report[at + 1] == "  zimgit-water_en"


def test_a_curated_pack_takes_its_content_from_the_contents_file(tmp_path):
    (tmp_path / "families.json").write_text(json.dumps({"families": BOOK_FAMILIES}))
    (tmp_path / "contents.json").write_text(json.dumps({"packs": CONTENTS}))
    xml = feed(feed_entry("zimgit-water_en"), feed_entry("wikipedia_en_medicine", "nopic"))
    curated = {"kiwix": {"languages": ["eng"], "families": "families.json", "contents": "contents.json"},
               "packs": [{"name": "zimgit-water_en", "category": "Survival", "license": "Not stated"},
                         {"name": "wikipedia_en_medicine", "flavour": "nopic", "category": "Medical",
                          "license": "CC BY-SA 4.0"}],
               "models": [], "presets": []}
    water, med = cg.build(curated, feed_fetch(xml), root=tmp_path)["packs"]
    assert (water["content"], water["flavour"], water["featured"]) == ("books", "", True)
    assert (med["content"], med["flavour"]) == ("", "nopic")


def test_without_a_contents_file_nothing_is_books(tmp_path):
    (tmp_path / "families.json").write_text(json.dumps({"families": BOOK_FAMILIES}))
    xml = feed(feed_entry("zimgit-water_en"))
    curated = {"kiwix": {"languages": ["eng"], "families": "families.json"}, "packs": [], "models": [], "presets": []}
    (water,) = cg.build(curated, feed_fetch(xml), root=tmp_path)["packs"]
    assert water["content"] == ""


def test_a_release_pack_has_no_content_or_flavour(tmp_path):
    write_descriptor(tmp_path / "rel.json")
    pack = cg.release_entry(RELEASE_ROW, head=lambda url: 123, root=tmp_path)
    assert (pack["content"], pack["flavour"]) == ("", "")


def test_real_pack_contents_name_fifty_one_book_packs():
    contents = cg.load_contents()
    books = sorted(name for name in contents if cg.content_of(name, contents) == "books")
    # 50 English and multilingual, and Project Gutenberg's Spanish pack (Plan L3).
    assert len(books) == 51
    assert "gutenberg_es_all" in books
    assert sum(1 for b in books if b.startswith("gutenberg_")) == 42
    assert sorted(b for b in books if not b.startswith("gutenberg_")) == [
        "prunelle_en_budding-authors", "prunelle_en_draw-your-african-story", "prunelle_en_interactive-books",
        "usda-2015_en", "zimgit-food-preparation_en", "zimgit-knots_en", "zimgit-medicine_en",
        "zimgit-post-disaster_en", "zimgit-water_en"]


def test_real_curated_names_the_contents_file():
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text(encoding="utf-8"))
    assert curated["kiwix"]["contents"] == cg.CONTENTS


# --- Plan WF: Wikipedia as one family ---

SETS = {"sets": {"wikipedia_en": {"title": "Wikipedia", "slices": [
    {"zimName": "wikipedia_en_100", "rank": 1, "label": "100 essential articles", "articles": 100},
    {"zimName": "wikipedia_en_top", "rank": 2, "label": "Best 50,000 articles", "articles": 50002}]}},
    "subjects": {"wikipedia_en_medicine": {"subjectOf": "wikipedia_en", "articles": 72901,
                                           "adds": {"wikipedia_en_100": 1.0, "wikipedia_en_top": 0.955}},
                 "wikipedia_en_ray-charles": {"subjectOf": "wikipedia_en", "articles": 152, "sample": True,
                                              "adds": {"wikipedia_en_top": 0.954}}}}


def _sets_file(tmp_path, sets=SETS):
    path = tmp_path / "pack_sets.json"
    path.write_text(json.dumps(sets))
    return path


def _family_packs():
    def p(zim, flavour, title):
        return {"id": f"{zim}_{flavour}" if flavour else zim, "zimName": zim, "flavour": flavour, "title": title}
    return [p("wikipedia_en_medicine", "nopic", "WikiMed (no pictures)"), p("wikipedia_en_medicine", "maxi", "WikiMed"),
            p("wikipedia_en_medicine", "mini", "WikiMed Medical Encyclopedia"),
            p("wikipedia_en_top", "nopic", "Wikipedia: best articles (no pictures)"),
            p("wikipedia_en_top", "mini", "Best of Wikipedia"), p("wikipedia_en_100", "", "Wikipedia: 100 essential articles"),
            p("wikipedia_en_ray-charles", "maxi", "Ray Charles"), p("wiktionary_en_all", "nopic", "Wiktionary")]


def test_sets_put_rank_label_and_title_on_every_flavour_of_a_slice(tmp_path):
    packs = _family_packs()
    curated = [{"name": "wikipedia_en_medicine", "flavour": "nopic", "title": "WikiMed (no pictures)"},
               {"name": "wikipedia_en_medicine", "flavour": "maxi", "title": "WikiMed"}]
    assert cg.apply_sets(packs, cg.load_sets(_sets_file(tmp_path)), curated) == []
    by = {p["id"]: p for p in packs}
    for i in ("wikipedia_en_top_nopic", "wikipedia_en_top_mini"):
        assert (by[i]["set"], by[i]["setRank"], by[i]["setLabel"], by[i]["articles"]) == (
            "wikipedia_en", 2, "Best 50,000 articles", 50002)
        assert by[i]["title"] == "Wikipedia: Best 50,000 articles"
    assert by["wikipedia_en_100"]["setRank"] == 1 and "subjectOf" not in by["wikipedia_en_100"]
    # A curated pack's flavours all take its base title.
    assert {by[i]["title"] for i in by if i.startswith("wikipedia_en_medicine")} == {"WikiMed"}
    med = by["wikipedia_en_medicine_mini"]
    assert (med["subjectOf"], med["articles"], med["adds"]) == ("wikipedia_en", 72901,
                                                                {"wikipedia_en_100": 1.0, "wikipedia_en_top": 0.955})
    assert "set" not in med and "sample" not in med
    assert by["wikipedia_en_ray-charles_maxi"]["sample"] is True
    assert not any(f in by["wiktionary_en_all_nopic"] for f in cg.SET_FIELDS)


def test_sets_report_a_pack_the_catalog_lacks(tmp_path):
    packs = [p for p in _family_packs() if p["zimName"] != "wikipedia_en_100"]
    assert cg.apply_sets(packs, cg.load_sets(_sets_file(tmp_path))) == ["wikipedia_en_100"]


def test_sets_are_checked_when_loaded(tmp_path):
    bad = json.loads(json.dumps(SETS))
    bad["sets"]["wikipedia_en"]["slices"][1]["rank"] = 3
    with pytest.raises(SystemExit, match="ranks"):
        cg.load_sets(_sets_file(tmp_path, bad))
    bad = json.loads(json.dumps(SETS))
    bad["subjects"]["wikipedia_en_medicine"]["adds"]["wiktionary_en_all"] = 0.5
    with pytest.raises(SystemExit, match="adds to"):
        cg.load_sets(_sets_file(tmp_path, bad))


def test_the_sets_command_rewrites_the_catalog_with_a_fresh_date(tmp_path, capsys):
    catalog = {"formatVersion": 1, "generatedAt": "2026-10-30T17:06:54Z", "packs": _family_packs()}
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps(catalog))
    curated = tmp_path / "curated.json"
    curated.write_text(json.dumps({"packs": [{"name": "wikipedia_en_medicine", "title": "WikiMed (no pictures)"}]}))
    cg.main(["sets", str(path), "--sets", str(_sets_file(tmp_path)), "--curated", str(curated)])
    out = json.loads(path.read_text())
    assert out["generatedAt"] > "2026-10-30T17:06:54Z"
    assert sum(1 for p in out["packs"] if "set" in p) == 3
    assert "3 slice entries, 4 subject entries" in capsys.readouterr().out


L3_SET_FIELDS = ("setTitle", "setDescription", "i18n")


def test_real_pack_sets_load_and_the_published_catalog_carries_them():
    sets = cg.load_sets(HERE / "pack_sets.json")
    catalog = json.loads((HERE.parents[1] / "catalog" / "catalog.json").read_text(encoding="utf-8"))
    packs = json.loads(json.dumps(catalog["packs"]))
    curated = json.loads((HERE / "curated.json").read_text(encoding="utf-8"))
    missing = cg.apply_sets(packs, sets, curated["packs"])
    if any("setTitle" in p for p in catalog["packs"]):
        assert missing == []
    else:
        # The published catalog predates Plan L3: no Spanish packs yet, and no set copy on the slices.
        assert all(name.startswith("wikipedia_es_") for name in missing), missing
        for p in packs:
            for f in L3_SET_FIELDS:
                p.pop(f, None)
    # Applying again changes nothing: the published catalog already has them.
    assert packs == catalog["packs"]


# --- Plan L3: languages ---

def test_bcp47_maps_kiwix_codes_and_keeps_order():
    assert cg.bcp47("eng") == "en"
    assert cg.bcp47("spa") == "es"
    assert cg.bcp47("eng,spa") == "en,es"
    assert cg.bcp47("spa,eng,spa") == "es,en"  # duplicates dropped, order kept
    assert cg.bcp47("mul") == "mul"
    assert cg.bcp47("en") == "en"  # already BCP-47
    assert cg.bcp47("xyz") == "xyz"  # unknown codes pass through
    assert cg.bcp47("") == ""


def test_books_carry_bcp47_languages(tmp_path, monkeypatch):
    books = json.loads(json.dumps(BOOKS))
    books["books"][0]["language"] = "spa"
    (tmp_path / "books.json").write_text(json.dumps(books))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in BOOKS["books"]}
    catalog = cg.build({"packs": [], "models": [], "books": [BOOK_ROW], "presets": []}, fake_fetch(ROUTES),
                       head=lambda url: sizes[url])
    assert [b["language"] for b in catalog["books"]] == ["es", "en"]


def test_kiwix_lists_each_configured_language_and_counts_them_in_the_report():
    xml = feed(feed_entry("wikipedia_en_physics", "maxi"),
               feed_entry("wikipedia_es_physics", "maxi", language="spa"),
               feed_entry("es.stackoverflow.com_mul_all", language="eng,spa", category="stack_exchange"),
               feed_entry("wikipedia_fr_physique", "maxi", language="fra"),
               feed_entry("ted_es_ciencia", language="spa"))
    packs, report = cg.kiwix_entries({"languages": ["eng", "spa"]}, FAMILIES, cg.kiwix_feed(feed_fetch(xml)), set(),
                                     feed_fetch(xml), workers=2, sleep=lambda s: None)
    by_id = {p["id"]: p for p in packs}
    assert set(by_id) == {"wikipedia_en_physics_maxi", "wikipedia_es_physics_maxi", "es.stackoverflow.com_mul_all"}
    assert by_id["wikipedia_es_physics_maxi"]["language"] == "es"
    assert by_id["es.stackoverflow.com_mul_all"]["language"] == "en,es"
    assert report[0] == "Kiwix packs in eng, spa: 4; listed 3, curated 0"
    # A multilingual pack counts in each of its languages.
    assert report[1:3] == ["  en: 2; listed 2, curated 0", "  es: 3; listed 2, curated 0"]


def test_a_rows_flavours_hold_back_its_other_builds():
    families = [{"family": "wiktionary", "match": "^wiktionary_es_all$", "category": "Reference",
                 "license": "CC BY-SA 4.0", "flavours": ["nopic"]},
                {"family": "wiktionary", "match": "^wiktionary_", "category": "Reference", "license": "CC BY-SA 4.0"}]
    xml = feed(feed_entry("wiktionary_es_all", "nopic", language="spa"),
               feed_entry("wiktionary_es_all", language="spa", updated="2025-03-02"),
               feed_entry("wiktionary_en_all"))
    packs, report = cg.kiwix_entries({"languages": ["eng", "spa"]}, families, cg.kiwix_feed(feed_fetch(xml)), set(),
                                     feed_fetch(xml), workers=2, sleep=lambda s: None)
    assert {p["id"] for p in packs} == {"wiktionary_es_all_nopic", "wiktionary_en_all"}
    assert "Held back (flavour): 1\n  wiktionary: 1" in "\n".join(report)


def _real_row(name, flavour=""):
    table = json.loads((cg.REPO_ROOT / "tools/catalog-gen/kiwix_families.json").read_text())["families"]
    return cg.family_of({"name": name, "flavour": flavour, "category": ""}, table)


def test_real_family_table_files_spanish_packs():
    # The Wikipedia subject rows match any language.
    for name, domain in (("wikipedia_es_medicine", "medicine"), ("wikipedia_es_climate-change", "science"),
                         ("wikipedia_es_history", "thought"), ("wikipedia_es_geography", "maps"),
                         ("wikipedia_es_computer", "technology"), ("wikipedia_es_movies", "literature"),
                         ("wikipedia_es_football", "games"), ("wikipedia_es_comics", "games"),
                         ("wikipedia_es_top", "reference"), ("wikipedia_en_medicine", "medicine")):
        assert _real_row(name)["domain"] == domain, name
    assert _real_row("kiwix.ecured_es_all")["hold"] == "licence-nc"
    assert _real_row("marxists.org_es_all")["hold"] == "licence-mixed"
    assert _real_row("kiwix.ecured_es_all")["source"] and _real_row("marxists.org_es_all")["source"]
    # iFixit en español is listed like ifixit_en_all: non-commercial, not held.
    ifixit = _real_row("ifixit_es_all")
    assert ifixit["nonCommercial"] is True and not ifixit["hold"]
    assert _real_row("wiktionary_es_all")["flavours"] == ["nopic"]
    assert "flavours" not in _real_row("wiktionary_en_all")


def test_real_curated_kiwix_languages_are_english_spanish_and_swahili():
    # Swahili packs only, no tiers (Plan E1 item 9, Neal 2026-11-03).
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text())
    assert curated["kiwix"]["languages"] == ["eng", "spa", "swa"]


ES_FEED = (feed_entry("wikipedia_es_medicine", "maxi", language="spa"),
           feed_entry("wikipedia_es_medicine", "nopic", language="spa"),
           feed_entry("wikipedia_es_top", "maxi", language="spa"),
           feed_entry("wikipedia_es_all", "maxi", language="spa"),
           feed_entry("wikipedia_es_history", "maxi", language="spa"))
ES_FAMILIES = [{"family": "wikipedia", "match": "^wikipedia_[a-z]{2,3}_medicine", "category": "Medical",
                "license": "CC BY-SA 4.0", "domain": "medicine"},
               {"family": "wikipedia", "match": "^wikipedia_[a-z]{2,3}_history", "category": "Reference",
                "license": "CC BY-SA 4.0", "domain": "thought"}] + DOMAIN_FAMILIES
ES_READINESS = {"domains": [
    {"id": "medicine", "title": "Medicine & first aid",
     "essential": ["wikipedia_en_medicine_nopic"], "comprehensive": [],
     "i18n": {"es": {"title": "Medicina y primeros auxilios"}},
     "languages": {"es": {"essential": ["wikipedia_es_medicine_maxi"], "comprehensive": ["wikipedia_es_medicine_maxi"]}}},
    {"id": "maps", "title": "Maps, places & travel", "essential": ["family:maps"], "comprehensive": [],
     "languages": {"es": {"essential": [], "comprehensive": []}}},
    {"id": "reference", "title": "General reference", "essential": ["wikipedia_en_top_nopic"], "comprehensive": [],
     "languages": {"es": {"essential": ["wikipedia_es_top_maxi"], "comprehensive": ["wikipedia_es_all_maxi"]}}},
    {"id": "literature", "title": "Literature & the arts", "essential": ["@granger-classics"], "comprehensive": []},
    {"id": "thought", "title": "Religion, philosophy & history", "essential": ["@granger-classics"], "comprehensive": [],
     "languages": {"es": {"comprehensive": ["wikipedia_es_history_maxi"]}}},
], "contains": {"wikipedia_es_all": ["wikipedia_es_*"]}}


def es_build(tmp_path, monkeypatch, readiness=ES_READINESS, onboarding=None):
    return readiness_build(tmp_path, monkeypatch, readiness=readiness, families=ES_FAMILIES, extra=ES_FEED,
                           onboarding=onboarding, languages=("eng", "spa"))


def test_domains_carry_their_lists_per_language(tmp_path, monkeypatch):
    catalog = es_build(tmp_path, monkeypatch)
    domains = {d["id"]: d for d in catalog["readiness"]["domains"]}
    # English stays where it was.
    assert domains["medicine"]["essential"] == ["wikipedia_en_medicine_nopic"]
    assert domains["medicine"]["languages"] == {"es": {"essential": ["wikipedia_es_medicine_maxi"],
                                                       "comprehensive": ["wikipedia_es_medicine_maxi"]}}
    assert domains["medicine"]["i18n"] == {"es": {"title": "Medicina y primeros auxilios"}}
    # Essential folds into comprehensive; a language with nothing in a domain is left off it.
    assert domains["reference"]["languages"]["es"]["comprehensive"] == ["wikipedia_es_top_maxi", "wikipedia_es_all_maxi"]
    assert domains["thought"]["languages"]["es"] == {"essential": [], "comprehensive": ["wikipedia_es_history_maxi"]}
    assert "languages" not in domains["maps"] and "languages" not in domains["literature"]
    assert "i18n" not in domains["maps"]


def test_each_language_gets_its_tier_presets(tmp_path, monkeypatch):
    catalog = es_build(tmp_path, monkeypatch)
    presets = {p["id"]: p for p in catalog["presets"]}
    assert presets["efficient-es"]["items"] == ["wikipedia_es_medicine_maxi", "wikipedia_es_top_maxi"]
    # Everything wikipedia_es_all holds (Top, the subjects) is left out beside it.
    assert presets["comprehensive-es"]["items"] == ["wikipedia_es_all_maxi"]
    assert presets["efficient-es"]["language"] == "es"
    assert presets["efficient-es"]["title"] == "Efficient start"
    assert presets["efficient-es"]["i18n"] == {"es": {"title": "Comienzo eficiente"}}
    assert presets["comprehensive-es"]["i18n"] == {"es": {"title": "Biblioteca completa"}}
    # The English presets keep their ids, items and title, with no language.
    assert presets["efficient"]["items"][:2] == ["wikipedia_en_medicine_nopic", "wikipedia_en_top_nopic"]
    assert "language" not in presets["efficient"]
    assert [p["id"] for p in catalog["presets"]][-4:] == ["efficient", "comprehensive", "efficient-es", "comprehensive-es"]


def test_a_catalog_without_languages_has_only_the_english_presets(tmp_path, monkeypatch):
    catalog = readiness_build(tmp_path, monkeypatch)
    assert [p["id"] for p in catalog["presets"]] == ["granger-classics", "efficient", "comprehensive"]
    assert not any("languages" in d for d in catalog["readiness"]["domains"])


def test_language_lists_are_checked(tmp_path, monkeypatch):
    for languages, match in (({"es": {"essential": ["wikipedia_es_atlantis"]}}, "wikipedia_es_atlantis"),
                             ({"es": {"essential": ["@lost-books"]}}, "@lost-books"),
                             ({"es": {"extra": []}}, "takes lists"),
                             ({"Spanish": {"essential": []}}, "language code"),
                             ({"en": {"essential": []}}, "other than en")):
        bad = {"domains": [{"id": "maps", "title": "Maps", "essential": [], "comprehensive": [], "languages": languages}]}
        with pytest.raises(SystemExit, match=match):
            es_build(tmp_path, monkeypatch, readiness=bad)


def test_i18n_is_checked(tmp_path, monkeypatch):
    for i18n in ({"es": "Mapas"}, {"es": {"title": 3}}, {"es": {"title": " "}}, {"Spanish": {"title": "Mapas"}}, ["es"]):
        bad = {"domains": [{"id": "maps", "title": "Maps", "essential": [], "comprehensive": [], "i18n": i18n}]}
        with pytest.raises(SystemExit, match="i18n"):
            es_build(tmp_path, monkeypatch, readiness=bad)


def test_tier_sizes_per_language(tmp_path, monkeypatch):
    catalog = es_build(tmp_path, monkeypatch)
    es = cg.tier_sizes(catalog, "es")
    # Every feed pack is 1000 bytes; a domain counts its own packs, and "All" drops what wikipedia_es_all holds.
    assert es["medicine"] == (1000, 1000)
    assert es["reference"] == (1000, 1000)  # Top is held by All
    assert es["thought"] == (0, 1000)  # the held subject pack still counts within its own domain
    assert es["maps"] == (0, 0) and es["literature"] == (0, 0)
    assert es["All"] == (2000, 1000)
    assert cg.tier_sizes(catalog) == cg.tier_sizes(catalog, "en")
    assert cg.tier_languages(catalog) == ["en", "es"]


def test_use_cases_carry_items_and_copy_per_language(tmp_path, monkeypatch):
    onboarding = {"useCases": [
        {"id": "medical", "title": "Medical work", "blurb": "Clinical references.",
         "items": ["wikipedia_en_medicine_nopic"],
         "i18n": {"es": {"title": "Trabajo sanitario", "blurb": "Consulta clínica."}},
         "languages": {"es": {"items": ["wikipedia_es_medicine_maxi", "wikipedia_es_medicine_maxi"]}}},
        {"id": "faith", "title": "Faith & philosophy", "items": ["@granger-classics"],
         "languages": {"es": {"items": []}}}]}
    block = es_build(tmp_path, monkeypatch, onboarding=onboarding)["onboarding"]
    medical, faith = block["useCases"]
    assert medical["items"] == ["wikipedia_en_medicine_nopic"]
    assert medical["languages"] == {"es": {"items": ["wikipedia_es_medicine_maxi"]}}
    assert medical["i18n"] == {"es": {"title": "Trabajo sanitario", "blurb": "Consulta clínica."}}
    # No Spanish items: not offered in Spanish.
    assert "languages" not in faith and "i18n" not in faith
    bad = {"useCases": [{"id": "x", "title": "X", "items": ["wikipedia_en_top_nopic"],
                         "languages": {"es": {"items": ["wikipedia_es_atlantis"]}}}]}
    with pytest.raises(SystemExit, match=r"onboarding x \(es\): unknown item"):
        es_build(tmp_path, monkeypatch, onboarding=bad)


def test_presets_and_collections_carry_their_copy(tmp_path, monkeypatch):
    (tmp_path / "books.json").write_text(json.dumps({**BOOKS, "collection": "clasicos-granger"}))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in BOOKS["books"]}
    row = {**BOOK_ROW, "title": "Clásicos Granger: todos los libros", "language": "spa",
           "i18n": {"en": {"title": "Clásicos Granger: all books"}}}
    curated = {"packs": [], "models": [], "books": [row],
               "presets": [{"id": "starter", "title": "Starter", "items": [], "i18n": {"es": {"title": "Para empezar"}}}]}
    presets = {p["id"]: p for p in cg.build(curated, fake_fetch(ROUTES), head=lambda url: sizes[url])["presets"]}
    assert presets["starter"]["i18n"] == {"es": {"title": "Para empezar"}}
    assert presets["clasicos-granger"] == {"id": "clasicos-granger", "title": "Clásicos Granger: todos los libros",
                                           "items": ["gc-hamlet", "gc-macbeth"], "language": "es",
                                           "i18n": {"en": {"title": "Clásicos Granger: all books"}}}
    curated["presets"][0]["i18n"] = {"es": {"title": ""}}
    with pytest.raises(SystemExit, match="preset starter: i18n"):
        cg.build(curated, fake_fetch(ROUTES), head=lambda url: sizes[url])


def test_a_curated_packs_copy_reaches_every_flavour_without_flavour_words(tmp_path):
    packs = _family_packs()
    curated = [{"name": "wikipedia_en_medicine", "flavour": "nopic", "title": "WikiMed (no pictures)",
                "i18n": {"es": {"title": "WikiMed en inglés (no pictures)"}}}]
    cg.apply_sets(packs, cg.load_sets(_sets_file(tmp_path)), curated)
    meds = [p for p in packs if p["zimName"] == "wikipedia_en_medicine"]
    assert {p["i18n"]["es"]["title"] for p in meds} == {"WikiMed en inglés"}
    # pin copies a curated row's i18n onto its own entry.
    p = cg.pack_entry({**CURATED_MED, "i18n": {"es": {"title": "WikiMed"}}}, fake_fetch(ROUTES))
    assert p["i18n"] == {"es": {"title": "WikiMed"}}
    assert "i18n" not in cg.pack_entry(CURATED_MED, fake_fetch(ROUTES))


ES_SETS = {"sets": {"wikipedia_es": {
    "title": "Wikipedia en español", "description": "La enciclopedia libre.",
    "i18n": {"en": {"title": "Wikipedia in Spanish", "description": "The free encyclopedia, in Spanish."}},
    "slices": [{"zimName": "wikipedia_es_top", "rank": 1, "label": "Los 348.000 mejores artículos", "articles": 348403,
                "i18n": {"en": {"label": "Best 348,000 articles"}}},
               {"zimName": "wikipedia_es_all", "rank": 2, "label": "Todo", "articles": 4232639}]}},
    "subjects": {}}


def test_sets_carry_their_copy_onto_every_flavour_of_a_slice(tmp_path):
    packs = [{"id": f"{z}_{f}", "zimName": z, "flavour": f, "title": z}
             for z in ("wikipedia_es_top", "wikipedia_es_all") for f in ("maxi", "nopic")]
    curated = [{"name": "wikipedia_es_top", "flavour": "maxi", "title": "Wikipedia en español: lo mejor",
                "i18n": {"en": {"title": "Spanish Wikipedia: the best"}}}]
    assert cg.apply_sets(packs, cg.load_sets(_sets_file(tmp_path, ES_SETS)), curated) == []
    by = {p["id"]: p for p in packs}
    top = by["wikipedia_es_top_nopic"]
    assert top["title"] == "Wikipedia en español: Los 348.000 mejores artículos"
    assert (top["setTitle"], top["setDescription"]) == ("Wikipedia en español", "La enciclopedia libre.")
    assert top["i18n"] == {"en": {"title": "Wikipedia in Spanish: Best 348,000 articles",
                                  "setLabel": "Best 348,000 articles", "setTitle": "Wikipedia in Spanish",
                                  "setDescription": "The free encyclopedia, in Spanish."}}
    # A slice with no label of its own in a language takes the set's.
    assert by["wikipedia_es_all_maxi"]["i18n"]["en"]["title"] == "Wikipedia in Spanish: Todo"
    bad = json.loads(json.dumps(ES_SETS))
    bad["sets"]["wikipedia_es"]["slices"][0]["i18n"] = {"en": "Best"}
    with pytest.raises(SystemExit, match="i18n"):
        cg.load_sets(_sets_file(tmp_path, bad))


def test_base_title_drops_spanish_flavour_words_too():
    assert cg.base_title("Wikcionario (sin imágenes)") == "Wikcionario"
    assert cg.base_title("WikiMed en español (con imágenes)") == "WikiMed en español"
    assert cg.base_title("WikiMed (no pictures)") == "WikiMed"


def test_real_spanish_wikipedia_is_one_family():
    sets = cg.load_sets(HERE / "pack_sets.json")
    es = sets["sets"]["wikipedia_es"]
    assert [x["zimName"] for x in es["slices"]] == ["wikipedia_es_top", "wikipedia_es_all"]
    assert es["i18n"]["en"]["title"] == "Wikipedia in Spanish"
    assert [x["i18n"]["en"]["label"] for x in es["slices"]] == ["Best 50,000 articles", "Everything"]
    subjects = {k: v for k, v in sets["subjects"].items() if v["subjectOf"] == "wikipedia_es"}
    assert "wikipedia_es_medicine" in subjects and len(subjects) == 14
    assert all(set(v["adds"]) == {"wikipedia_es_top"} for v in subjects.values())
    curated = json.loads((HERE / "curated.json").read_text(encoding="utf-8"))
    assert curated["readiness"]["contains"]["wikipedia_es_all"] == ["wikipedia_es_*"]


def test_real_curated_spanish_tiers_follow_neals_calls():
    curated = json.loads((HERE / "curated.json").read_text(encoding="utf-8"))
    domains = {d["id"]: d for d in curated["readiness"]["domains"]}
    for d in domains.values():
        assert d["i18n"]["es"]["title"], d["id"]
        assert d["languages"]["es"]["essential"] or d["languages"]["es"]["comprehensive"], d["id"]
    es = {k: d["languages"]["es"] for k, d in domains.items()}
    tokens = [t for lists in es.values() for t in lists["essential"] + lists["comprehensive"]]
    assert "es.stackoverflow.com_mul_all" not in tokens  # stays out, as English Stack Overflow does
    assert "ready.gov_es_all" in es["food"]["comprehensive"] and not es["food"]["essential"]  # call 2
    assert "ifixit_es_all" in es["making"]["essential"]  # call 3
    assert "wikipedia_es_all_maxi" in es["reference"]["comprehensive"]  # call 1
    assert not any(t.startswith(("kiwix.ecured", "marxists.org", "khanacademy", "ted_")) for t in tokens)
    for u in curated["onboarding"]["useCases"]:
        assert u["i18n"]["es"]["title"] and u["i18n"]["es"]["blurb"], u["id"]
    featured = {(p["name"], p.get("flavour", "")) for p in curated["packs"]}
    assert {("wikipedia_es_top", "maxi"), ("wikipedia_es_all", "nopic"), ("wiktionary_es_all", "nopic"),
            ("wikipedia_es_medicine", "maxi"), ("wikivoyage_es_all", "maxi")} <= featured


def test_spanish_everything_pack_is_named_in_spanish():
    # Plan L3 Task 10: the same name as the app's GutenbergNames.
    assert cg.gutenberg_title("gutenberg_es_all", "Los libros en español del primer productor") == \
        "Todos los libros en español · Project Gutenberg"


def _tdescriptor(id, source, url=None):
    return {"id": id, "kind": "pack", "fileName": f"{id}_x.gtime", "sizeBytes": 70, "sha256": "8" * 64, "count": 5,
            "format": 1, "lanesVersion": 1, "sourceSha256": source, "url": url}


def test_time_indexes_go_on_the_exact_source_and_every_flavour_mini_included():
    catalog = _vcatalog()
    catalog["packs"][0]["timeIndex"] = {"url": "https://old"}
    used, lines = cg.attach_timeindex(catalog, [_tdescriptor("wikipedia_en_top_maxi", "b" * 64),
                                                _tdescriptor("wikipedia_en_knots_maxi", "0" * 64, url="https://h/k.gtime"),
                                                _tdescriptor("wikipedia_en_x", "a" * 64)],
                                      release_url=None)
    by_id = {p["id"]: p.get("timeIndex") for p in catalog["packs"]}
    # Only the descriptor with a URL of its own and a known source attaches; the rest are reported.
    assert by_id["wikipedia_en_top_maxi"] is None and by_id["wikipedia_en_top_nopic"] is None
    assert lines == ["  wikipedia_en_top_maxi: no https URL, left out",
                     "  wikipedia_en_knots_maxi: built from wikipedia_en_knots_maxi_x.gtime, but the catalog has 2026-10-18; rebuild it",
                     "  wikipedia_en_x: no https URL, left out"]
    used, lines = cg.attach_timeindex(catalog, [_tdescriptor("wikipedia_en_top_maxi", "b" * 64)],
                                      release_url="https://github.com/x/releases/download/timeindex-1/")
    by_id = {p["id"]: p.get("timeIndex") for p in catalog["packs"]}
    index = {"url": "https://github.com/x/releases/download/timeindex-1/wikipedia_en_top_maxi_x.gtime", "sha256": "8" * 64,
             "sizeBytes": 70, "count": 5, "format": 1, "lanesVersion": 1}
    assert by_id["wikipedia_en_top_maxi"] == index
    assert by_id["wikipedia_en_top_nopic"] == index and by_id["wikipedia_en_top_mini"] == index
    assert by_id["wikipedia_en_knots_maxi"] is None
    assert lines == [] and [d["id"] for d in used] == ["wikipedia_en_top_maxi"]


def test_time_index_sizes_and_urls_count():
    catalog = {"packs": [{"id": "med", "zimName": "med", "sizeBytes": 1000, "timeIndex": {"sizeBytes": 7, "url": "https://t/m.gtime"}}],
               "books": [], "readiness": {"domains": [{"id": "medicine", "essential": ["med"], "comprehensive": ["med"]}]}}
    assert cg.tier_sizes(catalog)["medicine"] == (1007, 1007)
    assert "https://t/m.gtime" in cg.catalog_urls(catalog)


def test_the_timeindex_command_rewrites_the_catalog_with_a_fresh_date(tmp_path, capsys):
    catalog = _vcatalog() | {"generatedAt": "2026-10-22T00:00:00Z"}
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps(catalog))
    releases = tmp_path / "releases"
    releases.mkdir()
    (releases / "wikipedia_en_top_maxi.json").write_text(json.dumps(_tdescriptor("wikipedia_en_top_maxi", "b" * 64)))
    cg.main(["timeindex", "--releases", str(releases), "--release-url", "https://github.com/x/releases/download/t/", str(path)])
    out = json.loads(path.read_text())
    assert out["generatedAt"] > "2026-10-22T00:00:00Z"
    assert out["packs"][1]["timeIndex"]["url"].endswith("/t/wikipedia_en_top_maxi_x.gtime")
    assert "time indexes on 3 packs from 1 files" in capsys.readouterr().out


# Plan LL0: sidecars, one descriptor shape for every later kind.
def _sdescriptor(id, source, sidecar="gqid", url=None, kind="pack", sha="9"):
    return {"id": id, "kind": kind, "sidecar": sidecar, "fileName": f"{id}_x.{sidecar}", "sizeBytes": 30,
            "sha256": sha * 64, "schemaVersion": 1, "sourceSha256": source, "url": url}


def test_sidecars_go_on_every_flavour_one_per_kind_and_books_by_exact_file():
    catalog = _vcatalog()
    catalog["packs"][0]["sidecars"] = [{"kind": "gqid", "url": "https://old"}]
    book = {"id": "gc-pride", "sha256": "c" * 64, "sizeBytes": 10}
    catalog["books"] = [book]
    used, lines = cg.attach_sidecars(catalog, [
        _sdescriptor("wikipedia_en_top_maxi", "b" * 64),
        _sdescriptor("wikipedia_en_top_maxi", "b" * 64, sidecar="glink", sha="7"),
        _sdescriptor("wikipedia_en_top_maxi", "b" * 64, sha="6"),       # a second gqid replaces the first
        _sdescriptor("gc-pride", "c" * 64, sidecar="glink", kind="book"),
        _sdescriptor("gc-pride", "d" * 64, sidecar="glink", kind="book"),  # another release: reported
        _sdescriptor("wikipedia_en_gone", "0" * 64, url="https://h/g.gqid"),
    ], release_url="https://github.com/x/releases/download/sidecars-1/")
    by_id = {p["id"]: p.get("sidecars") for p in catalog["packs"]}
    top = by_id["wikipedia_en_top_maxi"]
    assert [(s["kind"], s["sha256"][0]) for s in top] == [("glink", "7"), ("gqid", "6")]
    assert top[1] == {"kind": "gqid", "url": "https://github.com/x/releases/download/sidecars-1/wikipedia_en_top_maxi_x.gqid",
                      "sha256": "6" * 64, "sizeBytes": 30, "schemaVersion": 1}
    assert by_id["wikipedia_en_top_nopic"] == top and by_id["wikipedia_en_top_mini"] == top
    assert by_id["wikipedia_en_knots_maxi"] is None
    assert [s["kind"] for s in book["sidecars"]] == ["glink"]
    assert len(lines) == 2 and all("no longer lists" in l for l in lines)
    assert len(used) == 4


def test_records_go_on_every_pack_built_on_their_qid_index_and_add_no_size():
    # Plan O6: topic records are read online by range; they follow the .gqid they were built from.
    catalog = {"packs": [
        {"id": "top1m_mini", "zimName": "t", "sizeBytes": 100, "sidecars": [{"kind": "gqid", "sha256": "g" * 64, "sizeBytes": 5, "url": "https://s/g"}]},
        {"id": "top1m_maxi", "zimName": "t", "sizeBytes": 200, "sidecars": [{"kind": "gqid", "sha256": "g" * 64, "sizeBytes": 5, "url": "https://s/g"}]},
        {"id": "other", "zimName": "o", "sizeBytes": 10, "records": {"url": "https://old"}},
    ], "books": [], "readiness": {"domains": [{"id": "d", "essential": ["top1m_mini"], "comprehensive": ["top1m_mini"]}]}}
    d = {"id": "top1m_mini", "fileName": "t.grec", "dirFileName": "t.grdir", "sizeBytes": 1000, "dirSizeBytes": 9,
         "dirSha256": "a" * 64, "gqidSha256": "g" * 64, "version": 2}
    gone = dict(d, id="gone", gqidSha256="0" * 64)
    used, lines = cg.attach_records(catalog, [d, gone], release_url="https://github.com/x/releases/download/records-1")
    mini, maxi, other = catalog["packs"]
    assert mini["records"] == {"url": "https://github.com/x/releases/download/records-1/t.grec",
                               "dirUrl": "https://github.com/x/releases/download/records-1/t.grdir",
                               "dirSha256": "a" * 64, "dirSizeBytes": 9, "sizeBytes": 1000, "version": 2}
    assert maxi["records"] == mini["records"]
    assert "records" not in other
    assert used == [d] and len(lines) == 1 and "no longer lists" in lines[0]
    assert cg.tier_sizes(catalog)["d"] == (105, 105)
    urls = cg.catalog_urls(catalog)
    assert "https://github.com/x/releases/download/records-1/t.grec" in urls and "https://github.com/x/releases/download/records-1/t.grdir" in urls


def test_sidecar_sizes_and_urls_count():
    catalog = {"packs": [{"id": "med", "zimName": "med", "sizeBytes": 1000,
                          "sidecars": [{"kind": "gqid", "sizeBytes": 30, "url": "https://s/m.gqid"}]}],
               "books": [], "readiness": {"domains": [{"id": "medicine", "essential": ["med"], "comprehensive": ["med"]}]}}
    assert cg.tier_sizes(catalog)["medicine"] == (1030, 1030)
    assert "https://s/m.gqid" in cg.catalog_urls(catalog)


def test_the_sidecars_command_rewrites_the_catalog_with_a_fresh_date(tmp_path, capsys):
    catalog = _vcatalog() | {"generatedAt": "2026-10-22T00:00:00Z"}
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps(catalog))
    releases = tmp_path / "releases"
    releases.mkdir()
    (releases / "top.gqid.json").write_text(json.dumps(_sdescriptor("wikipedia_en_top_maxi", "b" * 64)))
    cg.main(["sidecars", "--releases", str(releases), "--release-url", "https://github.com/x/releases/download/s/", str(path)])
    out = json.loads(path.read_text())
    assert out["generatedAt"] > "2026-10-22T00:00:00Z"
    assert out["packs"][1]["sidecars"][0]["url"].endswith("/s/wikipedia_en_top_maxi_x.gqid")
    assert "sidecars on 3 entries from 1 files" in capsys.readouterr().out


# Upkeep (2026-11-09): a newer snapshot is taken only when it is safe.
def _pin(pid, zim, snap, sha, **extra):
    return {"id": pid, "zimName": zim, "snapshotDate": snap, "sha256": sha, "sizeBytes": 1, "zimUuid": sha,
            "hasFulltextIndex": True, "urls": [f"https://download.example/{zim}_{snap}.zim"], **extra}


def _status(dead=()):
    return lambda url: 404 if any(d in url for d in dead) else 200


def test_hold_back_keeps_a_pack_whose_new_file_isnt_on_every_mirror_yet():
    previous = {"packs": [_pin("wikt_nopic", "wikt", "2026-08", "old")]}
    packs = [_pin("wikt_nopic", "wikt", "2026-11", "new", title="Kiwix's new title")]
    lines = cg.hold_back(packs, previous, {}, _status(dead=["2026-11"]), sleep=lambda s: None)
    assert packs[0]["sha256"] == "old" and packs[0]["snapshotDate"] == "2026-08" and packs[0]["urls"][0].endswith("2026-08.zim")
    assert packs[0]["title"] == "Kiwix's new title"  # only the pin is kept; copy still refreshes
    assert len(lines) == 1 and "held at 2026-08, not 2026-11" in lines[0]["text"] and "not answering" in lines[0]["text"]
    assert lines[0]["reasons"] == ["mirror"] and lines[0]["held"] and lines[0]["ids"] == ["wikt_nopic"]


def test_hold_back_keeps_every_flavour_until_the_vectors_are_rebuilt():
    vec = {"url": "https://x/v.gvec"}
    previous = {"packs": [_pin("top_nopic", "top", "2026-10", "n1", vectors=vec), _pin("top_maxi", "top", "2026-10", "m1", vectors=vec)]}
    packs = [_pin("top_nopic", "top", "2026-11", "n2"), _pin("top_maxi", "top", "2026-11", "m2")]
    lines = cg.hold_back(packs, previous, {"vectors": {"n1"}}, _status(), sleep=lambda s: None)
    assert [p["sha256"] for p in packs] == ["n1", "m1"]
    assert "would drop its search vectors" in lines[0]["text"] and lines[0]["reasons"] == ["vectors"]
    # once a descriptor is built from the new nopic file, both flavours move
    packs = [_pin("top_nopic", "top", "2026-11", "n2"), _pin("top_maxi", "top", "2026-11", "m2")]
    assert cg.hold_back(packs, previous, {"vectors": {"n2"}}, _status(), sleep=lambda s: None) == []
    assert [p["sha256"] for p in packs] == ["n2", "m2"]


def test_hold_back_checks_the_time_index_too_and_lets_safe_moves_through():
    previous = {"packs": [_pin("wp_maxi", "wp", "2026-10", "a", timeIndex={"url": "u"}), _pin("cook", "cook", "2026-08", "c")]}
    packs = [_pin("wp_maxi", "wp", "2026-11", "b"), _pin("cook", "cook", "2026-11", "d"), _pin("brand_new", "bn", "2026-11", "e")]
    lines = cg.hold_back(packs, previous, {"timeIndex": {"a"}}, _status(), sleep=lambda s: None)
    assert [p["sha256"] for p in packs] == ["a", "d", "e"]
    assert len(lines) == 1 and "time index" in lines[0]["text"] and lines[0]["reasons"] == ["timeIndex"]


def test_hold_back_waits_for_each_sidecar_kind_to_be_rebuilt():
    previous = {"packs": [_pin("wp_maxi", "wp", "2026-10", "a", sidecars=[{"kind": "gqid"}, {"kind": "glink"}])]}
    packs = [_pin("wp_maxi", "wp", "2026-11", "b")]
    lines = cg.hold_back(packs, previous, {"sidecars": {("gqid", "b")}}, _status(), sleep=lambda s: None)
    assert packs[0]["sha256"] == "a" and lines[0]["reasons"] == ["glink"] and "glink sidecar" in lines[0]["text"]
    packs = [_pin("wp_maxi", "wp", "2026-11", "b")]
    assert cg.hold_back(packs, previous, {"sidecars": {("gqid", "b"), ("glink", "b")}}, _status(), sleep=lambda s: None) == []


def test_hold_back_moves_anyway_when_the_previous_file_is_gone_too():
    previous = {"packs": [_pin("xkcd", "xkcd", "2026-08", "old")]}
    packs = [_pin("xkcd", "xkcd", "2026-11", "new")]
    lines = cg.hold_back(packs, previous, {}, _status(dead=["xkcd"]), sleep=lambda s: None)
    assert packs[0]["sha256"] == "new" and "moved to 2026-11 anyway" in lines[0]["text"] and not lines[0]["held"]


def test_sign_reads_the_default_key_file_and_names_it_when_missing(tmp_path, link_server, capsys, monkeypatch):
    base, _ = link_server
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps({"packs": [{"id": "a", "urls": [f"{base}/ok"]}]}))
    cg.main(["check-links", str(path)])
    monkeypatch.setenv("HOME", str(tmp_path))
    with pytest.raises(SystemExit, match="no signing key at .*catalog-signing.key"):
        cg.main(["sign", str(path)])
    key = tmp_path / ".config" / "granger" / "catalog-signing.key"
    key.parent.mkdir(parents=True)
    key.write_text(RFC_SEED.hex() + "\n")
    cg.main(["sign", str(path)])
    assert cg.verify_file(RFC_PUBLIC, path)


def test_book_packs_get_a_shelf_and_other_packs_none():
    """Plan KB2: manifest packs by name, list-carrying book packs by prefix, nothing else."""
    shelves = cg.load_shelves()
    assert cg.shelf_of("irp.fas.org_en_military-medicine", "", shelves) == "manuals"
    assert cg.shelf_of("gutenberg_en_lcc-pr", "books", shelves) == "literature"
    assert cg.shelf_of("prunelle_en_interactive-books", "books", shelves) == "children"
    assert cg.shelf_of("zimgit-water_en", "books", shelves) == "manuals"
    assert cg.shelf_of("wikipedia_en_all", "", shelves) == ""
    assert cg.shelf_of("gutenberg_en_lcc-pr", "", shelves) == ""  # a prefix alone doesn't make a book pack


def test_book_packs_get_a_provider_and_other_packs_none():
    """Plan KB2 review: manifest packs by their own `provider`, list-carrying book packs by `providers` prefix."""
    providers = cg.load_providers()
    assert cg.provider_of("irp.fas.org_en_military-medicine", "", providers) == "Federation of American Scientists"
    assert cg.provider_of("gutenberg_en_lcc-pr", "books", providers) == "Project Gutenberg"
    assert cg.provider_of("zimgit-water_en", "books", providers) == ""  # Kiwix's own: "From Kiwix" alone
    assert cg.provider_of("usda-2015_en", "books", providers) == "USDA"
    assert cg.provider_of("prunelle_en_interactive-books", "books", providers) == "Prunelle"
    assert cg.provider_of("wikipedia_en_all", "", providers) == ""
    assert cg.provider_of("zimgit-water_en", "", providers) == ""  # a prefix alone doesn't make a book pack


def test_stamp_shelves_puts_shelf_and_provider_on_book_packs_and_takes_them_off_the_rest():
    packs = [{"id": "a", "zimName": "irp.fas.org_en_military-medicine", "content": ""},
             {"id": "b", "zimName": "prunelle_en_budding-authors", "content": "books", "shelf": "children"},
             {"id": "c", "zimName": "wikipedia_en_all", "content": "", "shelf": "x", "provider": "y"}]
    changed = cg.stamp_shelves(packs, cg.load_shelves(), cg.load_providers())
    assert changed == 3
    assert (packs[0]["shelf"], packs[0]["provider"]) == ("manuals", "Federation of American Scientists")
    assert (packs[1]["shelf"], packs[1]["provider"]) == ("children", "Prunelle")
    assert "shelf" not in packs[2] and "provider" not in packs[2]
    assert cg.stamp_shelves(packs, cg.load_shelves(), cg.load_providers()) == 0


def test_shelves_command_stamps_providers_in_place(tmp_path):
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps({"generatedAt": "2026-01-01T00:00:00Z", "packs": [
        {"id": "usda-2015_en", "zimName": "usda-2015_en", "content": "books"}]}))
    cg.main(["shelves", str(path)])
    [pack] = json.loads(path.read_text())["packs"]
    assert pack["shelf"] == "manuals" and pack["provider"] == "USDA"


def test_book_packs_get_explore_subjects_and_other_packs_none():
    """Plan KB2 Task 4.8: manifest packs by name, Gutenberg by LCC class, list-carrying book packs by prefix."""
    subjects = cg.load_subjects()
    of = lambda name, content="books": cg.subjects_of(name, content, subjects)
    assert of("irp.fas.org_en_military-medicine", "") == ["health"]
    assert of("survivorlibrary.com_en_all", "") == ["technology", "food", "health"]
    assert of("gutenberg_en_lcc-b") == ["religion"]
    assert of("gutenberg_en_lcc-h") == ["society"] and of("gutenberg_en_lcc-hb") == ["business"]
    assert of("gutenberg_en_lcc-pe") == ["languages", "literature"]
    assert of("gutenberg_en_lcc-pa") == ["literature", "languages"] and of("gutenberg_en_lcc-pr") == ["literature"]
    assert of("gutenberg_en_lcc-s") == ["food", "nature"] and of("gutenberg_en_lcc-g") == ["places"]
    assert of("gutenberg_en_all") == ["literature"] and of("gutenberg_es_all") == ["literature"]
    assert of("zimgit-knots_en") == ["sports"] and of("zimgit-water_en") == ["food", "health"]
    assert of("prunelle_en_interactive-books") == ["literature", "languages"]
    assert of("wikipedia_en_all", "") == [] and of("gutenberg_en_lcc-pr", "") == []
    assert cg.set_subjects("african-storybook-es", subjects) == ["literature", "languages"]


def test_every_configured_subject_is_an_explore_id_and_a_bad_one_fails():
    for _, value in cg.load_subjects()[1]:
        assert set(value) <= set(cg.SUBJECT_IDS)
    with pytest.raises(SystemExit, match="subjects"):
        cg.check_subjects("x", ["cooking"])
    with pytest.raises(SystemExit, match="subjects"):
        cg.check_subjects("x", ["food", "health", "nature", "places"])
    with pytest.raises(SystemExit, match="subjects"):
        cg.check_subjects("x", [])


def test_book_subjects_come_from_the_section():
    assert cg.book_subjects("Novels & stories") == ["literature"]
    assert cg.book_subjects("Scripture & religion") == ["religion"]
    assert cg.book_subjects("Philosophy") == ["religion"]
    assert cg.book_subjects("Historia y crónicas") == ["history"]
    assert cg.book_subjects("Opera libretti") == ["literature", "music"]
    assert cg.book_subjects("Escritura y religión") == ["religion"]
    assert cg.book_subjects("Lecturas para aprender") == ["literature"]


def test_shelves_command_stamps_subjects_on_packs_books_and_sets(tmp_path):
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps({"generatedAt": "2026-01-01T00:00:00Z", "packs": [
        {"id": "usda-2015_en", "zimName": "usda-2015_en", "content": "books"},
        {"id": "wikipedia_en_all", "content": "", "subjects": ["history"]}],
        "books": [{"id": "gc-x", "category": "Drama"}],
        "bookSets": [{"id": "african-storybook-en", "books": [{"id": "asb-1"}]}]}))
    cg.main(["shelves", str(path)])
    catalog = json.loads(path.read_text())
    assert catalog["packs"][0]["subjects"] == ["food"]
    assert catalog["packs"][1]["subjects"] == ["history"]  # another tool's tags stay
    assert catalog["books"][0]["subjects"] == ["literature"]
    assert catalog["bookSets"][0]["subjects"] == ["literature", "languages"]
    assert catalog["bookSets"][0]["books"][0]["subjects"] == ["literature", "languages"]


# Classics volumes (spec 2026-11-21)
VOLUMED = {**BOOKS, "title": "Granger Classics",
           "volumes": [{"id": "drama", "title": "Drama", "i18n": {"es": {"title": "Teatro"}}},
                       {"id": "children", "title": "Children's classics"}],
           "books": [{**BOOKS["books"][0], "volume": "Drama", "volumeId": "drama"},
                     {**BOOKS["books"][1], "id": "gc-alice", "section": "Novels & stories",
                      "volume": "Children's classics", "volumeId": "children"}]}


def volumed_build(tmp_path, monkeypatch, descriptor=VOLUMED, **curated):
    (tmp_path / "books.json").write_text(json.dumps(descriptor))
    monkeypatch.setattr(cg, "REPO_ROOT", tmp_path)
    sizes = {b["urls"][0]: b["sizeBytes"] for b in descriptor["books"]}
    return cg.build({"packs": [], "models": [], "books": [BOOK_ROW], "presets": [], **curated}, fake_fetch(ROUTES),
                    head=lambda url: sizes[url])


def test_a_volumed_book_is_filed_under_its_volume_but_keeps_its_sections_domain_and_subjects(tmp_path, monkeypatch):
    catalog = volumed_build(tmp_path, monkeypatch)
    alice = next(b for b in catalog["books"] if b["id"] == "gc-alice")
    assert alice["category"] == "Children's classics"
    assert alice["domain"] == "literature" and alice["subjects"] == ["literature"]
    assert "volume" not in alice and "volumeId" not in alice


def test_each_volume_gets_a_preset_after_the_collections(tmp_path, monkeypatch):
    catalog = volumed_build(tmp_path, monkeypatch)
    ids = [p["id"] for p in catalog["presets"]]
    assert ids == ["granger-classics", "granger-classics-drama", "granger-classics-children"]
    drama, children = catalog["presets"][1:]
    assert drama == {"id": "granger-classics-drama", "title": "Granger Classics: Drama", "items": ["gc-hamlet"],
                     "setOf": "granger-classics", "i18n": {"es": {"title": "Granger Classics: Teatro"}}}
    assert children["items"] == ["gc-alice"] and "i18n" not in children


def test_a_book_outside_the_volumes_or_an_empty_volume_fails(tmp_path, monkeypatch):
    stray = {**VOLUMED, "books": [VOLUMED["books"][0], {**VOLUMED["books"][1], "volumeId": "nowhere"}]}
    with pytest.raises(SystemExit, match="gc-alice is in no listed volume"):
        volumed_build(tmp_path, monkeypatch, stray)
    empty = {**VOLUMED, "volumes": VOLUMED["volumes"] + [{"id": "poetry", "title": "Epic & poetry"}]}
    with pytest.raises(SystemExit, match="volume 'poetry' holds no books"):
        volumed_build(tmp_path, monkeypatch, empty)


def test_a_volume_token_expands_in_presets_and_use_cases_but_not_readiness(tmp_path, monkeypatch):
    catalog = volumed_build(tmp_path, monkeypatch,
                            presets=[{"id": "starter", "title": "Starter", "items": ["@granger-classics/children"]}],
                            onboarding={"useCases": [{"id": "kids", "title": "Kids", "items": ["@granger-classics/children"],
                                                      "languages": {"es": {"items": ["@granger-classics/drama"]}}}]})
    assert next(p for p in catalog["presets"] if p["id"] == "starter")["items"] == ["gc-alice"]
    kids = catalog["onboarding"]["useCases"][0]
    assert kids["items"] == ["gc-alice"] and kids["languages"]["es"]["items"] == ["gc-hamlet"]
    with pytest.raises(SystemExit, match="unknown volume @granger-classics/poetry"):
        volumed_build(tmp_path, monkeypatch, onboarding={"useCases": [{"id": "k", "title": "K", "items": ["@granger-classics/poetry"]}]})
    with pytest.raises(SystemExit, match="goes in a preset or a use case"):
        cg.check_token("readiness thought", "@granger-classics/drama", set(), set(), set(), {"granger-classics"})


def test_the_real_classics_descriptors_partition_into_their_volumes():
    for name, count in (("granger_classics_books.json", 10), ("clasicos_granger_es_books.json", 8)):
        d = json.loads((cg.REPO_ROOT / "tools/pack-builder/releases" / name).read_text())
        entries = [{"id": b["id"]} for b in d["books"]]
        presets, tokens = cg.volume_presets(d["collection"], {}, d, entries)
        assert len(presets) == count
        assert sorted(i for p in presets for i in p["items"]) == sorted(e["id"] for e in entries)


def test_faith_and_philosophy_takes_the_scripture_and_philosophy_volumes():
    curated = json.loads((cg.REPO_ROOT / "tools/catalog-gen/curated.json").read_text())
    faith = next(u for u in curated["onboarding"]["useCases"] if u["id"] == "faith")
    assert faith["items"][:2] == ["@granger-classics/scripture", "@granger-classics/philosophy"]
    assert faith["languages"]["es"]["items"][:2] == ["@clasicos-granger/ensayo", "@clasicos-granger/historia"]


# Plan TD (2026-12-16): one pack Kiwix relabels or withdraws must not stop the build, or take the pack off phones.
def _kiwix_previous(pid, zim=None, **extra):
    return {"id": pid, "zimName": zim or pid, "title": pid, "category": "Reference", "snapshotDate": "2026-08-20",
            "sha256": "old", "sizeBytes": 1000, "urls": [f"https://download.kiwix.org/zim/x/{pid}_2026-08.zim",
                                                         f"https://ftpmirror.your.org/pub/kiwix/zim/x/{pid}_2026-08.zim"], **extra}


def _build_kiwix(tmp_path, xml, previous, curated_names=(), status=lambda u: 200, scraper=lambda u: "mwoffliner 2.1.1",
                 contents=None, book_sets=(), full=False, **kiwix_row):
    (tmp_path / "contents.json").write_text(json.dumps({"packs": contents or {"wikipedia_en_a": "mwoffliner 2.0.0"}}))
    kiwix_row["contents"] = "contents.json"
    (tmp_path / "families.json").write_text(json.dumps({"families": FAMILIES}))
    curated = {"kiwix": {"languages": ["eng"], "families": "families.json", **kiwix_row},
               "packs": [{"name": n, "category": "Reference", "license": "CC BY-SA 4.0"} for n in curated_names],
               "models": [], "presets": [{"id": "start", "title": "Start", "items": list(curated_names)}]}
    holds, report = [], []
    out = cg.build(curated, feed_fetch(xml), root=tmp_path, previous={"packs": previous, "bookSets": book_sets}, status=status, holds=holds,
                   report=report, scraper=scraper)
    if full:
        return out
    return {p["id"]: p for p in out["packs"]}, holds, "\n".join(report)


def test_a_flavour_kiwix_adds_to_a_known_pack_doesnt_change_its_id(tmp_path):
    xml = feed(feed_entry("wikipedia_en_100", "full"), feed_entry("wikipedia_en_history", "full"))
    packs, holds, _ = _build_kiwix(tmp_path, xml, [_kiwix_previous("wikipedia_en_100"), _kiwix_previous("wikipedia_en_history")],
                                   ["wikipedia_en_100"])
    assert sorted(packs) == ["wikipedia_en_100", "wikipedia_en_history"]  # curated and bulk alike, neither listed twice
    assert packs["wikipedia_en_100"]["urls"][0].endswith("wikipedia_en_100_full_2026-10-01.zim") and holds == []


def test_settle_flavours_leaves_unclear_names_as_kiwix_has_them():
    two = [{"name": "wikipedia_en_x", "flavour": "maxi"}, {"name": "wikipedia_en_x", "flavour": "nopic"}]
    assert cg.settle_flavours(two, {"wikipedia_en_x"}) == two
    new = [{"name": "wikipedia_en_y", "flavour": "full"}]
    assert cg.settle_flavours(new, set()) == new  # a pack no phone knows takes Kiwix's name
    assert cg.settle_flavours(new, {"wikipedia_en_y", "wikipedia_en_y_full"}) == new


def test_a_withdrawn_pack_stays_while_its_file_answers(tmp_path):
    previous = [_kiwix_previous("wikipedia_en_gone"), _kiwix_previous("wikipedia_en_bulk")]
    packs, holds, report = _build_kiwix(tmp_path, feed(feed_entry("wikipedia_en_a")), previous, ["wikipedia_en_gone"],
                                        status=lambda u: 404 if "your.org" in u else 200)
    assert sorted(packs) == ["wikipedia_en_a", "wikipedia_en_bulk", "wikipedia_en_gone"]
    assert packs["wikipedia_en_gone"]["sha256"] == "old"
    assert packs["wikipedia_en_gone"]["urls"] == ["https://download.kiwix.org/zim/x/wikipedia_en_gone_2026-08.zim"]  # the dead mirror goes
    assert [(h["ids"], h["reasons"], h["held"]) for h in holds] == [
        (["wikipedia_en_gone"], ["withdrawn"], True), (["wikipedia_en_bulk"], ["withdrawn"], True)]
    assert "wikipedia_en_bulk: not in Kiwix's catalog; kept at 2026-08-20" in report


def test_a_withdrawn_pack_goes_when_its_file_is_gone_or_neal_drops_it(tmp_path):
    previous = [_kiwix_previous("wikipedia_en_gone"), _kiwix_previous("wikipedia_en_let_go")]
    packs, holds, _ = _build_kiwix(tmp_path, feed(feed_entry("wikipedia_en_a")), previous,
                                   status=lambda u: 404 if "gone" in u else 200, dropped=["wikipedia_en_let_go"])
    assert sorted(packs) == ["wikipedia_en_a"]
    assert [(h["ids"], h["held"]) for h in holds] == [(["wikipedia_en_gone"], False)]


def test_format_of_reads_the_tool_and_its_major_version():
    assert cg.format_of("mwoffliner 2.1.1") == "mwoffliner 2"
    assert cg.format_of("gutenberg2zim-3.0.1") == "gutenberg2zim 3"
    assert cg.format_of("sotoki v3.1.1") == "sotoki 3"
    assert cg.format_of("warc2zim 2.3.1,Browsertrix-Crawler 1.14.1 (with warcio.js 2.4.11),zimit 3.1.3") == "warc2zim 2"
    assert cg.format_of("openzim/phet") == "openzim/phet"
    assert cg.format_of("") == cg.format_of(None) == ""


def test_every_published_scraper_has_a_format():
    for name, scraper in cg.load_contents().items():
        assert bool(cg.format_of(scraper)) == bool(scraper), (name, scraper)


def test_format_check_takes_only_formats_the_app_was_tried_with():
    contents = {"books": "gutenberg2zim-3.0.1", "wiki": "mwoffliner 1.17.5", "top": "mwoffliner 2.0.0", "site": "warc2zim 2.3"}
    check = cg.format_check(contents)
    assert check("wiki", "mwoffliner 2.1.1") is None       # another published pack has it
    assert "mwoffliner 3" in check("wiki", "mwoffliner 3.0.0")
    assert check("books", "papers2zim-1.2.0") == "made by papers2zim 1, not gutenberg2zim 3 (try the app with it first)"
    assert check("books", "warc2zim 2.3.1")                # known, but not for a pack of this tool
    assert check("new", "mwoffliner 2.1.1") is None and check("new", "papers2zim-1.2.0")
    assert check("books", "")
    assert cg.format_check(contents, {"gutenberg2zim": ["papers2zim 1"]})("books", "papers2zim-1.2.0") is None


def test_a_pack_in_a_new_format_waits_and_a_new_pack_in_one_isnt_listed(tmp_path):
    xml = feed(feed_entry("wikipedia_en_a"), feed_entry("wikipedia_en_b"), feed_entry("wikipedia_en_new"))

    def scraper(url):
        if "_b_" in url:
            raise OSError("reset")
        return "papers2zim-1.2.0"
    packs, holds, report = _build_kiwix(tmp_path, xml, [_kiwix_previous("wikipedia_en_a"), _kiwix_previous("wikipedia_en_b")],
                                        scraper=scraper)
    assert {i: p["sha256"] for i, p in packs.items()} == {"wikipedia_en_a": "old", "wikipedia_en_b": "old"}
    assert sorted((h["zim"], h["reasons"], h["from"]) for h in holds) == [
        ("wikipedia_en_a", ["format"], "2026-08-20"), ("wikipedia_en_b", ["format"], "2026-08-20"),
        ("wikipedia_en_new", ["format"], None)]
    assert "made by papers2zim 1, not mwoffliner 2" in report and "couldn't be read (OSError)" in report


def test_a_gutenberg_title_is_its_subject_however_kiwix_words_it():
    assert cg.gutenberg_title("gutenberg_en_lcc-k", "Law") == "Law · Project Gutenberg"
    assert cg.gutenberg_title("gutenberg_en_lcc-k", "Project Gutenberg books: Law") == "Law · Project Gutenberg"


def test_a_build_keeps_a_published_book_set_it_has_no_source_for(tmp_path):
    sets = [{"id": "editions", "books": [{"id": "e1"}], "presets": []}]
    xml = feed(feed_entry("wikipedia_en_a"))
    assert _build_kiwix(tmp_path, xml, [], book_sets=sets, full=True)["bookSets"] == sets
    assert "bookSets" not in _build_kiwix(tmp_path, xml, [], book_sets=sets, full=True, dropped=["editions"])


def test_a_sidecar_without_a_descriptor_stays_while_its_file_does():
    gbooks, gqid = {"kind": "gbooks", "url": "https://x/a.gbooks"}, {"kind": "gqid", "url": "https://x/old.gqid"}
    previous = {"packs": [{"id": "a", "sha256": "1", "sidecars": [gbooks, gqid]}, {"id": "b", "sha256": "1", "sidecars": [gbooks]}]}
    packs = [{"id": "a", "sha256": "1", "sidecars": [{"kind": "gqid", "url": "https://x/new.gqid"}]}, {"id": "b", "sha256": "2"}]
    assert cg.keep_sidecars(packs, previous) == ["  a: gbooks"]
    assert [x["url"] for x in packs[0]["sidecars"]] == ["https://x/new.gqid", "https://x/a.gbooks"]
    assert "sidecars" not in packs[1]


def test_the_repo_has_a_descriptor_for_every_published_sidecar():
    catalog = json.loads((cg.REPO_ROOT / "catalog/catalog.json").read_text(encoding="utf-8"))
    known = {(d["sidecar"], d["sha256"]) for d in cg.vector_descriptors(cg.REPO_ROOT / "tools/sidecar/releases", cg.SIDECAR_KEYS)}
    missing = [(e["id"], s["kind"]) for e in catalog["packs"] + catalog["books"] for s in e.get("sidecars", [])
               if (s["kind"], s["sha256"]) not in known]
    assert not missing, "write their descriptors (tools/bookpacks/attach.py write_descriptors)"


def test_papers2zim_makes_book_packs_of_gutenbergs_only():
    contents = {"gutenberg_en_lcc-v": "papers2zim-1.2.0", "arxiv_en_all": "papers2zim-1.2.0", "gutenberg_en_lcc-k": "gutenberg2zim-3.0.1"}
    assert cg.content_of("gutenberg_en_lcc-v", contents) == "books"
    assert cg.content_of("gutenberg_en_lcc-k", contents) == "books"
    assert cg.content_of("arxiv_en_all", contents) == ""


def test_book_cards_go_on_the_catalog_and_are_link_checked():
    catalog = {"packs": [], "books": [], "models": [{"role": "embedder", "sha256": "e" * 64, "url": "https://m/e"}]}
    d = {"format": 1, "fileName": "book-cards.gvec", "sha256": "a" * 64, "sizeBytes": 10, "textFileName": "book-cards.json",
         "textSha256": "b" * 64, "textSizeBytes": 20, "count": 2, "embedderSha256": "e" * 64}
    cg.attach_cards(catalog, d, "https://github.com/x/releases/download/cards-1/")
    assert catalog["bookCards"] == {
        "format": 1, "url": "https://github.com/x/releases/download/cards-1/book-cards.gvec", "sha256": "a" * 64,
        "sizeBytes": 10, "textUrl": "https://github.com/x/releases/download/cards-1/book-cards.json", "textSha256": "b" * 64,
        "textSizeBytes": 20, "count": 2, "embedder": "e" * 64}
    urls = cg.catalog_urls(catalog)
    assert catalog["bookCards"]["url"] in urls and catalog["bookCards"]["textUrl"] in urls
    with pytest.raises(SystemExit, match="another model"):
        cg.attach_cards(catalog, dict(d, embedderSha256="f" * 64), "https://x")
    with pytest.raises(SystemExit, match="https"):
        cg.attach_cards(catalog, d, "http://x")
    with pytest.raises(SystemExit, match="lacks count"):
        cg.attach_cards(catalog, {k: v for k, v in d.items() if k != "count"}, "https://x")


def test_rooms_go_in_as_they_are_and_only_name_packs_the_catalog_has(tmp_path):
    rooms = {"version": 1, "languages": {}, "also": {"religion.myths": ["mythology"]}}
    (tmp_path / "rooms.json").write_text(json.dumps(rooms))
    catalog = {"packs": [{"id": "mythology"}]}
    cg.attach_rooms(catalog, tmp_path / "rooms.json")
    assert catalog["rooms"] == rooms
    with pytest.raises(SystemExit, match="mythology"):
        cg.attach_rooms({"packs": []}, tmp_path / "rooms.json")
