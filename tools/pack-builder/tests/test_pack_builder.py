import dataclasses
import hashlib
import json

import pytest
from libzim.reader import Archive

from conftest import fixture
from gutenberg import BRANDING
from manifest import load
from pack_builder import BuildError, build, describe
from sources import FetchError


class FakeSource:
    def __init__(self, failing=None):
        self.failing = failing

    def html(self, book_id):
        if book_id == self.failing:
            raise FetchError(f"book {book_id}: https://mirror.test/{book_id}: 404")
        return fixture("pg-modern.html")


def two_works(tmp_path):
    works = [{"gutenberg": 1342, "slug": "modern-book", "title": "The Modern Book", "author": "A. Writer",
              "translator": None, "published": 1900, "section": "novels"},
             {"gutenberg": 2800, "slug": "koran-rodwell", "title": "The Koran", "author": "",
              "translator": "J. M. Rodwell", "published": 1861, "section": "scripture"}]
    data = {"name": "granger_test", "title": "Granger Test", "language": "eng", "description": "Test pack",
            "sections": [{"id": "scripture", "title": "Scripture & religion"}, {"id": "novels", "title": "Novels"}],
            "works": works}
    path = tmp_path / "manifest.json"
    path.write_text(json.dumps(data))
    return load(path)


def test_build_writes_a_branding_free_zim(tmp_path):
    zim = build(two_works(tmp_path), FakeSource(), tmp_path, "2026-10-16")
    assert zim.name == "granger_test_2026-10-16.zim"
    a = Archive(zim)
    assert a.has_entry_by_path("koran-rodwell/001") and a.has_entry_by_path("modern-book")
    for i in range(a.all_entry_count):
        item = a._get_entry_by_id(i).get_item()
        if item.mimetype.startswith("text/"):
            assert not BRANDING.search(bytes(item.content).decode()), item.path


def test_failed_fetch_names_the_work_and_leaves_no_zim(tmp_path):
    with pytest.raises(BuildError, match=r"^koran-rodwell \(#2800\): ") as caught:
        build(two_works(tmp_path), FakeSource(failing=2800), tmp_path, "2026-10-16")
    assert isinstance(caught.value.__cause__, FetchError)
    assert list(tmp_path.glob("*.zim*")) == []


def test_describe_reports_what_the_catalog_needs(tmp_path):
    zim = build(two_works(tmp_path), FakeSource(), tmp_path, "2026-10-16")
    d = describe(zim, "https://github.com/nealt9000/Granger/releases/download/classics-2026-10-16/" + zim.name)
    assert d["id"] == d["zimName"] == "granger_test"
    assert d["zimUuid"] == str(Archive(zim).uuid) and d["snapshotDate"] == "2026-10-16"
    assert d["sizeBytes"] == zim.stat().st_size and d["sha256"] == hashlib.sha256(zim.read_bytes()).hexdigest()
    assert d["hasFulltextIndex"] is True and d["language"] == "eng" and len(d["urls"]) == 1
    assert d["description"] == "Test pack"


def test_book_without_markers_names_the_work(tmp_path):
    from gutenberg import NotAGutenbergBook

    class NoMarkers(FakeSource):
        def html(self, book_id):
            return fixture("pg-nomarkers.html") if book_id == 1342 else super().html(book_id)

    with pytest.raises(BuildError, match=r"^modern-book \(#1342\): no Project") as caught:
        build(two_works(tmp_path), NoMarkers(), tmp_path, "2026-10-16")
    assert isinstance(caught.value.__cause__, NotAGutenbergBook)


def test_every_page_stays_under_the_page_limit(tmp_path):
    class Big(FakeSource):
        def html(self, book_id):
            css = b"<style>" + b"".join(b".c%d { margin: 0 }\n" % i for i in range(400)) + b"</style>"
            chapters = b"".join(b"<h2>Chapter %d</h2>" % i + b"<p>" + b"word " * 29_900 + b"</p>" for i in range(3))
            return (b"<html><head>" + css + b"</head><body><div id='pg-start-separator'></div>" + chapters
                    + b"<div id='pg-end-separator'></div></body></html>")

    a = Archive(build(two_works(tmp_path), Big(), tmp_path, "2026-10-16"))
    for i in range(a.all_entry_count):
        item = a._get_entry_by_id(i).get_item()
        assert len(bytes(item.content)) <= 150_000, item.path


def test_build_epubs_writes_one_file_per_work(tmp_path):
    from pack_builder import build_epubs
    out = tmp_path / "out"
    out.mkdir()
    files = build_epubs(two_works(tmp_path), FakeSource(), out, "2026-10-17")
    assert sorted(f.name for f in files) == ["gc-koran-rodwell_2026-10-17.epub", "gc-modern-book_2026-10-17.epub"]
    import zipfile
    for f in files:
        names = zipfile.ZipFile(f).namelist()
        assert names[0] == "mimetype" and "OEBPS/content.opf" in names and "OEBPS/c001.xhtml" in names


def test_build_failure_names_the_work(tmp_path, monkeypatch):
    import pack_builder
    from pack_builder import build_epubs

    def boom(*args, **kwargs):
        raise ValueError("no headings")
    monkeypatch.setattr(pack_builder.chapters, "split", boom)
    with pytest.raises(Exception) as caught:
        build_epubs(two_works(tmp_path), FakeSource(), tmp_path, "2026-10-17")
    assert str(caught.value).startswith("modern-book (#1342): ")
    assert "no headings" in str(caught.value)
    assert list(tmp_path.glob("*.epub*")) == []


def test_describe_epubs_hashes_and_lists(tmp_path):
    from pack_builder import build_epubs, describe_epubs
    m = two_works(tmp_path)
    build_epubs(m, FakeSource(), tmp_path, "2026-10-17")
    base = "https://github.com/nealt9000/Granger/releases/download/classics-2026-10-17"
    d = describe_epubs(tmp_path, base, m)
    assert d["releaseDate"] == "2026-10-17" and d["collection"] == "granger-classics"
    by_id = {b["id"]: b for b in d["books"]}
    assert list(by_id) == ["gc-modern-book", "gc-koran-rodwell"]
    koran = by_id["gc-koran-rodwell"]
    path = tmp_path / "gc-koran-rodwell_2026-10-17.epub"
    assert koran["title"] == "The Koran (tr. J. M. Rodwell)" and koran["author"] == ""
    assert koran["translator"] == "J. M. Rodwell" and koran["published"] == 1861
    assert koran["section"] == "Scripture & religion" and koran["language"] == "en"
    assert koran["sizeBytes"] == path.stat().st_size
    assert koran["sha256"] == hashlib.sha256(path.read_bytes()).hexdigest()
    assert koran["urls"] == [f"{base}/gc-koran-rodwell_2026-10-17.epub"]
    assert by_id["gc-modern-book"]["translator"] is None


def test_any_exception_type_is_wrapped_with_the_slug(tmp_path, monkeypatch):
    import pack_builder
    from pack_builder import build_epubs

    def boom(*args, **kwargs):
        raise UnicodeDecodeError("utf-8", b"\xff", 0, 1, "bad")
    monkeypatch.setattr(pack_builder.chapters, "split", boom)
    for builder in (build_epubs, build):
        with pytest.raises(BuildError, match=r"^modern-book \(#1342\): ") as caught:
            builder(two_works(tmp_path), FakeSource(), tmp_path, "2026-10-17")
        assert isinstance(caught.value.__cause__, UnicodeDecodeError)


def test_validate_command_refuses_a_copyrighted_work(tmp_path, monkeypatch, capsys):
    import pack_builder

    class Copyrighted:
        def rdf(self, book_id):
            return fixture("pg-copyrighted.rdf") if book_id == 1342 else fixture("pg2800.rdf")
    monkeypatch.setattr(pack_builder, "GutenbergSource", Copyrighted)
    two_works(tmp_path)
    with pytest.raises(SystemExit) as caught:
        pack_builder.main(["validate", "--manifest", str(tmp_path / "manifest.json")])
    assert caught.value.code == 1
    assert "modern-book (#1342): rights are" in capsys.readouterr().err


class FakeEBible:
    def books(self, ebible_id):
        assert ebible_id == "engtest"
        return [("FRT", "\\id FRT\n\\h Preface\n\\ip Front matter."),
                ("PSA", fixture("psalms-sample.usfm").decode()),
                ("OBA", "\\id OBA\n\\h Obadiah\n\\c 1\n\\p\n\\v 1 The vision of Obadiah.\n")]


def test_ebible_rows_build_through_usfm_and_describe_like_any_book(tmp_path):
    import zipfile
    from pack_builder import build_epubs, describe_epubs
    data = {"name": "granger_test", "title": "Granger Test", "language": "eng", "description": "Test pack",
            "sections": [{"id": "scripture", "title": "Scripture & religion"}],
            "works": [{"source": "ebible", "ebible": "engtest", "slug": "test-bible", "title": "The Test Bible",
                       "author": "", "translator": None, "published": 2000, "section": "scripture",
                       "licence": "https://ebible.test: Public Domain"}]}
    (tmp_path / "manifest.json").write_text(json.dumps(data))
    m = load(tmp_path / "manifest.json")
    out = tmp_path / "out"
    out.mkdir()
    [path] = build_epubs(m, FakeSource(), out, "2026-10-30", FakeEBible())
    z = zipfile.ZipFile(path)
    nav = z.read("OEBPS/nav.xhtml").decode()
    assert ">Psalms<" in nav and ">Obadiah<" in nav and "Preface" not in nav
    page = z.read("OEBPS/c001.xhtml").decode()
    assert 'class="gv"' in page and 'class="v"' in page and "\\" not in page
    assert "https://ebible.org/find/details.php?id=engtest" in z.read("OEBPS/content.opf").decode().lower()
    css = z.read("OEBPS/book.css").decode()
    assert "sup.v" in css and css.count(".gv-l {") == 1  # the verse rules once, from verse.CSS
    d = describe_epubs(out, "https://example.test/classics", m)
    assert d["books"][0]["id"] == "gc-test-bible" and d["books"][0]["title"] == "The Test Bible"


def test_describe_epubs_for_clasicos_carries_prefix_collection_domain_and_learner(tmp_path):
    from pack_builder import build_epubs, describe_epubs
    works = [{"gutenberg": 1342, "slug": "marianela", "title": "Marianela", "author": "Benito Pérez Galdós",
              "translator": None, "published": 1878, "section": "novelas", "learner": True},
             {"gutenberg": 2800, "slug": "nuevo-testamento", "title": "Nuevo Testamento", "author": "",
              "translator": "Casiodoro de Reina", "published": 1909, "section": "escritura"}]
    data = {"name": "clasicos_test", "title": "Clásicos Granger", "language": "spa", "description": "Prueba",
            "collection": "clasicos-granger", "bookIdPrefix": "gc-es-",
            "sections": [{"id": "novelas", "title": "Novelas", "domain": "literature"},
                         {"id": "escritura", "title": "Escritura y religión", "domain": "thought"}],
            "works": works}
    path = tmp_path / "manifest_es.json"
    path.write_text(json.dumps(data))
    m = load(path)
    out = tmp_path / "out"
    out.mkdir()
    files = build_epubs(m, FakeSource(), out, "2026-10-30")
    assert sorted(f.name for f in files) == ["gc-es-marianela_2026-10-30.epub", "gc-es-nuevo-testamento_2026-10-30.epub"]
    d = describe_epubs(out, "https://example.org/r", m)
    assert d["collection"] == "clasicos-granger"
    marianela, nt = d["books"]
    assert marianela["language"] == "es" and marianela["domain"] == "literature" and marianela["learner"] is True
    assert nt["title"] == "Nuevo Testamento (trad. Casiodoro de Reina)" and nt["domain"] == "thought"
    assert "learner" not in nt


def test_describe_epubs_for_english_adds_no_domain_or_learner(tmp_path):
    from pack_builder import build_epubs, describe_epubs
    m = two_works(tmp_path)
    build_epubs(m, FakeSource(), tmp_path, "2026-10-17")
    for book in describe_epubs(tmp_path, "https://example.org/r", m)["books"]:
        assert "domain" not in book and "learner" not in book


class FakeSE:
    def epub(self, se_id):
        import se_fixture
        assert se_id == "a-writer/the-test-play/b-writer"
        return se_fixture.epub()


class FakeWS:
    def __init__(self):
        from test_wikisource import GOV, PAGES, page
        self.pages = dict(PAGES)
        self.pages["11th Amendment"] = page("11th Amendment", "<p>The Judicial power shall not extend.</p>",
                                            ("Template:PD-USGov",), GOV)

    def parse(self, title):
        return self.pages[title]


def test_standard_ebooks_wikisource_and_compiled_rows_build_with_their_sources_in_the_colophon(tmp_path):
    import zipfile
    from pack_builder import build_epubs
    works = [
        {"source": "standardebooks", "se": "a-writer/the-test-play/b-writer", "slug": "test-play",
         "title": "The Test Play", "author": "A. Writer", "translator": "B. Writer", "published": 1929,
         "section": "drama"},
        {"source": "wikisource", "wikisource": "Test Work", "wsSkip": ["Index"], "slug": "test-work",
         "title": "The Test Work", "author": "A. Writer", "translator": None, "published": 1908, "section": "drama"},
        {"source": "compiled", "slug": "test-documents", "title": "Test Documents", "author": "", "translator": None,
         "published": 1787, "section": "drama", "splitAt": "h2", "parts": [
             {"title": "The Modern Book", "gutenberg": 1342},
             {"title": "Amendments", "pages": [
                 {"title": "Amendment XI", "wikisource": "11th Amendment"},
                 {"title": "Amendment XXVII", "html": "<p>No law, varying the compensation.</p>",
                  "licence": "a US government work: https://www.archives.gov/founding-docs/amendments-11-27"}]}]}]
    data = {"name": "granger_test", "title": "Granger Test", "language": "eng", "description": "Test pack",
            "sections": [{"id": "drama", "title": "Drama"}], "works": works}
    (tmp_path / "manifest.json").write_text(json.dumps(data))
    m = load(tmp_path / "manifest.json")
    out = tmp_path / "out"
    out.mkdir()
    play, work, documents = build_epubs(m, FakeSource(), out, "2026-11-09", se=FakeSE(), ws=FakeWS())
    z = zipfile.ZipFile(play)
    pages = "".join(z.read(n).decode() for n in z.namelist() if n[6:7] == "c" and n[7:8].isdigit())
    assert 'class="gd-speech gd-prose gd-run"' in pages and "Standard Ebooks" not in pages and "epub:type=\"z3998" not in pages
    colophon = z.read("OEBPS/colophon.xhtml").decode()
    assert "From Standard Ebooks (https://standardebooks.org/ebooks/a-writer/the-test-play/b-writer)" in colophon
    assert "CC0 1.0" in colophon
    assert "https://standardebooks.org/ebooks/a-writer/the-test-play/b-writer" in z.read("OEBPS/content.opf").decode()
    z = zipfile.ZipFile(work)
    assert "Chapter I: Book I</h2>" in z.read("OEBPS/c001.xhtml").decode()
    assert "From Wikisource (https://en.wikisource.org/wiki/Test_Work)" in z.read("OEBPS/colophon.xhtml").decode()
    z = zipfile.ZipFile(documents)
    nav = z.read("OEBPS/nav.xhtml").decode()
    assert ">The Modern Book<" in nav and ">Amendments<" in nav
    pages = "".join(z.read(n).decode() for n in z.namelist() if n[6:7] == "c" and n[7:8].isdigit())
    assert "Amendment XI</h3>" in pages and "The Judicial power shall not extend." in pages
    assert "No law, varying the compensation." in pages
    colophon = z.read("OEBPS/colophon.xhtml").decode()
    assert "The Modern Book: From Project Gutenberg ebook #1342" in colophon
    assert "Amendments: from 1 Wikisource pages" in colophon and "archives.gov" in colophon


def test_only_builds_the_named_works(tmp_path):
    from pack_builder import build_epubs
    out = tmp_path / "out"
    out.mkdir()
    [path] = build_epubs(two_works(tmp_path), FakeSource(), out, "2026-11-09", only={"koran-rodwell"})
    assert path.name == "gc-koran-rodwell_2026-11-09.epub"


def test_a_trial_build_validates_only_the_volumes_its_works_are_in(tmp_path, monkeypatch):
    import manifest as manifests
    from pack_builder import _validate
    m = two_works(tmp_path)
    m = dataclasses.replace(m, volumes=[("scripture", "Scripture"), ("novels", "Novels")])
    seen = {}
    monkeypatch.setattr(manifests, "validate", lambda m, *args: seen.setdefault("errors", manifests.volume_errors(m)))
    ebible = type("E", (), {"details": None})()
    assert _validate(m, FakeSource(), ebible, only={"koran-rodwell"}) == []


def test_describe_epubs_with_volumes_orders_by_volume_and_lists_them(tmp_path):
    from pack_builder import build_epubs, describe_epubs
    m = two_works(tmp_path)  # modern-book (novels), then koran-rodwell (scripture)
    m = dataclasses.replace(m, volumes=[("scripture", "Scripture & religion"), ("britain", "Novels: Britain & Ireland")],
                            volume_i18n={"britain": {"es": {"title": "Novelas: Gran Bretaña e Irlanda"}}},
                            works=[dataclasses.replace(m.works[0], volume="britain"), m.works[1]])
    build_epubs(m, FakeSource(), tmp_path, "2026-10-17")
    before = {p.name: p.read_bytes() for p in tmp_path.glob("*.epub")}
    d = describe_epubs(tmp_path, "https://example.org/r", m)
    assert [b["id"] for b in d["books"]] == ["gc-koran-rodwell", "gc-modern-book"]
    koran, modern = d["books"]
    assert (koran["volume"], koran["volumeId"], koran["section"]) == ("Scripture & religion", "scripture", "Scripture & religion")
    assert (modern["volume"], modern["volumeId"]) == ("Novels: Britain & Ireland", "britain")
    assert d["title"] == m.title
    assert d["volumes"] == [{"id": "scripture", "title": "Scripture & religion"},
                            {"id": "britain", "title": "Novels: Britain & Ireland",
                             "i18n": {"es": {"title": "Novelas: Gran Bretaña e Irlanda"}}}]
    assert {p.name: p.read_bytes() for p in tmp_path.glob("*.epub")} == before  # described, not rebuilt


def test_describe_epubs_refuses_a_work_outside_the_volumes(tmp_path):
    from pack_builder import build_epubs, describe_epubs
    m = two_works(tmp_path)
    build_epubs(m, FakeSource(), tmp_path, "2026-10-17")
    m = dataclasses.replace(m, volumes=[("scripture", "Scripture & religion")])
    with pytest.raises(SystemExit) as caught:
        describe_epubs(tmp_path, "https://example.org/r", m)
    assert "modern-book: not in a listed volume" in str(caught.value)


def test_describe_epubs_without_volumes_is_unchanged(tmp_path):
    from pack_builder import build_epubs, describe_epubs
    m = two_works(tmp_path)
    build_epubs(m, FakeSource(), tmp_path, "2026-10-17")
    d = describe_epubs(tmp_path, "https://example.org/r", m)
    assert set(d) == {"releaseDate", "collection", "books"}
    assert all("volume" not in b and "volumeId" not in b for b in d["books"])
