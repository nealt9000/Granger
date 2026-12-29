#!/usr/bin/env python3
"""Book cards (GRA-226): one search vector per catalog book, from its title, author and Wikipedia introduction.

  build.py review WORK --items en=ITEMS_EN.jsonl es=ITEMS_ES.jsonl --zim en=MINI_EN.zim es=MINI_ES.zim
  build.py pack   WORK [--sentences N] [--title-cards]

`review` matches each book to an article (tools/links/classics-qid.json, then overrides.json, which wins), takes the
article's introduction from the local "mini" Wikipedia ZIM in the book's own language, and writes WORK/intros.jsonl and
WORK/review.tsv (book, author, article, first sentence). Read all of review.tsv before publishing. It stops when an
article is about a person, an override names an unknown book or a missing article, or an introduction is under
SHORT characters and not accepted in overrides.json.

`pack` embeds the cards (run it under `vault lock gpu`) and writes WORK/out/book-cards.gvec, book-cards.json and the
release descriptor book-cards.release.json that `catalog_gen.py cards` reads.
"""
import argparse
import importlib.util
import json
import re
import sys
import urllib.parse
from html.parser import HTMLParser
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
VECTORS = ROOT / "tools/vectors"
CATALOG = ROOT / "catalog/catalog.json"
QIDS = ROOT / "tools/links/classics-qid.json"
OVERRIDES = HERE / "overrides.json"
SHORT = 150          # an introduction under this many characters needs accepting by hand
EXCERPT = 300        # characters shown in the app
LICENCE = "CC BY-SA 4.0"
LICENCE_URL = "https://creativecommons.org/licenses/by-sa/4.0/"


def vectors_module(name):
    """A module of tools/vectors by path (its build.py shares this file's name), so nothing there is copied."""
    if str(VECTORS) not in sys.path:
        sys.path.append(str(VECTORS))
    spec = importlib.util.spec_from_file_location("vectors_" + name, VECTORS / (name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


# --- introductions

SKIP_TAGS = {"table", "style", "script", "figure", "sup", "math", "blockquote"}
VOID = {"br", "img", "hr", "meta", "link", "input", "wbr", "source", "track", "area", "base", "col", "embed"}


class Lead(HTMLParser):
    """The text of the lead section's paragraphs: no tables (infoboxes), notes, footnotes or styles."""

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.stack = []          # (tag, skipped)
        self.paragraphs = []
        self.current = None
        self.section = None      # the depth of the lead <section>, when the article has sections
        self.done = False

    def handle_starttag(self, tag, attrs):
        if tag in VOID:
            return
        a = dict(attrs)
        if tag == "section" and a.get("data-mw-section-id") not in (None, "0"):
            self.done = True
        if tag == "h2":
            self.done = True
        classes = (a.get("class") or "").split()
        skip = tag in SKIP_TAGS or a.get("role") == "note" or bool({"hatnote", "noprint", "infobox", "reference", "quotebox"} & set(classes))
        self.stack.append((tag, skip))
        if tag == "p" and self.current is None and not self.done and not any(s for _, s in self.stack):
            self.current = []

    def handle_endtag(self, tag):
        for i in range(len(self.stack) - 1, -1, -1):
            if self.stack[i][0] == tag:
                del self.stack[i:]
                break
        if tag == "p" and self.current is not None:
            text = re.sub(r"\s+", " ", "".join(self.current)).strip()
            if text:
                self.paragraphs.append(text)
            self.current = None

    def handle_data(self, data):
        if self.current is not None and not any(s for _, s in self.stack):
            self.current.append(data)


# IPA letters and marks, and any letter beyond the Latin script (Greek, Cyrillic, Arabic, CJK...).
FOREIGN = re.compile("[\u0250-\u02ff\u0370-\u1cff\u1f00-\u1fff\u2c00-\ud7ff\uf900-\ufaff\ufb1d-\ufefc]")
SAID = re.compile(r"\b(pronounced|pronunciation|listen|pronunciaci[oó]n|AFI|IPA)\b", re.IGNORECASE)


def clean(text):
    """Drops pronunciations and foreign-script asides from brackets; keeps the rest of a bracket."""
    def aside(match):
        parts = [p.strip() for p in match.group(1).split(";")]
        kept = [p for p in parts if p and not FOREIGN.search(p) and not SAID.search(p)]
        return "(%s)" % "; ".join(kept) if kept else ""

    text = re.sub(r"\[(?:\d+|[a-z]|nota? \d+|note \d+)\]", "", text)     # footnote marks, not "[a poem]"
    previous = None
    while previous != text:                      # innermost brackets first
        previous = text
        text = re.sub(r"\(([^()]*)\)", lambda m: "\x00" + aside(m)[1:-1] + "\x01" if aside(m) else "", text)
    text = text.replace("\x00", "(").replace("\x01", ")")
    text = re.sub(r"\s+([,.;:])", r"\1", re.sub(r"[ \t]{2,}", " ", text))
    return text.strip()


def introduction(html):
    lead = Lead()
    lead.feed(html)
    return clean(" ".join(lead.paragraphs))


ABBREVIATIONS = {"mr", "mrs", "dr", "st", "sir", "jr", "sr", "lit", "c", "ca", "vs", "no", "vol", "fr", "sra", "srta",
                 "d", "dª", "núm", "ed", "trans", "rev", "lt", "col", "gen", "capt", "a", "fl", "b"}


def sentences(text):
    out, start = [], 0
    for m in re.finditer(r"[.!?][\"'”’»)]*\s+(?=[\"'“‘«(¿¡]?[A-ZÁÉÍÓÚÑ0-9])", text):
        word = re.search(r"([^\W\d_]+)$", text[start:m.start()])
        w = word.group(1) if word else ""
        if text[m.start()] == "." and (w.lower() in ABBREVIATIONS or (len(w) == 1 and w.isupper())):
            continue
        out.append(text[start:m.end()].strip())
        start = m.end()
    if text[start:].strip():
        out.append(text[start:].strip())
    return out


def cut(intro, n):
    """The first n sentences; all of it when n is None."""
    return intro if n is None else " ".join(sentences(intro)[:n])


def excerpt(intro, limit=EXCERPT):
    """Whole sentences up to [limit] characters; a longer first sentence is cut at a word."""
    out = ""
    for s in sentences(intro):
        if len(out) + len(s) + (1 if out else 0) > limit:
            break
        out = (out + " " + s).strip()
    if not out and intro:
        out = intro[:limit - 1].rsplit(" ", 1)[0].rstrip(",;:") + "…"
    return out


def card_text(doc_text, title, author, intro):
    body = ". ".join(x.rstrip(".") for x in (author,) if x)
    text = (body + ". " if body else "") + intro if intro else body or title
    return doc_text(title, None, text)


# --- matching

def load_items(path, qids, titles):
    """{qid: record} and {title: record} for the wanted ones; only those lines are parsed."""
    head = re.compile(r'^\{"q": "Q(\d+)", "t": ("(?:[^"\\]|\\.)*")')
    by_qid, by_title = {}, {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            m = head.match(line)
            if not m:
                continue
            qid = int(m.group(1))
            title = json.loads(m.group(2)) if titles else None
            if qid in qids or title in titles:
                record = json.loads(line)
                by_qid[qid] = record
                by_title[record["t"]] = record
    return by_qid, by_title


def check_overrides(overrides, books):
    unknown = sorted(set(overrides) - {b["id"] for b in books})
    if unknown:
        raise SystemExit("overrides name books the catalog doesn't have: %s" % ", ".join(unknown))
    for bid, o in overrides.items():
        if not (o.get("reason") or "").strip():
            raise SystemExit("override %s has no reason" % bid)


def match(books, qids, overrides):
    """[(book, lang, qid or None, article title or None)]: an override wins over the automatic match."""
    out = []
    for b in books:
        o = overrides.get(b["id"], {})
        lang = b.get("language", "en")
        if o.get("block"):
            out.append((b, lang, None, None))
        elif "article" in o:
            out.append((b, lang, o.get("qid"), o["article"].replace(" ", "_")))
        else:
            out.append((b, lang, qids.get(b["id"], {}).get("qid"), None))
    return out


def review(books, qids, overrides, items, article):
    """
    The cards' texts. [items] is {lang: (by_qid, by_title)}; [article] (lang, title) -> introduction or None.
    Returns (rows for every book, the problems that stop a publish).
    """
    check_overrides(overrides, books)
    rows, problems = [], []
    for book, lang, qid, title in match(books, qids, overrides):
        by_qid, by_title = items.get(lang, ({}, {}))
        row = {"id": book["id"], "title": book["title"], "author": book.get("author", ""), "language": lang,
               "qid": None, "article": None, "intro": None, "note": ""}
        record = by_title.get(title) if title else by_qid.get(qid)
        if title is None and record:
            title = record["t"]
        intro = article(lang, title) if title else None
        if title and intro is None:
            if "article" in overrides.get(book["id"], {}):
                problems.append("%s: override article %s:%s is not in the ZIM" % (book["id"], lang, title))
            row["note"] = "article %s not in the ZIM" % title
        elif qid and not title:
            row["note"] = "Q%d has no %s article" % (qid, lang)
        if intro is not None:
            row.update(qid=int(record["q"][1:]) if record else None, article=title, intro=intro)
            if record is None:
                problems.append("%s: no Wikidata record for %s, so it can't be checked for being a person" % (book["id"], title))
            elif "Q5" in record.get("P31", ()):
                problems.append("%s: %s is about a person" % (book["id"], title))
            if len(intro) < SHORT and not overrides.get(book["id"], {}).get("accept_short"):
                problems.append("%s: introduction of %s is %d characters and not accepted" % (book["id"], title, len(intro)))
        rows.append(row)
    return rows, problems


def url_of(lang, title):
    return "https://%s.wikipedia.org/wiki/%s" % (lang, urllib.parse.quote(title, safe="_(),'!:-"))


def text_file(rows, zim_dates):
    return {"source": "Wikipedia contributors", "license": LICENCE, "licenseUrl": LICENCE_URL, "zimDates": zim_dates,
            "changes": "excerpts shortened; pronunciations removed",
            "books": {r["id"]: {"qid": r["qid"], "article": r["article"], "url": url_of(r["language"], r["article"]),
                                "lang": r["language"], "zimDate": zim_dates[r["language"]], "excerpt": excerpt(r["intro"])}
                      for r in rows if r["intro"]}}


def cmd_review(a):
    from libzim.reader import Archive
    books = json.loads(CATALOG.read_text(encoding="utf-8"))["books"]
    qids = json.loads(QIDS.read_text(encoding="utf-8"))
    overrides = json.loads(OVERRIDES.read_text(encoding="utf-8"))["books"]
    zims = {lang: Archive(path) for lang, path in (x.split("=", 1) for x in a.zim)}
    matched = match(books, qids, overrides)
    items = {}
    for lang, path in (x.split("=", 1) for x in a.items):
        items[lang] = load_items(path, {q for _, l, q, t in matched if l == lang and q and not t},
                                 {t for _, l, _, t in matched if l == lang and t})

    def article(lang, title):
        z = zims[lang]
        if not z.has_entry_by_path(title):
            return None
        entry = z.get_entry_by_path(title)
        while entry.is_redirect:
            entry = entry.get_redirect_entry()
        return introduction(bytes(entry.get_item().content).decode("utf-8"))

    rows, problems = review(books, qids, overrides, items, article)
    work = Path(a.work)
    work.mkdir(parents=True, exist_ok=True)
    meta = {"zimDates": {lang: z.get_metadata("Date").decode() for lang, z in zims.items()}}
    (work / "meta.json").write_text(json.dumps(meta) + "\n")
    with (work / "intros.jsonl").open("w", encoding="utf-8") as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    with (work / "review.tsv").open("w", encoding="utf-8") as f:
        f.write("book\tauthor\tarticle\tfirst sentence\tnote\n")
        for r in rows:
            first = sentences(r["intro"])[0] if r["intro"] else ""
            f.write("\t".join((r["id"], r["author"], r["article"] or "", first, r["note"])) + "\n")
    print("%d books, %d with an introduction; review %s" % (len(rows), sum(bool(r["intro"]) for r in rows), work / "review.tsv"))
    for p in problems:
        print("  STOP " + p)
    (work / "problems.txt").write_text("".join(p + "\n" for p in problems))
    return 1 if problems else 0


def cmd_pack(a):
    work, out = Path(a.work), Path(a.work) / "out"
    if (work / "problems.txt").read_text().strip():
        raise SystemExit("%s is not empty: fix the problems and run review again" % (work / "problems.txt"))
    rows = [json.loads(l) for l in (work / "intros.jsonl").open(encoding="utf-8")]
    meta = json.loads((work / "meta.json").read_text())
    vb, gvec = vectors_module("build"), vectors_module("gvec")
    cards = [r for r in rows if r["intro"] or a.title_cards]
    texts = [card_text(vb.doc_text, r["title"], r["author"], cut(r["intro"], a.sentences) if r["intro"] else "") for r in cards]
    from sentence_transformers import SentenceTransformer
    model = SentenceTransformer(vb.MODEL, device="mps")
    model.max_seq_length = 2048
    q, scales = gvec.quantize(gvec.truncate(vb.encode(model, texts), a.dims))
    out.mkdir(parents=True, exist_ok=True)
    text_path, vec_path = out / "book-cards.json", out / "book-cards.gvec"
    text_path.write_text(json.dumps(text_file(rows, meta["zimDates"]), ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    import hashlib
    gvec.write(vec_path, q, scales, [hashlib.sha256(t.encode()).hexdigest()[:16] for t in texts], [(r["id"], 0) for r in cards],
               chunker_version=vb.CHUNKER_VERSION, embedder_sha256=vb.EMBEDDER_SHA256, source_sha256=vb.sha256(text_path))
    descriptor = {"format": 1, "fileName": vec_path.name, "sha256": vb.sha256(vec_path), "sizeBytes": vec_path.stat().st_size,
                  "textFileName": text_path.name, "textSha256": vb.sha256(text_path), "textSizeBytes": text_path.stat().st_size,
                  "count": len(cards), "embedderSha256": vb.EMBEDDER_SHA256}
    (out / "book-cards.release.json").write_text(json.dumps(descriptor, indent=1) + "\n")
    print("%d cards, %.0f KB vectors, %.0f KB text" % (len(cards), descriptor["sizeBytes"] / 1e3, descriptor["textSizeBytes"] / 1e3))
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="command", required=True)
    p = sub.add_parser("review"); p.add_argument("work")
    p.add_argument("--items", nargs="+", required=True); p.add_argument("--zim", nargs="+", required=True)
    p = sub.add_parser("pack"); p.add_argument("work")
    p.add_argument("--sentences", type=int); p.add_argument("--title-cards", action="store_true")
    p.add_argument("--dims", type=int, default=256)
    a = ap.parse_args(argv)
    return cmd_review(a) if a.command == "review" else cmd_pack(a)


if __name__ == "__main__":
    sys.exit(main())
