"""Builds a tiny LibreTexts-style ZIM in mindtouch2zim's layout (Plan LB3), for tools/bookpacks' tests and the phones':

    ~/.venvs/granger-pack/bin/python -I tools/test-zim/make_mindtouch_zim.py OUT_DIR [--gbooks]

Writes OUT_DIR/libretexts-test.zim; with --gbooks also its `.gbooks` manifest (built by tools/bookpacks/build.py), so
the committed pair under testdata/libretexts/ always match (the manifest names the ZIM's sha256).

The layout, as mindtouch2zim 0.1.1 writes it (surveyed on libretexts.org_en_k12_2026-01-16):
- `index.html`, the site's app, and `index/page_<id>` stubs that redirect to `index.html#/<path>`;
- `content/shared.json`: `{rootPagePath, libraryOnlineUrl, pages: [{id, title, path}]}`, the page tree flat in reading order;
- `content/page_content_<id>.json`: `{"htmlBody": "…"}`; pictures under `content/`; MathJax at `mathjax/es5/`.

The tree holds what the builder must tell apart: a shelved book (Algebra, with front and back matter, a sub-subsection,
maths, a picture and links between pages), a top-level book (Economics), a nested book (Photography holds
"Book: Digital Photography Basics (Politzer)"), a page that isn't a book, an Under_Construction book and a Course.
"""
import json
import pathlib
import subprocess
import sys

from libzim.writer import Compression, Creator

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from make_test_zim import Entry  # noqa: E402

PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d4948445200000001000000010806000000"
    "1f15c4890000000d49444154789c63f8cfc0f01f0005000201a5f5b0e40000000049454e44ae426082")

# (id, title, path, body)
PAGES = [
    ("1", "Home", "", "<p>Welcome to the test library.</p>"),
    ("2", "Bookshelves", "Bookshelves", "<p>All the shelves.</p>"),
    ("3", "Mathematics", "Bookshelves/Mathematics", "<p>Mathematics books.</p>"),
    ("10", "Algebra", "Bookshelves/Mathematics/Algebra", "<p>An algebra book.</p>"),
    ("11", "Front Matter", "Bookshelves/Mathematics/Algebra/00:_Front_Matter", "<p>Front.</p>"),
    ("12", "TitlePage", "Bookshelves/Mathematics/Algebra/00:_Front_Matter/01:_TitlePage", "<p>Algebra, the title.</p>"),
    ("13", "1: Real Numbers", "Bookshelves/Mathematics/Algebra/01:_Real_Numbers", "<p>About real numbers.</p>"),
    ("14", "1.1: Integers", "Bookshelves/Mathematics/Algebra/01:_Real_Numbers/1.01:_Integers",
     '<h2>Whole numbers</h2><p>Integers are whole numbers.</p>'
     '<figure><img src="content/test.libretexts.org/files/dot.png" alt="A dot"/><figcaption>A dot</figcaption></figure>'),
    ("15", "1.2: Fractions", "Bookshelves/Mathematics/Algebra/01:_Real_Numbers/1.02:_Fractions",
     r'<p>A fraction is \(\frac{a}{b}\), as in Figure \(\PageIndex{1}\).</p>'),
    ("16", "1.2.1: Mixed numbers", "Bookshelves/Mathematics/Algebra/01:_Real_Numbers/1.02:_Fractions/1.2.01:_Mixed_numbers",
     "<p>A mixed number is a whole number and a fraction.</p>"),
    ("17", "2: Equations", "Bookshelves/Mathematics/Algebra/02:_Equations", "<p>About equations.</p>"),
    ("18", "2.1: Linear equations", "Bookshelves/Mathematics/Algebra/02:_Equations/2.01:_Linear_equations",
     '<p>See <a href="#/Bookshelves/Mathematics/Algebra/01%3A_Real_Numbers/1.01%3A_Integers">integers</a> and '
     '<a href="#/Bookshelves/Economics/01%3A_Basics/1.01%3A_Scarcity">scarcity</a> and '
     '<a href="https://example.org/more">more</a>.</p>'),
    ("19", "Back Matter", "Bookshelves/Mathematics/Algebra/zz:_Back_Matter", "<p>Back.</p>"),
    ("20", "Index", "Bookshelves/Mathematics/Algebra/zz:_Back_Matter/10:_Index", "<p>The index.</p>"),
    ("30", "Economics", "Bookshelves/Economics", "<p>An economics book.</p>"),
    ("31", "Front Matter", "Bookshelves/Economics/00:_Front_Matter", "<p>Front.</p>"),
    ("32", "1: Basics", "Bookshelves/Economics/01:_Basics", "<p>The basics.</p>"),
    ("33", "1.1: Scarcity", "Bookshelves/Economics/01:_Basics/1.01:_Scarcity", "<p>Wants outrun means.</p>"),
    ("40", "Photography", "Bookshelves/Photography", "<p>Photography.</p>"),
    ("41", "Front Matter", "Bookshelves/Photography/00:_Front_Matter", "<p>Front.</p>"),
    ("42", "Book: Digital Photography Basics (Politzer)",
     "Bookshelves/Photography/Book:_Digital_Photography_Basics_(Politzer)", "<p>A photography book.</p>"),
    ("43", "Front Matter", "Bookshelves/Photography/Book:_Digital_Photography_Basics_(Politzer)/00:_Front_Matter",
     "<p>Front.</p>"),
    ("44", "1: Your Camera", "Bookshelves/Photography/Book:_Digital_Photography_Basics_(Politzer)/01:_Your_Camera",
     "<p>Your camera.</p>"),
    ("45", "1.1: Shutter Speed",
     "Bookshelves/Photography/Book:_Digital_Photography_Basics_(Politzer)/01:_Your_Camera/1.01:_Shutter_Speed",
     "<p>Fast and slow.</p>"),
    ("50", "Loose Page", "Bookshelves/Mathematics/Loose_Page", "<p>Not a book.</p>"),
    ("60", "Under Construction", "Under_Construction", "<p>Drafts.</p>"),
    ("61", "Draft Book", "Under_Construction/Draft_Book", "<p>A draft.</p>"),
    ("62", "Front Matter", "Under_Construction/Draft_Book/00:_Front_Matter", "<p>Front.</p>"),
    ("63", "1: Draft", "Under_Construction/Draft_Book/01:_Draft", "<p>Draft chapter.</p>"),
    ("70", "Courses", "Courses", "<p>Courses.</p>"),
    ("71", "Some College", "Courses/Some_College", "<p>A course.</p>"),
    ("72", "Front Matter", "Courses/Some_College/00:_Front_Matter", "<p>Front.</p>"),
    ("73", "1: Week One", "Courses/Some_College/01:_Week_One", "<p>Week one.</p>"),
]


def stub(title, path):
    return (f"<html><head><title>{title}</title><meta http-equiv=\"refresh\" "
            f"content=\"0;URL='../index.html#/{path}'\" /></head><body></body></html>")


def build(out):
    out = pathlib.Path(out)
    out.parent.mkdir(parents=True, exist_ok=True)
    shared = {"logoPath": "content/logo.png", "rootPagePath": "", "libraryOnlineUrl": "https://test.libretexts.org",
              "pages": [{"id": i, "title": t, "path": p} for i, t, p, _ in PAGES]}
    with Creator(str(out)).config_compression(Compression.none) as c:
        c.set_mainpath("index.html")
        c.add_item(Entry("index.html", "Test LibreTexts", "text/html",
                         "<!doctype html><html><head><title>Test LibreTexts</title></head><body><div id=app>"
                         "</div><script src='./assets/index.js'></script></body></html>", True))
        c.add_item(Entry("content/shared.json", "", "application/json", json.dumps(shared), False))
        for i, title, path, body in PAGES:
            html = f'<div mt-section-origin="{path}" class="mt-section" id="section_1">{body}</div>'
            c.add_item(Entry(f"content/page_content_{i}.json", "", "application/json",
                             json.dumps({"htmlBody": html}), False))
            c.add_item(Entry(f"index/page_{i}", title, "text/html", stub(title, path), True))
        c.add_item(Entry("content/test.libretexts.org/files/dot.png", "", "image/png", PNG, False))
        c.add_item(Entry("mathjax/es5/tex-chtml.js", "", "application/javascript",
                         "window.__mathjaxStub = true;", False))
        for name, value in [("Title", "Test LibreTexts"), ("Language", "eng"), ("Creator", "LibreTexts"),
                            ("Publisher", "openZIM"), ("Date", "2026-01-16"), ("Description", "A test library"),
                            ("Name", "libretexts.org_en_test"), ("Scraper", "mindtouch2zim 0.1.1")]:
            c.add_metadata(name, value)
    return out


if __name__ == "__main__":
    folder = pathlib.Path(sys.argv[1])
    zim = build(folder / "libretexts-test.zim")
    if "--gbooks" in sys.argv[2:]:
        repo = pathlib.Path(__file__).resolve().parents[2]
        subprocess.run([sys.executable, "-I", str(repo / "tools/bookpacks/build.py"), "libretexts.org_en_test", str(zim),
                        "--config", str(repo / "tools/bookpacks/testdata/test_packs.json"),
                        "--out", str(folder / "libretexts-test.gbooks")], check=True)
    print(zim)
