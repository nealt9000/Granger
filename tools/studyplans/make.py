#!/usr/bin/env python3
"""Makes the bundled study-plan files (GRA-209), written to app/src/main/assets/studyplans/.

  python3 -I tools/studyplans/make.py --bibles DIR [--mcheyne mcheyne.imp.txt]

The plans in `plans/` are the source for the tables. M'Cheyne's is rebuilt from `--mcheyne` when given; Granger's own
(`granger-*.json`, GRA-219) are arranged by hand there, with no commentary of our own.
`mcheyne.imp.txt` is src/mcheyne.imp.txt of https://github.com/DavidHaslam/MCheyne-Daily-Bread-SWORD (public domain,
commit 5409338). DIR holds the three Bible EPUBs as the catalog ships them, named `<catalog id>*.epub`.

A plan may also read chapters of a book (GRA-219: Augustine's City of God, two volumes). DIR then holds those EPUBs too,
and `books/<catalog id>.json` says where each of the volume's chapters starts. The philosophy plans (GRA-232) read
Plato and Marcus Aurelius in parts, each found by its opening words, and Aristotle by chapter.

A table says, for one Bible edition, where each chapter starts (file, heading anchor, how far into the file, and the
words there) and where each verse starts that a bundled plan's reading begins at. Run it again when a plan or a Bible
edition changes; BundledPlanTest checks that every passage resolves.
"""
import argparse
import glob
import json
import re
import sys
import zipfile
from pathlib import Path
from xml.etree import ElementTree

OUT = Path(__file__).resolve().parents[2] / "app/src/main/assets/studyplans"

OSIS = (
    "Gen Exod Lev Num Deut Josh Judg Ruth 1Sam 2Sam 1Kgs 2Kgs 1Chr 2Chr Ezra Neh Esth Job Ps Prov Eccl Song Isa Jer "
    "Lam Ezek Dan Hos Joel Amos Obad Jonah Mic Nah Hab Zeph Hag Zech Mal Matt Mark Luke John Acts Rom 1Cor 2Cor Gal "
    "Eph Phil Col 1Thess 2Thess 1Tim 2Tim Titus Phlm Heb Jas 1Pet 2Pet 1John 2John 3John Jude Rev"
).split()

# The World English and Berean headings, in the same order as OSIS (their split files say "Genesis 28–50").
NAMES = (
    "Genesis|Exodus|Leviticus|Numbers|Deuteronomy|Joshua|Judges|Ruth|1 Samuel|2 Samuel|1 Kings|2 Kings|1 Chronicles|"
    "2 Chronicles|Ezra|Nehemiah|Esther|Job|Psalms|Proverbs|Ecclesiastes|Song of Solomon|Isaiah|Jeremiah|Lamentations|"
    "Ezekiel|Daniel|Hosea|Joel|Amos|Obadiah|Jonah|Micah|Nahum|Habakkuk|Zephaniah|Haggai|Zechariah|Malachi|Matthew|"
    "Mark|Luke|John|Acts|Romans|1 Corinthians|2 Corinthians|Galatians|Ephesians|Philippians|Colossians|"
    "1 Thessalonians|2 Thessalonians|1 Timothy|2 Timothy|Titus|Philemon|Hebrews|James|1 Peter|2 Peter|1 John|2 John|"
    "3 John|Jude|Revelation"
).split("|")
BY_NAME = dict(zip(NAMES, OSIS), Song=OSIS[21])

EDITIONS = ("gc-world-english-bible", "gc-berean-standard-bible", "gc-king-james-bible")

# Books read by chapter: catalog id -> the number of its first book.
VOLUMES = {"gc-city-of-god-volume-1": 1, "gc-city-of-god-volume-2": 14}
VOLUME_BOOKS = {"gc-city-of-god-volume-1": 13, "gc-city-of-god-volume-2": 9}

# Books read in parts (GRA-232): catalog id -> passage target -> the first words of the paragraph it starts at.
# The targets number the parts; each passage carries its own label.
OPENINGS = {
    "gc-euthyphro": {"1.1": "PERSONS OF THE DIALOGUE: Socrates, Euthyphro"},
    "gc-apology": {
        "1.1": "How you, O Athenians, have been affected by my accusers",
        "1.2": "There are many reasons why I am not grieved",
    },
    "gc-crito": {"1.1": "PERSONS OF THE DIALOGUE:Socrates, Crito"},
    "gc-phaedo": {
        "1.1": "PERSONS OF THE DIALOGUE:",
        "1.2": "Cebes added: Your favorite doctrine, Socrates",
        "1.3": "All of us, as we afterwards remarked to one another",
        "1.4": "ECHECRATES: Yes, and equally of ourselves",
    },
    "gc-iliad": {
        "9.1": "Achilles answered, “Odysseus, noble son of Laertes, I should give you formal notice",
        "18.1": "She left the cave as she spoke",
    },
    "gc-meditations": {
        "1.1": "From my grandfather Verus",
        "2.1": "Begin the morning by saying to thyself",
        "3.1": "We ought to consider not only that our life is daily wasting away",
        "4.1": "That which rules within, when it is according to nature",
        "5.1": "In the morning when thou risest unwillingly",
        "6.1": "The substance of the universe is obedient",
        "7.1": "What is badness?",
        "8.1": "This reflection also tends to the removal",
        "9.1": "He who acts unjustly acts impiously",
        "10.1": "Wilt thou, then, my soul, never be good",
        "11.1": "These are the properties of the rational soul",
        "12.1": "All those things at which thou wishest to arrive",
    },
}

# Aristotle's Ethics is read by chapter: the books on friendship, and how many chapters each has.
ETHICS = "gc-nicomachean-ethics"
ETHICS_BOOKS = {"Book VIII": (8, 14), "Book IX": (9, 12)}

# Typing errors in the source, each checked against the readings either side of it.
FIXES = {
    "Jer.0": "Jer.50",
    "Hos.": "Hos.5",
    "Ps.119.97-Ps.199.120": "Ps.119.97-Ps.119.120",
    "Deut.28.1-Deut..8.19": "Deut.28.1-Deut.28.19",
    "Isa.10.1-Isa.10-4": "Isa.10.1-Isa.10.4",
    "Ps.119.1-Ps.119-24": "Ps.119.1-Ps.119.24",
    "Ps.78.-Ps.78.37": "Ps.78.1-Ps.78.37",
    "Zech.13.2-Zech..13.9": "Zech.13.2-Zech.13.9",
}

# A right-looking reference that is wrong on its day (the source's own label says Psalms 52).
DAY_FIXES = {("09-10", "Ps.2"): "Ps.52"}

MONTHS = "January February March April May June July August September October November December".split()

REF = re.compile(r"^([1-3]?[A-Za-z]+)\.(\d+)(?:\.(\d+))?(?:-\1\.(\d+)(?:\.(\d+))?)?$")


def parse_ref(ref):
    """(book, chapter, verse or None, end chapter, end verse or None)."""
    m = REF.match(ref)
    if not m or m[1] not in OSIS:
        sys.exit(f"bad reference: {ref}")
    chapter = int(m[2])
    verse = int(m[3]) if m[3] else None
    end_chapter = int(m[4]) if m[4] else chapter
    end_verse = int(m[5]) if m[5] else (verse if not m[4] else None)
    return m[1], chapter, verse, end_chapter, end_verse


def mcheyne(path):
    units = []
    date = None
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        if line.startswith("$$$"):
            key = line[3:]
            date = None if key.endswith(".00") or key == "02.29" else key.replace(".", "-")
            if date:
                units.append({"id": date, "date": date, "section": MONTHS[int(date[:2]) - 1], "passages": []})
            continue
        group = re.match(r"<lb/>(Family|Secret) Reading:", line)
        if not date or not group:
            continue
        for ref in re.findall(r'osisRef="([^"]*)"', line):
            ref = DAY_FIXES.get((date, ref), FIXES.get(ref, ref))
            parse_ref(ref)
            units[-1]["passages"].append({"role": "scripture", "group": group[1].lower(), "bible": ref})
    if len(units) != 365 or len({u["id"] for u in units}) != 365:
        sys.exit(f"expected 365 days, got {len(units)}")
    return {
        "id": "mcheyne-1842",
        "version": 1,
        "subject": "devotion",
        "focus": "bible",
        "title": "M'Cheyne's Bible Reading Calendar",
        "language": "en",
        "author": "Robert Murray M'Cheyne (1842)",
        "source": "https://github.com/DavidHaslam/MCheyne-Daily-Bread-SWORD",
        "rights": "Public domain",
        "throughLine": "The Old Testament once, and the New Testament and Psalms twice, in a year of family and private reading.",
        "schedule": "date",
        "requirements": [{"id": "bible", "kind": "bible", "accepts": list(EDITIONS), "required": True}],
        "units": units,
    }


def local(tag):
    return tag.rsplit("}", 1)[-1]


class Chapter:
    def __init__(self, entry):
        self.entry = entry
        self.verses = {}


def walk(body):
    """The body's textContent, and each element with the offset its text starts at, in document order."""
    text = []
    length = 0
    found = []

    def visit(element):
        nonlocal length
        found.append((element, length))
        if element.text:
            text.append(element.text)
            length += len(element.text)
        for child in element:
            visit(child)
            if child.tail:
                text.append(child.tail)
                length += len(child.tail)

    visit(body)
    return "".join(text), found


def place(href, content, offset):
    """[file, anchor, how far into the file, the words before, the words there]."""
    words = content[offset:offset + 40]
    if content[offset + 40:offset + 41].strip() and " " in words.strip():
        words = words.rsplit(None, 1)[0]  # the reader highlights these words: don't stop inside one
    return [href, "", round(offset / max(len(content), 1), 5), content[max(0, offset - 32):offset], words]


def spine(epub):
    """(zip path, body element) for each document in reading order."""
    with zipfile.ZipFile(epub) as z:
        container = ElementTree.fromstring(z.read("META-INF/container.xml"))
        opf_path = next(e for e in container.iter() if local(e.tag) == "rootfile").get("full-path")
        opf = ElementTree.fromstring(z.read(opf_path))
        base = opf_path.rsplit("/", 1)[0] + "/" if "/" in opf_path else ""
        items = {e.get("id"): e.get("href") for e in opf.iter() if local(e.tag) == "item"}
        for ref in (e for e in opf.iter() if local(e.tag) == "itemref"):
            path = base + items[ref.get("idref")]
            root = ElementTree.fromstring(z.read(path))
            body = next((e for e in root.iter() if local(e.tag) == "body"), None)
            if body is not None:
                yield path, body


def chaptered(epub):
    """World English and Berean: `<h2>Genesis 28–50</h2>`, `<h3 id="c28">`, `<sup class="v">1</sup>`."""
    books = {}
    for href, body in spine(epub):
        content, elements = walk(body)
        book = None
        number = None
        for element, offset in elements:
            tag = local(element.tag)
            if tag == "h2":
                name = re.sub(r"\s+\d+[–-]\d+$", "", "".join(element.itertext()).strip())
                book, number = BY_NAME.get(name), None
            elif book is None:
                continue
            elif tag == "h3" and re.fullmatch(r"c\d+", element.get("id", "")):
                number = int(element.get("id")[1:])
                entry = place(href, content, offset)
                entry[1], entry[3], entry[4] = element.get("id"), "", ""
                books.setdefault(book, {})[number] = Chapter(entry)
            elif tag == "sup" and element.get("class") == "v":
                verses = [int(v) for v in re.findall(r"\d+", element.text or "")]
                if not verses:
                    continue
                if number is None:  # a book of one chapter has no chapter headings
                    number = 1
                    books.setdefault(book, {})[1] = Chapter(place(href, content, offset))
                for verse in range(verses[0], verses[-1] + 1):
                    books[book][number].verses[verse] = place(href, content, offset)
    return books


def king_james(epub):
    """King James: an `<h2>` per book, `<span class="gx-n">119:1</span>` per verse, no chapter headings."""
    books = {}
    order = iter(OSIS)
    book = None
    for href, body in spine(epub):
        content, elements = walk(body)
        for element, offset in elements:
            tag = local(element.tag)
            if tag == "h2":
                title = "".join(element.itertext()).strip()
                if "Testament of" in title:
                    book = None
                else:
                    book = next(order)
            elif book and tag == "span" and element.get("class") == "gx-n":
                chapter, verse = (int(n) for n in element.text.strip().split(":"))
                chapters = books.setdefault(book, {})
                if chapter not in chapters:
                    chapters[chapter] = Chapter(place(href, content, offset))
                chapters[chapter].verses[verse] = place(href, content, offset)
    if next(order, None) is not None:
        sys.exit("King James: not every book found")
    return books


def table(edition, epub, plans):
    books = king_james(epub) if edition == "gc-king-james-bible" else chaptered(epub)
    out = {"edition": edition, "books": {}, "verses": {}}
    for book in OSIS:
        chapters = books.get(book)
        if not chapters or sorted(chapters) != list(range(1, len(chapters) + 1)):
            sys.exit(f"{edition}: {book} has chapters {sorted(chapters or [])}")
        # [file, anchor, progression, before, highlight, last verse]
        out["books"][book] = [chapters[n].entry + [max(chapters[n].verses)] for n in sorted(chapters)]
    for plan in plans:
        for unit in plan["units"]:
            for passage in unit["passages"]:
                if "bible" not in passage:
                    continue
                book, chapter, verse, end_chapter, end_verse = parse_ref(passage["bible"])
                for c, v in ((chapter, verse), (end_chapter, end_verse)):
                    if c not in books[book] or (v and v not in books[book][c].verses):
                        sys.exit(f"{edition}: {passage['bible']} on {unit['id']}: no {book} {c}:{v}")
                if verse and verse > 1:
                    out["verses"][f"{book}.{chapter}.{verse}"] = books[book][chapter].verses[verse]
    return out


def volume(edition, epub):
    """City of God: an `<h2>Book …</h2>` per book, a `<p>` "8. <i>title</i>" per chapter, and Book 1's "PREFACE".

    Returns "book.chapter" -> place (the preface is chapter 0) and "book.chapter" -> the chapter's text.
    """
    number = VOLUMES[edition] - 1
    places, texts, current = {}, {}, None
    for href, body in spine(epub):
        content, elements = walk(body)
        for element, offset in elements:
            tag = local(element.tag)
            text = "".join(element.itertext()).strip()
            if tag == "h2":
                current = None
                if text.startswith("Book "):
                    number += 1
                continue
            if tag != "p" or number < VOLUMES[edition]:
                continue
            heading = re.match(r"(\d+)\s*[.,]\s", text)
            inner = [local(c.tag) for c in element if local(c.tag) not in ("a", "span")]
            if number == 1 and text.startswith("PREFACE"):
                chapter = 0
            elif heading and (element.get("class") == "center" or inner[:1] == ["i"]):
                chapter = int(heading[1])
            else:
                if current:
                    texts[current].append(text)
                continue
            current = f"{number}.{chapter}"
            if current in places:
                sys.exit(f"{edition}: chapter {current} twice")
            places[current] = place(href, content, offset + len(element.text or "") - len((element.text or "").lstrip()))
            texts[current] = []
    books = range(VOLUMES[edition], VOLUMES[edition] + VOLUME_BOOKS[edition])
    for book in books:
        chapters = sorted(int(k.split(".")[1]) for k in places if k.split(".")[0] == str(book) and not k.endswith(".0"))
        if not chapters or chapters != list(range(1, len(chapters) + 1)):
            sys.exit(f"{edition}: Book {book} has chapters {chapters}")
    if number != books[-1]:
        sys.exit(f"{edition}: found books up to {number}")
    return places, {k: " ".join(" ".join(v).split()) for k, v in texts.items()}


def words(element):
    return " ".join("".join(element.itertext()).split())


def openings(edition, epub):
    """"part" -> place, for each paragraph in OPENINGS; each must open exactly one paragraph in the book."""
    found = {key: [] for key in OPENINGS[edition]}
    for href, body in spine(epub):
        content, elements = walk(body)
        for element, offset in elements:
            if local(element.tag) != "p":
                continue
            for key, opening in OPENINGS[edition].items():
                if words(element).startswith(opening):
                    found[key].append(place(href, content, offset))
    for key, places in found.items():
        if len(places) != 1:
            sys.exit(f"{edition}: {key} opens {len(places)} paragraphs")
    return {key: places[0] for key, places in found.items()}


def ethics(epub):
    """Standard Ebooks: an `<h2>Book VIII</h2>` per file, an `<h4>` roman numeral per chapter."""
    places = {}
    for href, body in spine(epub):
        content, elements = walk(body)
        book, chapter = None, 0
        for element, offset in elements:
            tag = local(element.tag)
            if tag == "h2":
                book = ETHICS_BOOKS.get(words(element))
            elif tag == "h4" and book:
                chapter += 1
                places[f"{book[0]}.{chapter}"] = place(href, content, offset)
    expected = [f"{b}.{c}" for b, n in ETHICS_BOOKS.values() for c in range(1, n + 1)]
    if list(places) != expected:
        sys.exit(f"{ETHICS}: found chapters {list(places)}")
    return places


def chapters_of(target):
    """"4.3-4.4" or "1.8" -> the chapters named, "4.3", "4.4"."""
    m = re.fullmatch(r"(\d+)\.(\d+)(?:-\1\.(\d+))?", target)
    if not m or int(m[3] or m[2]) < int(m[2]):
        sys.exit(f"bad chapter reference: {target}")
    return [f"{m[1]}.{c}" for c in range(int(m[2]), int(m[3] or m[2]) + 1)]


def chapter_table(edition, epub, plans):
    if edition in VOLUMES:
        places, _ = volume(edition, epub)
    else:
        places = ethics(epub) if edition == ETHICS else openings(edition, epub)
    text = " ".join(" ".join(words(body) for _, body in spine(epub)).split())
    for plan in plans:
        accepts = {r["id"]: r["accepts"] for r in plan["requirements"] if r["kind"] == "book"}
        for unit in plan["units"]:
            for passage in unit["passages"]:
                if edition not in accepts.get(passage.get("book"), []):
                    continue
                chapters = chapters_of(passage["target"])
                for c in chapters:
                    if c not in places:
                        sys.exit(f"{edition}: no chapter {c} ({unit['id']})")
                if passage.get("until", "") not in text:
                    sys.exit(f"{edition}: {unit['id']}: no words \"{passage['until']}\"")
    return {"edition": edition, "chapters": places}


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--mcheyne")
    args.add_argument("--bibles", required=True)
    args.add_argument("--out", default=str(OUT))
    a = args.parse_args()
    out = Path(a.out)
    if a.mcheyne:
        plan = mcheyne(a.mcheyne)
        write(out / f"plans/{plan['id']}.json", plan)
    plans = [json.loads(p.read_text(encoding="utf-8")) for p in sorted((out / "plans").glob("*.json"))]
    if "mcheyne-1842" not in {p["id"] for p in plans}:
        sys.exit("no M'Cheyne plan: give --mcheyne")
    def epub(edition):
        found = sorted(glob.glob(f"{glob.escape(a.bibles)}/{edition}*.epub"))
        if len(found) != 1:
            sys.exit(f"expected one {edition}*.epub in {a.bibles}, found {len(found)}")
        return found[0]

    for edition in EDITIONS:
        write(out / f"bibles/{edition}.json", table(edition, epub(edition), plans))
    for edition in (*VOLUMES, *OPENINGS, ETHICS):
        write(out / f"books/{edition}.json", chapter_table(edition, epub(edition), plans))


if __name__ == "__main__":
    main()
