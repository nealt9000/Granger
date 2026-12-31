"""Cuts one Project Gutenberg Australia or Faded Page HTML book down to the work itself.

Both sites publish proofread, typed texts, mostly of books the US mirror doesn't have. What goes is the site's own
front matter and licence, any transcriber's or production note about the file, images and external links.

A PGA work names the first words to keep (`startsAt`): the site's headers differ from book to book. A Faded Page
book opens with fixed terms of use that end at its "produced by" credit. Either way `endsWith` gives the work's last
words, which must end the cleaned text, so a cut-off or changed source fails the build. A title-page heading naming
the author or translator, the printed "Contents" and a closing "The End" stay as text but stop being headings, so none
becomes a chapter. The sites' <center>, <big> and the like, which EPUB doesn't allow, become styled blocks. `heading`
names a book that has no headings of its own, so its parts aren't listed as front matter.
"""
import re

from bs4 import BeautifulSoup, Comment, Tag

import gutenberg
from gutenberg import CleaningError

SITES = ("pga", "fadedpage")
PGA_START = re.compile(r"END ebook header include")
PGA_END = re.compile(r"ebook footer include")
# Words only the sites' own matter uses; none may be left in a book.
LEFTOVER = re.compile(r"gutenberg\.net\.au|project\s+gutenberg|fadedpage|faded page|distributed proofreaders", re.I)
NOTES = re.compile(r"^\W*transcriber[’'`]?s?\s+notes?\W*$", re.I)
OBSOLETE = {"center": ("div", "text-align:center"), "big": ("span", "font-size:larger"),
            "tt": ("span", "font-family:monospace"), "strike": ("span", "text-decoration:line-through")}
END_MARK = re.compile(r"^\[the end of\b.*\]$", re.I | re.S)


def clean(html: bytes, site: str, starts_at: str | None, ends_with: str, author: str,
          heading: str | None = None, translator: str | None = None) -> gutenberg.Cleaned:
    soup = BeautifulSoup(html, "lxml")
    styles = gutenberg._styles(soup)
    root = soup.body or soup
    if site == "pga":
        _cut_pga_wrapper(soup, root)
    for comment in soup.find_all(string=lambda s: isinstance(s, Comment)):
        comment.extract()
    if site == "pga":
        if not starts_at:
            raise CleaningError("a pga work needs startsAt")
        gutenberg._drop_before(_marker_before(soup, _block_starting(root, starts_at)), root)
    else:
        _cut_fadedpage(soup, root)

    for tag in root.find_all(gutenberg.REMOVED_TAGS):
        tag.decompose()
    for link in root.find_all("a", href=True):
        if gutenberg.SCHEME.match(link["href"].strip()) or link["href"].strip().startswith("/"):
            gutenberg.unwrap_link(link)
    gutenberg._drop_leftovers(root)
    for tag in root.find_all(["h1", "h2", "h3", "h4"]):
        words = _flat(tag.get_text(" ")).lower().replace("-", " ")
        names = tuple(n.lower().replace("-", " ") for n in (author, translator) if n)
        if words in ("the end", "contents") or words.startswith(names):
            tag.name = "p"
    for tag in root.find_all(list(OBSOLETE)):
        name, style = OBSOLETE[tag.name]
        tag.name = name
        tag["style"] = f"{style};{tag.get('style', '')}".rstrip(";")

    body = soup.new_tag("div")
    for child in list(root.contents):
        body.append(child.extract())
    if heading:
        title = soup.new_tag("h2")
        title.string = heading
        body.insert(0, title)
    text = _flat(body.get_text())
    left = LEFTOVER.search(text)
    if left:
        raise CleaningError(f"the site's own words are left in the book: {text[max(left.start() - 60, 0):left.end() + 60]!r}")
    if not text.endswith(_flat(ends_with)):
        raise CleaningError(f"the book doesn't end with endsWith {ends_with!r} but with {text[-80:]!r}")
    return gutenberg.Cleaned(body=body, styles=styles, branding_removed=0)


def _flat(text: str) -> str:
    return " ".join(text.split())


def _marker_before(soup: BeautifulSoup, tag: Tag) -> Tag:
    marker = soup.new_tag("span")
    tag.insert_before(marker)
    return marker


def _cut_pga_wrapper(soup: BeautifulSoup, root: Tag) -> None:
    """PGA's banner and footer are each fenced by include comments."""
    start = root.find(string=lambda s: isinstance(s, Comment) and PGA_START.search(s))
    end = root.find(string=lambda s: isinstance(s, Comment) and PGA_END.search(s))
    if start is None or end is None:
        raise CleaningError("no PGA header and footer markers")
    first, last = soup.new_tag("span"), soup.new_tag("span")
    end.insert_before(last)
    start.insert_after(first)
    gutenberg._drop_after(last, root)
    gutenberg._drop_before(first, root)


def _block_starting(root: Tag, words: str) -> Tag:
    """The one block whose text starts with `words`, the innermost where blocks nest."""
    want = _flat(words)
    found = [t for t in root.find_all(gutenberg.BLOCKS) if _flat(t.get_text(" ")).startswith(want)]
    inner = [t for t in found if not any(t is not other and t in other.parents for other in found)]
    if len(inner) != 1:
        raise CleaningError(f"startsAt {words!r} begins {len(inner)} blocks, not one")
    return inner[0]


def _cut_fadedpage(soup: BeautifulSoup, root: Tag) -> None:
    """Everything up to the producers' credit, then the transcriber's notes and the closing "[The end of ...]"."""
    credit = next((p for p in root.find_all("p") if re.match(r"This e-?book was produced by", _flat(p.get_text()), re.I)),
                  None)
    if credit is None:
        raise CleaningError("no Faded Page producers' credit")
    marker = soup.new_tag("span")
    credit.insert_after(marker)
    gutenberg._drop_before(marker, root)
    notes = [t for t in root.find_all(["h1", "h2", "h3", "h4", "p"]) if NOTES.match(_flat(t.get_text()))]
    if len(notes) > 1:
        raise CleaningError(f"{len(notes)} transcriber's notes")
    if notes:
        gutenberg._drop_after(_marker_before(soup, notes[0]), root)
    for p in root.find_all("p"):
        if END_MARK.match(_flat(p.get_text())):
            p.decompose()
