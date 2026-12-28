#!/usr/bin/env python3
"""
Builds a book manifest (`.gbooks`, Plan KB2 design §3) for one Kiwix pack, by range reads: nothing is downloaded whole.

  build.py PACK_NAME ZIM_URL_OR_FILE --out FILE [--config tools/bookpacks/book_packs.json] [--previous FILE]

The pack's row in book_packs.json names its extractor and settings:
- `kolibri`: one HTML page per item (kolibri2zim); title, summary, author, licence, language and level come from the
  page (h1, first paragraph, "Author:", "License:", breadcrumb).
- `zimit-index`: a scraped website whose pages link to PDF/EPUB files. Each file's title is the best of: an override,
  its link text (when it isn't "Download PDF" and the like), the text of the list item / table row / paragraph around
  the link, the nearest heading plus a generic link text ("Special Forces Handbook · Part 1"), the PDF's own Title,
  and its file name. `titleSource` says which won, for grading and for the drift check.

- `mindtouch`: a LibreTexts pack (mindtouch2zim): its textbooks from `content/shared.json`, the shelf books and the
  Courses that pass the rule (schema.md), with a body check of 4-6 pages per Course (`--no-body-check` skips it;
  `--elsewhere DIR` gives the other packs' built sidecars).

Item keys are stable across snapshots: a Kolibri node id, or the file's path without scheme and query. With
--previous, an item whose path moved keeps its old key when its title and size match.
"""
import argparse
import collections
import concurrent.futures
import html
import html.parser
import json
import pathlib
import posixpath
import random
import re
import struct
import sys
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "catalog-gen"))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "sidecar"))
import meta as sidecar_meta  # noqa: E402
import zim_probe as zp  # noqa: E402

VERSION = 2          # builderVersion: bump when a builder fix changes what it writes
SCHEMA_VERSION = 1   # the file layout (schema.md); the app's SidecarEntry.KNOWN["gbooks"]
# Plan LB3: a manifest with textbooks made of pages (format "pages") is schema 2, so a phone that reads only schema 1
# never fetches it: it would see a book collection with no books where the pack's own site was.
PAGES_SCHEMA_VERSION = 2
BUILDER = "tools/bookpacks/build.py"
DOC_MIMES = {"application/pdf": "pdf", "application/epub+zip": "epub"}
BUDGET = 1 << 30
GENERIC = re.compile(
    r"^\W*(download|télécharger|descargar|pdf|epub|here|click here|full text( in one file)?|link|view|open|read|"
    r"read online|file|document|\([a-z]+\)|everything|all|complete|full|whole book|english|german|french|spanish|"
    r"español|deutsch|français|portuguese|part \d+|vol(ume)?\.? ?\d+|\d+|(pdf|epub)?\s*\d+(\.\d+)?\s*[kmg]i?b)(\W*\(?(pdf|epub|english|german|"
    r"french|spanish|español|deutsch)\)?)*\W*$",
    re.I)
BOILER = re.compile(r"click here|start it manually|download (will|should) (start|begin)|if your download|"
                    r"right[- ]click|save (link|target) as|^\W*download(ing)?( page| now)?\W*$", re.I)
LANGUAGES = {
    "english": "en", "kiswahili": "sw", "swahili": "sw", "french": "fr", "español": "es", "spanish": "es",
    "afrikaans": "af", "isizulu": "zu", "isixhosa": "xh", "amharic": "am", "hausa (nigeria)": "ha",
    "hausa (niger)": "ha", "igbo": "ig", "yoruba": "yo", "luganda": "lg", "kinyarwanda": "rw", "somali": "so",
    "sesotho": "st", "setswana": "tn", "chichewa": "ny", "chishona": "sn", "portuguese": "pt", "arabic": "ar",
    "afaan oromo": "om", "lingala": "ln", "ewe": "ee", "akuapem twi": "ak", "asante twi": "ak", "isindebele": "nr",
    "sepedi": "nso", "xitsonga": "ts", "tshivenda": "ve", "siswati": "ss", "kikamba": "kam", "gikuyu": "ki",
    "dholuo": "luo", "bahasa indonesia": "id", "tigrinya": "ti",
}


# ---------- the ZIM: every entry with its title, and batched content reads ----------

def _parse_dirent(buf, pos):
    if len(buf) - pos < 8:
        return None
    mime, extra, ns = struct.unpack_from("<HBB", buf, pos)
    p = pos + (12 if mime == 0xFFFF else 8 if mime in (0xFFFE, 0xFFFD) else 16)
    z = buf.find(b"\x00", p)
    if z < 0:
        return None
    z2 = buf.find(b"\x00", z + 1)
    if z2 < 0 or z2 + 1 + extra > len(buf):
        return None
    if mime == 0xFFFF:
        cl, bl, target = None, None, struct.unpack_from("<I", buf, pos + 8)[0]
    elif p == pos + 16:
        (cl, bl), target = struct.unpack_from("<II", buf, pos + 8), None
    else:
        cl = bl = target = None
    return {"ns": chr(ns), "path": buf[p:z].decode("utf-8", "replace"),
            "title": buf[z + 1:z2].decode("utf-8", "replace"), "mime": mime, "cluster": cl, "blob": bl,
            "redirect": target}, z2 + 1 + extra


class Pack:
    """A ZIM read through zim_probe: its entries (path order), docs, HTML pages, and content in batches."""

    def __init__(self, src, budget=BUDGET):
        self.r = zp.Reader(src, budget)
        self.z = zp.Zim(self.r)
        start, = struct.unpack("<Q", self.r.read(self.z.path_ptr, 8))
        self.entries = []
        buf, pos = b"", 0
        for chunk in self.r.stream(start, self.z.path_ptr, chunk=1 << 20):
            buf += chunk
            while (got := _parse_dirent(buf, pos)) is not None:
                e, pos = got
                self.entries.append(e)
            buf, pos = buf[pos:], 0
        if len(self.entries) != self.z.entry_count:
            raise ValueError(f"read {len(self.entries)} dirents, header says {self.z.entry_count}")
        n = self.z.cluster_count
        self.cluster_ptrs = struct.unpack(f"<{n}Q", self.r.read(self.z.cluster_ptr, 8 * n)) + (self.z.checksum_pos,)
        mimes = self.z.mimes
        for e in self.entries:
            e["mimeType"] = mimes[e["mime"]] if e["mime"] < len(mimes) else None
        self.by_path = {(e["ns"], e["path"]): i for i, e in enumerate(self.entries)}
        self.docs = [e for e in self.entries if e["mimeType"] in DOC_MIMES and e["ns"] in "CAI"]
        self.pages = [e for e in self.entries if (e["mimeType"] or "").startswith("text/html") and e["ns"] in "CA"
                      and e["redirect"] is None]
        per_cluster = collections.Counter(d["cluster"] for d in self.docs)
        for d in self.docs:
            c = d["cluster"]
            d["bytes"] = (self.cluster_ptrs[c + 1] - self.cluster_ptrs[c]) // per_cluster[c]
            if per_cluster[c] > 1:  # small files share a cluster: a stored one's offset table gives each its size
                d["bytes"] = self.blob_size(c, d["blob"]) or d["bytes"]

    def blob_size(self, c, blob):
        """A blob's exact size in a stored cluster; None when the cluster is compressed."""
        a = self.cluster_ptrs[c]
        info = self.r.read(a, 1)[0]
        if info & 0x0F not in (0, 1):
            return None
        size = 8 if info & 0x10 else 4
        fmt = "<2Q" if size == 8 else "<2I"
        o0, o1 = struct.unpack(fmt, self.r.read(a + 1 + size * blob, 2 * size))
        return o1 - o0

    def locate(self, docs, workers=12):
        """
        Sets each doc's `offset` (absolute, in the ZIM file) and exact `bytes` when it sits in a stored
        (uncompressed) cluster: one HTTP range read then fetches it whole (Plan BK). A doc in a compressed cluster
        gets `offset` None.
        """
        def one(d):
            a = self.cluster_ptrs[d["cluster"]]
            info = self.r.raw(a, 1)[0]
            if info & 0x0F not in (0, 1):
                return None, None
            size = 8 if info & 0x10 else 4
            fmt = "<2Q" if size == 8 else "<2I"
            o0, o1 = struct.unpack(fmt, self.r.raw(a + 1 + size * d["blob"], 2 * size))
            return a + 1 + o0, o1 - o0
        with concurrent.futures.ThreadPoolExecutor(workers) as pool:
            for d, (off, n) in zip(docs, pool.map(one, docs)):
                d["offset"] = off
                if n is not None:
                    d["bytes"] = n

    def sha256_of(self, d):
        """The sha256 of a located doc's bytes, read in chunks."""
        import hashlib
        h = hashlib.sha256()
        for chunk in self.r.stream(d["offset"], d["offset"] + d["bytes"], chunk=1 << 20):
            h.update(chunk)
        return h.hexdigest()

    def follow(self, e, hops=5):
        while e["redirect"] is not None and hops:
            e = self.entries[e["redirect"]]
            hops -= 1
        return e

    def lookup(self, path):
        for ns in ("C", "A", "I"):
            i = self.by_path.get((ns, path))
            if i is not None:
                return self.follow(self.entries[i])
        return None

    def contents(self, entries):
        """Yields (entry, bytes) for [entries], each cluster read once."""
        by_cluster = collections.defaultdict(list)
        for e in entries:
            by_cluster[e["cluster"]].append(e)
        for c in sorted(by_cluster):
            es = by_cluster[c]
            got = self.z.blobs(c, sorted({e["blob"] for e in es}))
            for e in es:
                yield e, got[e["blob"]]

    def head_tail(self, e, n=65536):
        """The first and last [n] bytes of a doc in a stored cluster (b"" when its cluster is compressed)."""
        a, _ = self.z.cluster_bounds(e["cluster"])
        info = self.r.read(a, 1)[0]
        if info & 0x0F not in (0, 1):
            return b"", b""
        size = 8 if info & 0x10 else 4
        fmt = "<Q" if size == 8 else "<I"
        o0 = struct.unpack(fmt, self.r.read(a + 1 + size * e["blob"], size))[0]
        o1 = struct.unpack(fmt, self.r.read(a + 1 + size * (e["blob"] + 1), size))[0]
        start, length = a + 1 + o0, o1 - o0
        head = self.r.raw(start, min(n, length))
        tail = self.r.raw(start + max(0, length - n), min(n, length)) if length > n else b""
        return head, tail

    def close(self):
        self.r.close()


# ---------- small helpers ----------

def text_of(fragment):
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", fragment))).strip()


INFO_KEYS = rb"/(Producer|Creator|CreationDate|ModDate|Author|Subject|Keywords)\b"


def _pdf_string(raw, hexed=False):
    if hexed:
        raw = bytes.fromhex(re.sub(rb"\s", b"", raw).decode())
    elif raw:
        raw = re.sub(rb"\\([()\\])", rb"\1", raw)
    if raw.startswith(b"\xfe\xff"):
        return raw[2:].decode("utf-16-be", "replace").strip()
    return raw.decode("latin-1", "replace").strip()


def _pdf_literal(blob, start):
    """The bytes of the PDF literal string opening just before [start]: balanced brackets, backslash escapes."""
    depth, i, out = 1, start, bytearray()
    while i < len(blob):
        ch = blob[i:i + 1]
        if ch == b"\\" and i + 1 < len(blob):
            out += blob[i:i + 2]
            i += 2
            continue
        if ch == b"(":
            depth += 1
        elif ch == b")":
            depth -= 1
            if depth == 0:
                return bytes(out)
        out += ch
        i += 1
    return None


def pdf_title(head, tail):
    """
    A PDF's own title: XMP's dc:title, or /Title in the document Info dictionary (one that also names a Producer,
    Creator, date or Author), when stored uncompressed near either end. Other /Title keys (outline items, structure
    elements, annotations: "Table 1", "Total") are ignored.
    """
    for blob in (tail, head):
        m = re.search(rb"<dc:title>\s*<rdf:Alt>\s*<rdf:li[^>]*>([^<]*)</rdf:li>", blob)
        if m:
            t = html.unescape(m.group(1).decode("utf-8", "replace")).strip()
            if t:
                return t
        for d in re.finditer(rb"<<((?:(?!<<|>>).){0,2000}?)>>", blob, re.S):
            body = d.group(1)
            if b"/Title" not in body or not re.search(INFO_KEYS, body):
                continue
            m = re.search(rb"/Title\s*\(", body)
            if m:
                raw = _pdf_literal(body, m.end())
                if raw is not None:
                    return _pdf_string(raw) or None
            m = re.search(rb"/Title\s*<([0-9A-Fa-f\s]+)>", body)
            if m:
                return _pdf_string(m.group(1), hexed=True) or None
    return None


def plausible_pdf_title(t):
    if not t:
        return None
    t = re.sub(r"^Microsoft (Word|PowerPoint) - ", "", t).strip()
    t = re.sub(r"\.(docx?|pptx?|pdf|indd|qxd)$", "", t, flags=re.I).strip()
    if len(t) < 4 or re.fullmatch(r"(untitled|title|document\d*|slide \d+|\S+\.[a-z]\w{1,7}|[\W\d_]+)", t, re.I):
        return None
    if re.fullmatch(r"[A-Za-z0-9_-]+", t) and ("_" in t or not " " in t and len(t) > 25):
        return None  # a file name, not a title
    return t


def pdf_kind(head, tail):
    """A first guess from the bytes at the ends: "text" (fonts), "scan" (images, no fonts) or "unknown"."""
    if not head:
        return "unknown"
    blob = head + tail
    fonts = blob.count(b"/Font")
    images = blob.count(b"/Image")
    if fonts:
        return "text"
    if images:
        return "scan"
    return "unknown"


def file_title(path):
    stem = urllib.parse.unquote(posixpath.basename(path.split("?")[0]))
    stem = re.sub(r"\.(pdf|epub)$", "", stem, flags=re.I)
    stem = re.sub(r"[_]+", " ", stem)
    stem = re.sub(r"(?<=[a-z])-(?=[a-z])", " ", stem)
    stem = re.sub(r"\s+", " ", stem).strip(" -")
    if stem and stem == stem.lower():
        stem = stem[0].upper() + stem[1:]
    return stem


VOLATILE = re.compile(r"^(tmstv|ver|v|t|ts|timestamp|cache|_|last|.*nonce.*|.*force.*|utm_.*)$", re.I)


def key_of(path):
    """A file's stable key: its path without scheme, keeping only the query parameters that name the file."""
    path = re.sub(r"^https?://", "", path)
    base, _, query = path.partition("?")
    keep = [(k, v) for k, v in urllib.parse.parse_qsl(query, keep_blank_values=True) if not VOLATILE.match(k)]
    return base + ("?" + urllib.parse.urlencode(keep) if keep else "")


# ---------- extractor: kolibri ----------

def extract_kolibri(pack, cfg):
    epubs = {d["path"]: d for d in pack.docs}
    items = []
    for page, body in pack.contents(pack.pages):
        s = body.decode("utf-8", "replace")
        if "Main document" not in s:
            continue
        m = re.search(r'href="\.?/?([^"]+\.(?:epub|pdf))"', s)
        if not m:
            continue
        doc = epubs.get(posixpath.normpath(posixpath.join(posixpath.dirname(page["path"]), m.group(1))))
        if doc is None:
            continue
        crumbs = [text_of(c) for c in re.findall(r'<li class="breadcrumb-item[^"]*"[^>]*>(.*?)</li>', s, re.S)]
        h1 = re.search(r"<h1>(.*?)</h1>(.*?)<ul", s, re.S)
        paras = [text_of(p) for p in re.findall(r"<p>(.*?)</p>", h1.group(2), re.S)] if h1 else []
        author = next((p[len("Author:"):].strip() for p in paras if p.startswith("Author:")), "")
        licence = next((p[len("License:"):].strip() for p in paras if p.startswith("License:")), "")
        desc = next((p for p in paras if not p.startswith(("Author:", "License:"))), "")
        lang_name = crumbs[1] if len(crumbs) > 1 else ""
        items.append({
            "key": page["path"], "path": doc["path"], "format": DOC_MIMES[doc["mimeType"]],
            "title": text_of(h1.group(1)) if h1 else page["title"], "titleSource": "page",
            "author": author, "description": desc, "licence": licence,
            "language": LANGUAGES.get(lang_name.lower(), lang_name), "languageName": lang_name,
            "group": crumbs[2] if len(crumbs) > 3 else "", "bytes": doc["bytes"],
        })
    items.sort(key=lambda i: (i["languageName"], i["group"], i["title"].lower()))
    return items


# ---------- extractor: zimit-index ----------

class LinkContext(html.parser.HTMLParser):
    """Every <a href> on a page with its link text, the nearest heading before it and its enclosing block's text."""

    BLOCKS = {"li", "tr", "p", "dd", "dt", "td"}
    HEADINGS = {"h1", "h2", "h3", "h4", "h5", "h6", "caption", "legend"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.links, self.heading, self.title = [], "", ""
        self._in_heading = self._in_title = False
        self._head_buf = []
        self._blocks = []  # stack of [tag, text parts, links in it]
        self._link = None

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag in self.HEADINGS:
            self._in_heading, self._head_buf = True, []
        elif tag == "title":
            self._in_title = True
        elif tag in self.BLOCKS:
            self._blocks.append([tag, [], []])
        elif tag == "a" and a.get("href"):
            self._link = {"href": a["href"], "text": [], "heading": self.heading, "attrTitle": a.get("title") or ""}

    def handle_endtag(self, tag):
        if tag in self.HEADINGS and self._in_heading:
            self._in_heading = False
            t = re.sub(r"\s+", " ", "".join(self._head_buf)).strip()
            if t:
                self.heading = t
        elif tag == "title":
            self._in_title = False
        elif tag == "a" and self._link is not None:
            self._link["text"] = re.sub(r"\s+", " ", "".join(self._link["text"])).strip()
            self._link["block"] = None
            self.links.append(self._link)
            if self._blocks:
                self._blocks[-1][2].append(self._link)
            self._link = None
        elif tag in self.BLOCKS:
            while self._blocks:
                t, parts, links = self._blocks.pop()
                text = re.sub(r"\s+", " ", "".join(parts)).strip()
                for link in links:
                    # A cell holding nothing but its link ("PDF 42 mb") says nothing: let the row speak.
                    rest = text.replace(link["text"] if isinstance(link["text"], str) else "", " ")
                    if not link["block"] and len(re.sub(r"\W", "", rest)) >= 4:
                        link["block"] = text
                if self._blocks:  # text and links bubble up to the parent block too
                    self._blocks[-1][1].extend(parts + [" "])
                    self._blocks[-1][2].extend(l for l in links if not l["block"])
                if t == tag:
                    break

    def handle_data(self, data):
        if self._in_heading:
            self._head_buf.append(data)
        if self._in_title:
            self.title += data
        if self._link is not None:
            self._link["text"].append(data)
        if self._blocks:
            self._blocks[-1][1].append(data)


def resolve(page_path, href, pack):
    href = html.unescape(href.strip())
    if href.startswith(("mailto:", "javascript:", "#")):
        return None
    url = urllib.parse.urljoin("https://" + page_path, href)
    p = urllib.parse.urlsplit(url)
    path = urllib.parse.unquote(p.netloc + p.path)
    tries = [path + ("?" + p.query if p.query else ""), path]
    host, _, rest = path.partition("/")
    tries += [("www." + host if not host.startswith("www.") else host[4:]) + "/" + rest]
    for t in tries:
        e = pack.lookup(t)
        if e is not None and e["mimeType"] in DOC_MIMES:
            return e
    return None


def tidy(t, cfg):
    """Row text made readable: no ISO dates or file sizes; Title_With_Underscores_1785 → Title With Underscores (1785)."""
    t = re.sub(r"^\s*\d{4}-\d\d-\d\d\b", " ", t)  # a leading "date added" column, not a date in the title
    t = re.sub(r"\b\d+(\.\d+)?\s*[kmg]i?b\s*$", " ", t.strip(), flags=re.I)
    t = re.sub(r"[ _]pdf\s*$", "", t.strip(), flags=re.I)
    t = re.sub(r"\s+", " ", t).strip(" -–—:|·,()[]")
    if "_" in t:  # a file-style name: underscores are spaces, and a hyphen between words separates title parts
        t = t.replace("_", " ")
        t = re.sub(r"(?<=\w)\s*-\s*(?=\w)", lambda m: m.group(0) if re.fullmatch(r"\d", t[m.start() - 1]) and
                   re.fullmatch(r"\d", t[m.end()]) else " – ", t)
        t = re.sub(r"\s+", " ", t).strip()
    t = re.sub(r"(\d)(St|Nd|Rd|Th|Mm|Cm|Kg|Lb|Hp|Ed)\b", lambda m: m.group(1) + m.group(2).lower(), t)
    if cfg.get("yearSuffix"):
        t = re.sub(r"[ _]((1[4-9]|20)\d\d)$", r" (\1)", t)
    return t


QUALIFIER_WORDS = {"lab", "labs", "manual", "workbook", "student", "students", "teacher", "teachers", "solutions",
                   "answers", "answer", "key", "guide", "instructor", "exercises", "appendix", "appendices", "slides",
                   "summary", "handout", "worksheet", "worksheets", "notes", "companion", "edition", "print",
                   "printable", "large", "small", "color", "colour", "grayscale", "greyscale", "mobile", "a4", "letter"}


def qualifier(t):
    """What's left of a link text once "Download", "PDF" and sizes are gone, when it only qualifies the item."""
    rest = re.sub(r"\b(download(s)?|pdf|epub|file|version|here|the|a|of|for)\b", " ", t, flags=re.I)
    rest = re.sub(r"\(?\s*\d+(\.\d+)?\s*[kmg]i?b\s*\)?", " ", rest, flags=re.I)
    rest = re.sub(r"[^\w\s]", " ", rest)
    words = rest.split()
    if words and len(words) <= 4 and all(w.lower() in QUALIFIER_WORDS for w in words):
        return " ".join(words).capitalize()
    return None


def specific(t):
    if not t or not 4 <= len(t) <= 160 or GENERIC.match(t) or BOILER.search(t):
        return False
    stripped = re.sub(r"\b(download(s)?|pdf|epub)\b|\(?\s*\d+(\.\d+)?\s*[kmg]i?b\s*\)?", " ", t, flags=re.I)
    return len(re.sub(r"[^\w]", "", stripped)) >= 3 and qualifier(t) is None


def page_title(c, site):
    """The linking page's title without the site's name, when that page exists to serve this one file."""
    if c.get("pageDocs", 99) > 2:
        return None
    t = c.get("pageTitle", "")
    for sep in (" – ", " — ", " - ", " | "):
        parts = [x.strip() for x in t.split(sep)]
        if len(parts) > 1:
            parts = [x for x in parts if site and x.lower() != site.lower()] or parts
            t = parts[0]
    return t if specific(t) else None


def path_title(path, rules, fallback=False):
    """
    A title made from the file's path by the pack's `pathTitles` rules ({match, title, maps, fallback,
    capitalize}). A `fallback` rule is used only when the pages give no title.
    """
    for rule in rules:
        if bool(rule.get("fallback")) != fallback:
            continue
        m = re.search(rule["match"], path)
        if not m:
            continue
        values = {}
        for k, v in m.groupdict().items():
            v = v or ""
            if k == "yy" and v.isdigit():  # a two-digit year
                v = ("19" if int(v) >= 70 else "20") + v
            values[k] = rule.get("maps", {}).get(k, {}).get(v.lower(), v.replace("-", " "))
        if rule.get("capitalize"):
            values = {k: v[:1].upper() + v[1:] for k, v in values.items()}
        return re.sub(r"\s+", " ", rule["title"].format(**values)).strip(" ·-")
    return None


def qualified(title, cands):
    """
    A title shared by a book and its companion ("X + Lab Manual" on one page) told apart by the link that leads to
    each: "X · Lab manual" for the companion, "X" for the book itself.
    """
    q = next((qualifier(c["text"]) for c in cands if c.get("text") and qualifier(c["text"])), None)
    plus = re.match(r"^(?P<base>.+?)\s*\+\s*(?P<extra>[\w\s]+)$", title)
    if plus and all(w.lower() in QUALIFIER_WORDS for w in plus.group("extra").split()):
        title = plus.group("base")
    if q and q.lower() not in title.lower():
        title = f"{title} · {q}"
    return title


def resolve_page(page_path, href, pack):
    """The HTML page [href] leads to (redirects followed), or None."""
    href = html.unescape(href.strip())
    if href.startswith(("mailto:", "javascript:", "#")) or re.search(r"\.(pdf|epub|jpe?g|png|gif|css|js)(\?|$)", href, re.I):
        return None
    p = urllib.parse.urlsplit(urllib.parse.urljoin("https://" + page_path, href))
    path = urllib.parse.unquote(p.netloc + p.path)
    for t in (path, path.rstrip("/") + "/", path.rstrip("/")):
        e = pack.lookup(t)
        if e is not None and (e["mimeType"] or "").startswith("text/html"):
            return e["path"]
    return None


def best_title(cands, override, pdf_meta, path, rules=(), site="", cfg=None):
    """(title, source) from the candidates gathered for one file."""
    if override:
        return override, "override"
    t = path_title(path, rules)
    if t:
        return t, "path"
    for c in cands:  # a specific link text
        if specific(c["text"]):
            return c["text"], "link"
    for c in cands:  # the list item / row around a generic link
        b = tidy((c.get("block") or "").replace(c["text"], " "), cfg or {})
        if specific(b):
            return b, "block"
    for c in cands:
        t = page_title(c, site)
        if t:
            return t, "page"
    t = path_title(path, rules, fallback=True)
    if t:
        return t, "path"
    t = plausible_pdf_title(pdf_meta)
    if t:
        return t, "pdf"
    for c in cands:  # heading + "Part 1" / "Lab manual"
        if c["heading"] and specific(c["heading"]):
            q = qualifier(c["text"]) if c["text"] else None
            if q:
                return f'{c["heading"]} · {q}', "heading"
            return (f'{c["heading"]} · {c["text"]}' if c["text"] and GENERIC.match(c["text"]) and
                    re.search(r"\d", c["text"]) else c["heading"]), "heading"
    return file_title(path), "filename"


def extract_zimit_index(pack, cfg):
    include = re.compile(cfg["include"]) if cfg.get("include") else None
    exclude = re.compile(cfg["exclude"]) if cfg.get("exclude") else None
    min_bytes = cfg.get("minBytes", 0)
    docs = [d for d in pack.docs if (not include or include.search(d["path"])) and
            not (exclude and exclude.search(d["path"])) and d["bytes"] >= min_bytes]
    wanted = {d["path"] for d in docs}
    cands = collections.defaultdict(list)
    inbound = collections.defaultdict(list)  # page path -> links to it from other pages
    pages = pack.pages[:cfg.get("maxPages", 20000)]
    for page, body in pack.contents(pages):
        parser = LinkContext()
        try:
            parser.feed(body.decode("utf-8", "replace"))
        except Exception:  # noqa: BLE001 - one broken page mustn't stop a pack
            continue
        hits = []
        for link in parser.links:
            target = resolve_page(page["path"], link["href"], pack)
            if target is not None and target != page["path"]:
                link["pageTitle"] = re.sub(r"\s+", " ", parser.title).strip() or page["title"]
                inbound[target].append(dict(link, pageDocs=1))
            e = resolve(page["path"], link["href"], pack)
            if e is not None and e["path"] in wanted:
                link["pageTitle"] = re.sub(r"\s+", " ", parser.title).strip() or page["title"]
                link["page"] = page["path"]
                hits.append((e["path"], link))
        for path, link in hits:
            link["pageDocs"] = len({p for p, _ in hits})
            cands[path].append(link)
    # A file served by a page of its own ("Download Page", "click here to start it manually") is named by the
    # links that lead to that page: those come after the file's own candidates.
    for path, cs in cands.items():
        extra = [l for c in cs if c.get("pageDocs", 99) <= 1 for l in inbound.get(c["page"], [])]
        cs.extend(extra)
    groups = [(g["key"], g["title"], re.compile(g["match"])) for g in cfg.get("groups", [])]
    overrides = cfg.get("overrides", {})
    # A PDF's own bytes are read only when its pages give no title, or when the pack asks for every PDF's kind
    # ("pdfProbe": "all"); in parallel, as each is two small range requests.
    probe_all = cfg.get("pdfProbe") == "all"
    rules, site = cfg.get("pathTitles", []), cfg.get("site", "")
    need = [d for d in docs if d["mimeType"] == "application/pdf" and (probe_all or best_title(
        cands.get(d["path"], []), overrides.get(key_of(d["path"])), None, d["path"], rules, site, cfg)[1]
        in ("heading", "filename"))]
    cap = cfg.get("pdfProbeMax", 3000)
    if len(need) > cap:  # a pack whose pages name nothing: don't read thousands of PDFs, say so in the stats
        print(f"warning: {len(need)} PDFs need their own title; reading the first {cap}", file=sys.stderr)
        need = need[:cap]
    ends = {}
    with concurrent.futures.ThreadPoolExecutor(12) as pool:
        for d, got in zip(need, pool.map(pack.head_tail, need)):
            ends[d["path"]] = got
    items = []
    for d in docs:
        key = key_of(d["path"])
        head, tail = ends.get(d["path"], (b"", b""))
        meta = pdf_title(head, tail) if head else None
        title, source = best_title(cands.get(d["path"], []), overrides.get(key), meta, d["path"], rules, site, cfg)
        if source in ("page", "heading", "pdf"):
            title = qualified(title, cands.get(d["path"], []))
        if title and title == title.lower() and title[0].isalpha():
            title = title[0].upper() + title[1:]
        group = next((title for _, title, rx in groups if rx.search(d["path"])), "")
        if not group and cfg.get("groupBy") == "page" and cands.get(d["path"]):
            t = cands[d["path"]][0]["pageTitle"]
            m = re.search(cfg.get("groupPattern", r"^(?P<g>.+?)(\s+[-|–—]\s+.*)?$"), t)
            group = m.group("g").replace("_", " ").strip() if m else ""
        items.append({"key": key, "path": d["path"], "format": DOC_MIMES[d["mimeType"]], "title": title,
                      "titleSource": source, "pdfTitle": meta, "group": group, "bytes": d["bytes"],
                      "pdfKind": pdf_kind(head, tail) if head else ("unknown" if d["mimeType"].endswith("pdf")
                                                                    else None),
                      "linked": len(cands.get(d["path"], []))})
    fold_parts(items, cfg)
    # Configured groups keep their configured order ("The book" before "Course materials"); others go A–Z after the
    # ungrouped items. Within a group, `"order": "path"` keeps the site's file order (00-intro, 01-recursion…).
    rank = {title: n for n, (_, title, _) in enumerate(groups)}
    by_path = cfg.get("order") == "path"
    items.sort(key=lambda i: (i["group"] != "", rank.get(i["group"], len(rank)), i["group"],
                              i["path"] if by_path else i["title"].lower()))
    return items


PART_IN_TITLE = re.compile(r"\s*[\(\[]?\s*(part|pt\.?|vol(ume)?\.?)\s*\d+(\s*(of|/)\s*\d+)?\s*[\)\]]?\s*$", re.I)


def fold_parts(items, cfg):
    """
    `base-pt1.pdf`, `base-pt2.pdf`… (or a configured pattern) are parts of one work. When `base.pdf` is there too,
    the parts point at it (`partOf`) and it lists them (`parts`): one row, the whole first. When it isn't, the parts
    share a `work` {key, title} (the title without "(Part 1 of 3)") and an `order`: one row with its parts.
    """
    rx = re.compile(cfg.get("partPattern", r"^(?P<base>.+?)[-_ ]?(pt|part)[-_ ]?(?P<n>\d+)$"), re.I)
    stem = lambda i: re.sub(r"\.\w+$", "", posixpath.basename(i["key"]))  # noqa: E731
    by_stem = {stem(i): i for i in items}
    orphans = collections.defaultdict(list)
    for i in items:
        m = rx.match(stem(i))
        if not m:
            continue
        i["order"] = int(m.group("n"))
        whole = by_stem.get(m.group("base"))
        if whole is not None and whole is not i:
            i["partOf"] = whole["key"]
            whole.setdefault("parts", []).append(i["key"])
        else:
            orphans[posixpath.join(posixpath.dirname(i["key"]), m.group("base"))].append(i)
    for base, parts in orphans.items():
        if len(parts) < 2:
            parts[0].pop("order", None)
            continue
        parts.sort(key=lambda p: p["order"])
        title = PART_IN_TITLE.sub("", parts[0]["title"]).strip() or file_title(base)
        for p in parts:
            p["work"] = {"key": base, "title": title}
    order = {i["key"]: i.get("order", 0) for i in items}
    for i in items:
        if "parts" in i:
            i["parts"].sort(key=order.get)


# ---------- extractor: nautilus ----------

def nautilus_records(text):
    """The records of a nautilus `database.js` (`var DATABASE = [{'_id': …, 'ti': …, 'fp': […]}, …];`), as the app's
    NautilusDatabase reads them: a record needs a title and a file; an author of `-` is none."""
    import ast
    body = text[text.index("["):text.rindex("]") + 1]
    out = []
    for r in ast.literal_eval(body):
        title, files = (r.get("ti") or "").strip(), [f for f in r.get("fp") or [] if f.strip()]
        if title and files:
            aut = (r.get("aut") or "").strip()
            out.append({"id": (r.get("_id") or "").strip(), "title": title, "description": (r.get("dsc") or "").strip(),
                        "author": "" if aut == "-" else aut, "files": files})
    return out


def extract_nautilus(pack, cfg):
    """
    A nautilus pack (zimgit-*, prunelle_*): its own list, `database.js`, names each file at `files/<fp>`. The key is the
    `fp`, so the phone's id is the one an installed pack gives (`book:nautilus:<pack name>/<fp>`, NautilusSource), and
    a record with several files is titled "Title (2 of 3)", as there.
    """
    js = pack.lookup("database.js")
    if js is None:
        raise SystemExit("no database.js: not a nautilus pack")
    (_, text), = pack.contents([js])
    items = []
    for r in nautilus_records(text.decode("utf-8", "replace")):
        for n, fp in enumerate(r["files"]):
            e = pack.lookup("files/" + fp)
            if e is None or e["mimeType"] not in DOC_MIMES:
                continue
            count = len(r["files"])
            items.append({"key": fp, "path": e["path"], "format": DOC_MIMES[e["mimeType"]],
                          "title": f'{r["title"]} ({n + 1} of {count})' if count > 1 else r["title"],
                          "titleSource": "page", "author": r["author"], "description": r["description"],
                          "group": "", "bytes": e["bytes"] if "bytes" in e else 0})
    return items


# ---------- extractor: mindtouch (Plan LB3) ----------

MT_SHARED = "content/shared.json"
MT_FRONT = "00:_Front_Matter"
MT_BACK = "zz:_Back_Matter"
MT_SKIP = ("Under_Construction", "Sandboxes")
MT_UNDER = "Bookshelves"
MT_BOOK_PREFIX = re.compile(r"^Book:\s*", re.I)
MT_AUTHOR = re.compile(r"\s*\(([^()]+)\)\s*$")


def mt_title(raw):
    """(title, author) of a textbook's root page: "Book: Digital Photography Basics (Politzer)" -> the title without
    "Book:" and its "(Author)", and the author."""
    t = MT_BOOK_PREFIX.sub("", (raw or "").strip())
    m = MT_AUTHOR.search(t)
    if m and m.start() > 0:
        return t[:m.start()].strip(), m.group(1).strip()
    return t, ""


def mt_segment(path):
    return path.rsplit("/", 1)[-1]


def _mt_rows(pages, root, nested_roots):
    """(front, body, back): the pages of the book at [root] in tree order, books nested in it left out."""
    prefix = root + "/"
    front, body, back = [], [], []
    for p in pages:
        path = p["path"]
        if not path.startswith(prefix) or any(path == b or path.startswith(b + "/") for b in nested_roots):
            continue
        rest = path[len(prefix):].split("/")
        row = {"ord": 0, "depth": len(rest) - 1, "pageId": str(p["id"]), "title": (p.get("title") or "").strip()
               or mt_segment(path).replace("_", " "), "path": path}
        (front if rest[0] == MT_FRONT else back if rest[0] == MT_BACK else body).append(row)
    return front, body, back


def _mt_outer(roots):
    """The roots that hold another root: a book holding another book counts as the inner one."""
    return {a for a in roots if any(b != a and b.startswith(a + "/") for b in roots)}


def mindtouch_books(shared, cfg=None, previous_keys=None):
    """
    The textbooks of a mindtouch2zim pack's page tree (`content/shared.json`), as items with their reading order in
    `pages`, and a report: {books, pages, skipped: [path…], courses: [path…], nestedOuter: [path…], plus the Courses
    rule's numbers (see [mt_courses])}.

    A textbook is a page with a `00:_Front_Matter` child. Those under `Bookshelves/` are the shelf books; trees under
    Under_Construction or Sandboxes are skipped; a book holding another book counts as the inner one. Its reading order
    is its pages in the tree's order, Front Matter left out unless nothing else is there, Back Matter last; depth 0 is
    a chapter, 1 a section, 2 or more a subsection. Books under `Courses/` join after the shelf books when they pass
    the Courses rule (round 2, Neal 2026-12-10); Workbench, Learning_Objects and Ancillary_Materials stay out.
    [previous_keys]: with the body check off, a Course joins only when the previous manifest had it (upkeep's drift
    check makes no body reads, so it keeps the release build's choice).
    """
    cfg = cfg or {}
    under = cfg.get("under", MT_UNDER)
    skip = tuple(cfg.get("skip", MT_SKIP))
    pages = [p for p in shared.get("pages", []) if isinstance(p, dict) and p.get("id") is not None]
    by_path = {p["path"]: p for p in pages}
    roots = [p["path"][:-len(MT_FRONT) - 1] for p in pages if p["path"].endswith("/" + MT_FRONT)]
    report = {"books": 0, "pages": 0, "skipped": [], "courses": [], "nestedOuter": [], "coursesConsidered": 0,
              "coursesSmall": 0, "coursesOnShelves": 0, "coursesNotBooks": [], "coursesCopies": [],
              "coursesNotBefore": 0}
    candidates, course_roots = [], []
    for root in roots:
        top = root.split("/", 1)[0]
        if top in skip:
            report["skipped"].append(root)
        elif top != under:
            report["courses"].append(root)
            if top == MT_COURSES and root in by_path:
                course_roots.append(root)
        elif root in by_path:
            candidates.append(root)
    inner = _mt_outer(candidates)
    for a in sorted(inner):
        report["nestedOuter"].append(a)
    items = []
    for root in candidates:
        if root in inner:
            continue
        nested_roots = [b for b in candidates if b != root and b.startswith(root + "/")]
        front, body, back = _mt_rows(pages, root, nested_roots)
        order = body + back if body else front + back
        if not order:
            report["skipped"].append(root)
            continue
        for n, r in enumerate(order):
            r["ord"] = n
        title, author = mt_title(by_path[root].get("title") or mt_segment(root).replace("_", " "))
        parent = root.rsplit("/", 1)[0] if "/" in root else ""
        group = "" if parent in ("", under) else (by_path.get(parent, {}).get("title") or
                                                  mt_segment(parent).replace("_", " ")).strip()
        items.append({"key": root, "path": root, "format": "pages", "title": title, "titleSource": "page",
                      "author": author, "group": group, "bytes": 0, "pageCount": len(order),
                      "rootId": str(by_path[root]["id"]), "pages": order})
        report["books"] += 1
        report["pages"] += len(order)
    if cfg.get("courses", True) and course_roots:
        courses, numbers = mt_courses(pages, by_path, course_roots, items, cfg, previous_keys)
        report.update(numbers)
        items += courses
        report["books"] += len(courses)
        report["pages"] += sum(c["pageCount"] for c in courses)
    return items, report


# ---------- Courses (Plan LB3 round 2): Course books that aren't remixes of the shelf books ----------

MT_COURSES = "Courses"
COURSES_GROUP = "Courses"
LUMEN_GROUP = "Lumen Learning"
LUMEN_SEGMENT = "Lumen_Learning"
COURSE_MIN_PAGES = 20      # content pages: Front/Back Matter and generic titles left out
COURSE_MAX_OVERLAP = 0.40  # share of those whose title a page of the pack's shelf books has
COURSE_DUP = 0.80          # a Course whose titles sit this much inside a larger Course taken is a copy
COURSE_GENERIC_BOOKS = 4   # a title found in this many shelf books is generic
# The research's normalisation (vectors-work/bookpacks-2026-12-07/courses/courses-report.md): the number goes
# ("1.2:", "Chapter 3:"), lower case, punctuation out.
MT_NUM = re.compile(r"^\s*(?:(?:chapter|unit|module|lab|part|section|week|lecture|topic|lesson)\s+)?"
                    r"[0-9A-Za-z]{0,3}(?:[.\-][0-9A-Za-z]+)*\s*[:.]\s+", re.I)
MT_STOCK_TITLES = frozenset({
    "introduction", "summary", "exercises", "key terms", "review questions", "references", "glossary", "homework",
    "problems", "practice problems", "conclusion", "overview", "learning objectives", "end of chapter exercises",
    "chapter review", "further reading", "readings", "discussion questions", "key concepts", "key takeaways",
    "questions", "answers", "solutions", "assessment", "quiz", "review", "case study", "activities", "index",
    "licensing", "detailed licensing"})
# Not a book: LibreTexts meta, instructor material, scratch copies (Construction Guide, Remixer University, ADAPT…).
MT_NOT_A_BOOK = re.compile(
    r"instructor|construction guide|guide for libretexts|libretexts for new|remixer|sandbox|template|test ?book|"
    r"\bcopy\b|\bdraft\b|\bold\b|syllabus|ancillar|\badapt\b|\bnot good\b", re.I)
# A root named for what it holds takes its course's title ("Text" under "Chem 1402: General Chemistry 1").
MT_GENERIC_ROOT = re.compile(r"(book: ?)?(text|textbook|chapters|readings|learning modules|content|course content|"
                             r"course materials|modules|units|lecture notes|notes)", re.I)
TERM_LEAD = re.compile(r"^[FSWU]\d{2}\s+(?=\S)")
TERM_SEASON = r"(?:fall|spring|summer|winter|autumn)\s+(?:19|20)\d{2}"
TERM_AT_START = re.compile(rf"^\s*{TERM_SEASON}\s*[:\-–—,]\s*", re.I)
TERM_AT_END = re.compile(rf"(?:\s*[,:\-–—]\s*|\s+)[\(\[]?{TERM_SEASON}[\)\]]?\s*$", re.I)
DANGLING = {"a", "an", "and", "the", "of", "for", "in", "on", "to", "at", "by", "with", "or", "&"}


def mt_norm(title):
    t = (title or "").strip()
    for _ in range(2):
        t2 = MT_NUM.sub("", t)
        if t2 == t:
            break
        t = t2
    t = t.lower().replace("&", " and ")
    return " ".join(re.sub(r"[^a-z0-9]+", " ", t).split())


def mt_term_stripped(title):
    """[title] without the term it's named for ("S23 ", ", Fall 2024", "(Fall 2025)", "Spring 2024: ") where that
    leaves a clean title (decision 4); the title as it was where stripping would leave nonsense."""
    t = TERM_AT_END.sub("", TERM_AT_START.sub("", TERM_LEAD.sub("", title.strip()))).strip(" ,:;-–—")
    words = re.findall(r"[A-Za-zÀ-ÿ0-9&]+", t)
    if t == title.strip() or len(re.findall(r"[A-Za-zÀ-ÿ]", t)) < 4 or not words or words[-1].lower() in DANGLING \
            or t.count("(") != t.count(")"):
        return title.strip()
    return t


MT_LEAD_NUMBER = re.compile(r"^\d+(?:\.\d+)*\s*:\s*(?:Book\s*[-:]\s*)?(?=\S)", re.I)


def mt_unnumbered(title):
    """A Course book nested in a course's own chapters keeps that chapter's number and "Book-" in its title
    ("11.2: Bioinorganic Chemistry (Bertini et al.)", "2: Book- Conceptual Physics (Crowell)"): they go, on the shelf."""
    t = MT_LEAD_NUMBER.sub("", title)
    return t if re.search(r"[A-Za-z]{2}", t) else title


def _mt_specific(rows, generic):
    """The normalised titles of [rows] that aren't generic, in order (a title may come twice)."""
    out = []
    for r in rows:
        nt = mt_norm(r["title"])
        if nt and nt not in generic:
            out.append(nt)
    return out


def mt_courses(pages, by_path, course_roots, shelf_items, cfg, previous_keys=None):
    """
    The Course books that join the shelves (Plan LB3 round 2, Neal 2026-12-10), and the rule's numbers. A Course
    joins when all of these hold:
    - it has at least COURSE_MIN_PAGES content pages, Front/Back Matter and generic titles left out (stock titles, or a
      title found in COURSE_GENERIC_BOOKS or more of the pack's shelf books);
    - no more than COURSE_MAX_OVERLAP of those titles match a page of the pack's own shelf books;
    - it isn't meta, instructor material or a scratch copy (title, course or institution);
    - it isn't a COURSE_DUP copy of a larger Course already taken in the pack.
    Display title: a root named "Text", "Chapters"… takes its course's title; "Book:" and "(Author)" go as for the
    shelf books; a term ("S23 ", "Fall 2025") goes where that's clean. The institution is the author line. Courses
    are one section, after the subjects, by title; Lumen Learning's books are a section of their own.
    Items carry `_specific` (their titles, for the body check), dropped before writing.
    """
    shelf_books_of = collections.defaultdict(set)
    for i in shelf_items:
        for r in i["pages"]:
            nt = mt_norm(r["title"])
            if nt:
                shelf_books_of[nt].add(i["key"])
    generic = MT_STOCK_TITLES | {t for t, books in shelf_books_of.items() if len(books) >= COURSE_GENERIC_BOOKS}
    min_pages = cfg.get("courseMinPages", COURSE_MIN_PAGES)
    max_overlap = cfg.get("courseMaxOverlap", COURSE_MAX_OVERLAP)
    numbers = {"coursesConsidered": 0, "coursesSmall": 0, "coursesOnShelves": 0, "coursesNotBooks": [],
               "coursesCopies": [], "coursesNotBefore": 0}
    outer = _mt_outer(course_roots)
    passed = []
    for root in course_roots:
        if root in outer:
            continue
        numbers["coursesConsidered"] += 1
        nested_roots = [b for b in course_roots if b != root and b.startswith(root + "/")]
        front, body, back = _mt_rows(pages, root, nested_roots)
        segs = root.split("/")
        seg_titles = [((by_path.get("/".join(segs[:n + 1])) or {}).get("title") or segs[n].replace("_", " ")).strip()
                      for n in range(len(segs))]
        institution = seg_titles[1] if len(segs) > 2 else ""
        course = seg_titles[2:-1]
        raw = seg_titles[-1]
        if MT_NOT_A_BOOK.search(" | ".join([raw, *course, institution])):
            numbers["coursesNotBooks"].append(root)
            continue
        specific = _mt_specific(body, generic)
        if len(specific) < min_pages:
            numbers["coursesSmall"] += 1
            continue
        matched = sum(1 for t in specific if t in shelf_books_of)
        if matched / len(specific) > max_overlap:
            numbers["coursesOnShelves"] += 1
            continue
        if previous_keys is not None and root not in previous_keys:
            numbers["coursesNotBefore"] += 1
            continue
        order = body + back if body else front + back
        for n, r in enumerate(order):
            r["ord"] = n
        named = course[-1] if MT_GENERIC_ROOT.fullmatch(raw) and course else raw
        # The term first, so "(Fall 2025)" isn't taken for an author.
        title, author = mt_title(mt_term_stripped(mt_unnumbered(" ".join(named.split()))))
        lumen = len(segs) > 1 and segs[1] == LUMEN_SEGMENT
        if author and institution and author.lower() not in institution.lower():
            author = f"{author} · {institution}"
        else:
            author = institution or author
        passed.append({"key": root, "path": root, "format": "pages", "title": title, "titleSource": "page",
                       "author": author, "group": LUMEN_GROUP if lumen else COURSES_GROUP, "bytes": 0,
                       "pageCount": len(order), "rootId": str(by_path[root]["id"]), "pages": order,
                       "_specific": specific, "_overlap": round(matched / len(specific), 3)})
    # A Course mostly made of a larger Course's pages goes; the larger one stays.
    taken = []
    for c in sorted(passed, key=lambda c: (-len(c["_specific"]), int(c["rootId"]) if c["rootId"].isdigit() else 0)):
        s = set(c["_specific"])
        if any(len(s & set(t["_specific"])) / len(s) >= COURSE_DUP for t in taken):
            numbers["coursesCopies"].append(c["key"])
            continue
        taken.append(c)
    taken.sort(key=lambda c: (c["group"] != COURSES_GROUP, c["title"].casefold(), c["key"]))
    return taken, numbers


# ---------- the body check: is a Course's text mostly the shelf books' after all? ----------

LT_ORIGIN = re.compile(r"\blt-([a-z0-9]+)-(\d+)\b")
BODY_SAMPLE = 6        # pages read per Course (4 to 6: fewer when it has fewer)
BODY_SHELF_MAX = 0.5   # a Course whose sampled text is more than half shelf pages goes
NATIVE_SAME = 0.5      # a page written on the Course whose 5-grams sit this much in a same-titled shelf page is a copy


class _Origins(html.parser.HTMLParser):
    """Characters of text by where they came from: the nearest enclosing element's `lt-<library>-<page id>` class
    (mindtouch2zim keeps it on transcluded text), or None for text written on the page itself."""
    VOID = {"br", "img", "hr", "input", "meta", "link", "area", "base", "col", "embed", "source", "track", "wbr"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.stack = []
        self.chars = collections.Counter()
        self.words = []

    def handle_starttag(self, tag, attrs):
        if tag in self.VOID:
            return
        m = LT_ORIGIN.search(dict(attrs).get("class") or "")
        self.stack.append((tag, (m.group(1), m.group(2)) if m else None, tag in ("script", "style")))

    def handle_endtag(self, tag):
        for n in range(len(self.stack) - 1, -1, -1):
            if self.stack[n][0] == tag:
                del self.stack[n:]
                return

    def handle_data(self, data):
        if any(s[2] for s in self.stack):
            return
        n = len(data.strip())
        if not n:
            return
        self.chars[next((s[1] for s in reversed(self.stack) if s[1]), None)] += n
        self.words += re.findall(r"[a-z0-9]+", data.lower())


def text_origins(body):
    """({origin or None: chars}, words) of a page's htmlBody."""
    p = _Origins()
    p.feed(body or "")
    return p.chars, p.words


def five_grams(words):
    return {tuple(words[n:n + 5]) for n in range(len(words) - 4)}


def body_sample(course, n=BODY_SAMPLE):
    """Up to [n] of a Course's pages, spread through it: sections before chapters (they hold the text)."""
    rows = [r for r in course["pages"] if not r["path"].split("/")[len(course["key"].split("/"))].startswith("zz:")]
    sections = [r for r in rows if r["depth"] >= 1] or rows
    if len(sections) <= n:
        return sections
    step = len(sections) / n
    return [sections[int(step * k + step / 2)] for k in range(n)]


def body_check(courses, lib, shelf_ids, shelf_titles, read_bodies, n=BODY_SAMPLE):
    """
    The Courses whose sampled text is more than half the shelf books' (decision 2), as {key: share}. For each Course,
    [n] pages are read ([read_bodies]: page ids -> {id: htmlBody}); their text is traced by the `lt-<library>-<id>`
    origin classes: text from a shelf page ([shelf_ids]: {(library, id)}, this pack's and any other's) counts as shelf
    text. Text written on the Course page itself counts as shelf text too when its title matches a shelf page
    ([shelf_titles]: normalised title -> that page's id, in this pack) and NATIVE_SAME of its 5-grams are in that page.
    """
    sample = {c["key"]: body_sample(c, n) for c in courses}
    bodies = read_bodies(sorted({r["pageId"] for rows in sample.values() for r in rows}))
    native, wanted = [], set()
    shares, drop = {}, {}
    per_course = {}
    for c in courses:
        shelf = total = 0
        for r in sample[c["key"]]:
            body = bodies.get(r["pageId"])
            if body is None:
                continue
            chars, words = text_origins(body)
            mine = shelf_here = 0
            for origin, k in chars.items():
                if origin is None or origin == (lib, r["pageId"]):
                    mine += k
                elif origin in shelf_ids:
                    shelf_here += k
            page_total = sum(chars.values())
            total += page_total
            shelf += shelf_here
            twin = shelf_titles.get(mt_norm(r["title"]))
            if twin and mine >= 200 and mine >= page_total / 2:
                native.append((c["key"], r["pageId"], twin, mine, words))
                wanted.add(twin)
        per_course[c["key"]] = [shelf, total]
    if native:
        twins = read_bodies(sorted(wanted))
        for key, _, twin, mine, words in native:
            got = twins.get(twin)
            if got is None:
                continue
            mine_grams = five_grams(words)
            if mine_grams and len(mine_grams & five_grams(text_origins(got)[1])) / len(mine_grams) >= NATIVE_SAME:
                per_course[key][0] += mine
    for key, (shelf, total) in per_course.items():
        shares[key] = round(shelf / total, 3) if total else 0.0
        if total and shelf / total > BODY_SHELF_MAX:
            drop[key] = shares[key]
    return drop, shares


def page_index(z, r):
    """{page id: dirent} of every `content/page_content_<id>.json`, from one read of their dirents (back to back, in
    path order, in the directory region), so a body check doesn't binary-search each page."""
    lo, hi = z.lower_bound("C", "content/page_content_"), z.lower_bound("C", "content/page_content`")
    if hi <= lo:
        return {}
    first, = struct.unpack("<Q", r.read(z.path_ptr + 8 * lo, 8))
    last, = struct.unpack("<Q", r.read(z.path_ptr + 8 * (hi - 1), 8))
    out, buf, pos = [], b"", 0
    for chunk in r.stream(first, last + 4096, chunk=1 << 20):
        buf += chunk
        while len(out) < hi - lo and (got := _parse_dirent(buf, pos)) is not None:
            e, pos = got
            out.append(e)
        buf, pos = buf[pos:], 0
        if len(out) >= hi - lo:
            break
    good = len(out) == hi - lo and all(e["path"].startswith("content/page_content_") for e in out)
    if not good:  # not back to back: one lookup per entry
        out = [z.dirent(n) for n in range(lo, hi)]
    index = {}
    for e in out:
        m = re.fullmatch(r"content/page_content_([A-Za-z0-9_-]+)\.json", e["path"])
        if m and e.get("cluster") is not None:
            index[m.group(1)] = e
    return index


def without_missing_pages(items, index):
    """[items] without the pages [index] ([page_index]) doesn't hold, their order renumbered; a book left with no pages
    goes. With an empty index (not read) nothing changes. Returns (items, {book key: [missing page ids]})."""
    if not index:
        return items, {}
    out, missing = [], {}
    for i in items:
        gone = [p["pageId"] for p in i["pages"] if p["pageId"] not in index]
        if gone:
            missing[i["key"]] = gone
            i["pages"] = [p for p in i["pages"] if p["pageId"] in index]
            for n, p in enumerate(i["pages"]):
                p["ord"] = n
            i["pageCount"] = len(i["pages"])
        if i["pages"]:
            out.append(i)
    return out, missing


def load_elsewhere(folder, own_name):
    """What the other mindtouch packs' built `.gbooks` in [folder] hold: {"shelfIds": {(library, page id)} of their
    shelf books' pages, "courseKeys": {path} of the Courses they took}. [own_name]'s file is left out."""
    import sqlite3
    out = {"shelfIds": set(), "courseKeys": set(), "packs": []}
    for f in sorted(pathlib.Path(folder).glob("*.gbooks")):
        db = sqlite3.connect(f"file:{f}?mode=ro", uri=True)
        try:
            coll = dict(db.execute("SELECT key, value FROM collection"))
            name = coll.get("zimName", "")
            tables = {t for t, in db.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
            if name == own_name or "pages" not in tables:
                continue
            lib = mt_library(name)
            out["packs"].append(name)
            for key, pid in db.execute("SELECT item_key, page_id FROM pages"):
                if key.split("/", 1)[0] == MT_COURSES:
                    continue
                out["shelfIds"].add((lib, pid))
            out["courseKeys"] |= {k for k, in db.execute("SELECT key FROM items") if k.split("/", 1)[0] == MT_COURSES}
        finally:
            db.close()
    return out


def courses_elsewhere(courses, elsewhere):
    """The keys of [courses] another pack took too ([load_elsewhere]): off-subject Lumen books in Chemistry that their
    own subject's pack has (decision 3)."""
    return {c["key"] for c in courses if c["key"] in elsewhere["courseKeys"]}


def mt_library(zim_name):
    """The LibreTexts library a pack holds, as its `lt-<library>-<id>` classes name it: `chem` for
    `libretexts.org_en_chem`."""
    return zim_name.rsplit("_", 1)[-1]


class _PageWords(html.parser.HTMLParser):
    """Whether a page shows anything of its own: a picture or media, or text outside its subpage listing's titles."""
    MEDIA = {"img", "svg", "math", "video", "audio", "object", "embed", "iframe"}
    VOID = {"img", "br", "hr", "input", "meta", "link", "source", "track", "wbr", "area", "base", "col", "embed"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.open, self.hidden, self.found = [], 0, False

    def handle_starttag(self, tag, attrs):
        self.found |= tag in self.MEDIA
        if tag not in self.VOID:
            hide = tag in ("script", "style") or "mt-listing-detailed-title" in (dict(attrs).get("class") or "")
            self.open.append((tag, hide))
            self.hidden += hide

    def handle_startendtag(self, tag, attrs):
        self.found |= tag in self.MEDIA

    def handle_endtag(self, tag):
        for n in range(len(self.open) - 1, -1, -1):
            if self.open[n][0] == tag:
                self.hidden -= sum(hide for _, hide in self.open[n:])
                del self.open[n:]
                break

    def handle_data(self, data):
        if not self.hidden and data.strip():
            self.found = True


def mt_has_content(body):
    words = _PageWords()
    words.feed(body)
    words.close()
    return words.found


def empty_books(items, read_bodies, first=3):
    """
    The keys of [items] in which no page has any text or picture: LibreTexts lists some books whose pages were never
    written (only the titles of their subpages). A single word anywhere keeps a book, and so does a page that
    [read_bodies] ({page id: HTML} for the ids it could read) didn't give. The [first] deepest pages of every book are
    read together, which settles nearly all of them; only the rest are read whole.
    """
    seen = {}

    def empty(books, ids_of):
        ids = {pid for i in books for pid in ids_of(i)} - seen.keys()
        got = read_bodies(sorted(ids))
        seen.update({pid: pid not in got or mt_has_content(got[pid]) for pid in ids})
        return [i for i in books if not any(seen[pid] for pid in ids_of(i))]

    def deepest(i):
        return [p["pageId"] for p in sorted(i["pages"], key=lambda p: -p["depth"])]

    left = empty(items, lambda i: deepest(i)[:first])
    return [i["key"] for i in empty(left, deepest)]


def build_mindtouch(name, src, cfg, previous=None, body_check_on=True, elsewhere=None):
    """
    A mindtouch2zim pack's manifest (Plan LB3): its textbooks from `content/shared.json`, read by range, and the Courses
    that pass the rule, less the books with nothing written in them ([empty_books]). [body_check_on]: drop those, and read
    4–6 pages of each Course taken to drop those mostly made of shelf text
    (decision 2; on for the release build, off for upkeep's drift check, which then keeps the previous choice).
    [elsewhere]: [load_elsewhere] of the other packs: their shelf pages count as shelf text, and with the pack's
    `coursesDropElsewhere` (Chemistry: decision 3) a Course another pack took is dropped here.
    """
    r = zp.Reader(src, BUDGET)
    try:
        z = zp.Zim(r)
        e = z.find(MT_SHARED)
        if e is None or "cluster" not in e:
            raise SystemExit(f"{name}: no {MT_SHARED}: not built by mindtouch2zim, left alone")
        shared = json.loads(z.content(e).decode("utf-8"))
        if not isinstance(shared, dict) or not isinstance(shared.get("pages"), list):
            raise SystemExit(f"{name}: {MT_SHARED} has no page list: not mindtouch2zim's layout, left alone")
        previous_keys = None
        if not body_check_on and previous is not None:
            previous_keys = {i["key"] for i in previous["items"]}
        items, report = mindtouch_books(shared, cfg, previous_keys)
        # The page tree names some pages whose HTML the pack lacks (a few per pack, 2026-12-10): they leave the reading
        # order, so the reader never opens a page that isn't there. One read of the page dirents tells.
        index = page_index(z, r)
        items, missing = without_missing_pages(items, index)
        courses = [i for i in items if "_specific" in i]
        report["coursesDroppedElsewhere"] = []
        if courses and elsewhere and cfg.get("coursesDropElsewhere"):
            gone = courses_elsewhere(courses, elsewhere)
            report["coursesDroppedElsewhere"] = sorted(gone)
            items = [i for i in items if i["key"] not in gone]
            courses = [c for c in courses if c["key"] not in gone]

        def read_bodies(ids):
            got = {}
            by_cluster = collections.defaultdict(list)
            for pid in ids:
                d = index.get(pid)
                if d is not None:
                    by_cluster[d["cluster"]].append((pid, d))
            for c in sorted(by_cluster):
                blobs = z.blobs(c, sorted({d["blob"] for _, d in by_cluster[c]}))
                for pid, d in by_cluster[c]:
                    try:
                        got[pid] = json.loads(blobs[d["blob"]].decode("utf-8")).get("htmlBody", "")
                    except ValueError:
                        pass
            return got

        report["coursesDroppedBody"], report["courseShares"] = {}, {}
        if courses and body_check_on:
            lib = mt_library(name)
            shelf = [i for i in items if "_specific" not in i]
            shelf_ids = {(lib, p["pageId"]) for i in shelf for p in i["pages"]} | (elsewhere or {}).get("shelfIds", set())
            books_of, shelf_titles = collections.defaultdict(set), {}
            for i in shelf:
                for p in i["pages"]:
                    nt = mt_norm(p["title"])
                    books_of[nt].add(i["key"])
                    shelf_titles.setdefault(nt, p["pageId"])
            # Only a specific title names a twin: not "Introduction", nor one found in several shelf books.
            shelf_titles = {t: pid for t, pid in shelf_titles.items()
                            if t and t not in MT_STOCK_TITLES and len(books_of[t]) < COURSE_GENERIC_BOOKS}

            drop, shares = body_check(courses, lib, shelf_ids, shelf_titles, read_bodies)
            report["coursesDroppedBody"], report["courseShares"] = drop, shares
            items = [i for i in items if i["key"] not in drop]
        report["emptyDropped"] = sorted(empty_books(items, read_bodies)) if body_check_on else []
        items = [i for i in items if i["key"] not in report["emptyDropped"]]
        for i in items:
            i.pop("_specific", None)
            i.pop("_overlap", None)
        taken = [i for i in items if i["key"].split("/", 1)[0] == MT_COURSES]
        report["books"] = len(items)
        report["pages"] = sum(i["pageCount"] for i in items)
        md = z.metadata(("Title", "Date", "Language", "Creator", "Publisher", "Scraper"))
        kept = keep_keys(items, previous)
        return {
            "kind": "gbooks", "version": VERSION, "zimName": name, "source": src,
            "sourceDate": md.get("Date", ""), "entryCount": z.entry_count, "zimUuid": z.uuid,
            "collection": {"title": cfg.get("title") or md.get("Title", name), "noun": cfg.get("noun", "books"),
                           "provider": cfg.get("provider", md.get("Creator", "")), "licence": cfg.get("licence", ""),
                           "shelf": cfg.get("shelf", ""), "online": shared.get("libraryOnlineUrl", "")},
            "stats": {"items": len(items), "pages": report["pages"], "keysKept": kept, "pagesInTree": len(shared["pages"]),
                      "skipped": report["skipped"], "courses": report["courses"],
                      "nestedOuter": report["nestedOuter"], "scraper": md.get("Scraper", ""),
                      "titleSources": dict(collections.Counter(i["titleSource"] for i in items)),
                      "coursesTaken": len(taken), "coursePages": sum(i["pageCount"] for i in taken),
                      "coursesLumen": sum(1 for i in taken if i["group"] == LUMEN_GROUP),
                      "coursesConsidered": report.get("coursesConsidered", 0),
                      "coursesSmall": report.get("coursesSmall", 0),
                      "coursesOnShelves": report.get("coursesOnShelves", 0),
                      "coursesNotBooks": report.get("coursesNotBooks", []),
                      "coursesCopies": report.get("coursesCopies", []),
                      "coursesNotBefore": report.get("coursesNotBefore", 0),
                      "coursesDroppedElsewhere": report["coursesDroppedElsewhere"],
                      "coursesDroppedBody": report["coursesDroppedBody"],
                      "courseShares": report["courseShares"], "bodyCheck": bool(body_check_on and courses),
                      "pagesMissing": missing, "emptyDropped": report["emptyDropped"],
                      "fetchedBytes": r.fetched, "requests": r.requests},
            "items": items,
        }
    finally:
        r.close()


EXTRACTORS = {"kolibri": extract_kolibri, "zimit-index": extract_zimit_index, "nautilus": extract_nautilus}
# Extractors that read the pack their own way, not through [Pack] (whose dirent scan a 4 GB site doesn't need).
WHOLE_BUILDERS = {"mindtouch": build_mindtouch}


def keep_keys(items, previous):
    """An item whose key is new but whose title and size match a lost one keeps the old key (paths move)."""
    if not previous:
        return 0
    old = {i["key"]: i for i in previous["items"]}
    new_keys = {i["key"] for i in items}
    lost = {(o["title"], o["bytes"]): k for k, o in old.items() if k not in new_keys}
    kept = 0
    for i in items:
        if i["key"] not in old and (i["title"], i["bytes"]) in lost:
            i["key"] = lost.pop((i["title"], i["bytes"]))
            kept += 1
    return kept


def build(name, src, cfg, previous=None, hash_docs=False, editions=None, body_check=True, elsewhere=None):
    """[hash_docs]: read every book whole for its sha256 (cheap for a local file or a small pack). [editions]:
    {item key: {url, sha256, bytes, title}} for the reading editions Granger made of items in this pack.
    [body_check], [elsewhere]: the mindtouch kind's Courses (see [build_mindtouch])."""
    if cfg["extractor"] in WHOLE_BUILDERS:
        return WHOLE_BUILDERS[cfg["extractor"]](name, src, cfg, previous, body_check, elsewhere)
    pack = Pack(src)
    try:
        items = EXTRACTORS[cfg["extractor"]](pack, cfg)
        docs = {d["path"]: d for d in pack.docs}
        wanted = [docs[i["path"]] for i in items if i["path"] in docs]
        pack.locate(wanted)
        compressed = [d["path"] for d in wanted if d["offset"] is None]
        if compressed:
            print(f"warning: {len(compressed)} books sit in compressed clusters (no online read): "
                  f"{compressed[:5]}", file=sys.stderr)
        for i in items:
            d = docs.get(i["path"])
            if d is not None and d.get("offset") is not None:
                i["zimOffset"], i["bytes"] = d["offset"], d["bytes"]
        if hash_docs:
            located = [i for i in items if "zimOffset" in i]
            with concurrent.futures.ThreadPoolExecutor(6) as pool:
                for i, h in zip(located, pool.map(lambda i: pack.sha256_of(docs[i["path"]]), located)):
                    i["sha256"] = h
        for key, ed in (editions or {}).items():
            match = [i for i in items if i["key"] == key]
            if not match:
                raise SystemExit(f"edition for {key!r}: no such item")
            match[0]["edition"] = ed
        md = pack.z.metadata(("Title", "Date", "Language", "Creator", "Publisher"))
        kept = keep_keys(items, previous)
        return {
            "kind": "gbooks", "version": VERSION, "zimName": name, "source": src,
            "sourceDate": md.get("Date", ""), "entryCount": pack.z.entry_count, "zimUuid": pack.z.uuid,
            "collection": {"title": cfg.get("title") or md.get("Title", name), "noun": cfg.get("noun", "books"),
                           **({"origin": "nautilus"} if cfg["extractor"] == "nautilus" else {}),
                           # A nautilus pack's Creator is its uploader's word ("Various"), not who made the books.
                           "provider": cfg.get("provider", "" if cfg["extractor"] == "nautilus" else md.get("Creator", "")),
                           "licence": cfg.get("licence", ""), "shelf": cfg.get("shelf", "")},
            "stats": {"docsInPack": len(pack.docs), "items": len(items), "keysKept": kept,
                      "located": sum("zimOffset" in i for i in items), "hashed": sum("sha256" in i for i in items),
                      "titleSources": dict(collections.Counter(i["titleSource"] for i in items)),
                      "fetchedBytes": pack.r.fetched, "requests": pack.r.requests},
            "items": items,
        }
    finally:
        pack.close()


ITEM_COLUMNS = ("key", "path", "format", "title", "title_source", "author", "description", "licence", "language",
                "group_name", "ord", "bytes", "pdf_kind", "part_of", "work_key", "work_title", "part_no", "qid",
                "zim_offset", "sha256", "edition", "page_count")


def write_gbooks(manifest, out, source_name, source_sha256, now=None):
    """Writes [manifest] as a `.gbooks` SQLite sidecar (schema.md), meta contract included."""
    import sqlite3
    out = pathlib.Path(out)
    out.unlink(missing_ok=True)
    db = sqlite3.connect(out)
    try:
        has_pages = any(i.get("format") == "pages" for i in manifest["items"])
        sidecar_meta.write_meta(db, "gbooks", PAGES_SCHEMA_VERSION if has_pages else SCHEMA_VERSION,
                                pathlib.Path(source_name), BUILDER, VERSION,
                                source_sha256=source_sha256, now=now)
        db.execute("CREATE TABLE collection(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        coll = dict(manifest["collection"], sourceDate=manifest.get("sourceDate", ""), zimName=manifest["zimName"],
                    zimUuid=manifest.get("zimUuid"))
        db.executemany("INSERT INTO collection VALUES (?, ?)", [(k, str(v)) for k, v in coll.items() if v is not None])
        db.execute("CREATE TABLE groups(name TEXT PRIMARY KEY, ord INTEGER NOT NULL)")
        groups = list(dict.fromkeys(i.get("group", "") for i in manifest["items"] if i.get("group")))
        db.executemany("INSERT INTO groups VALUES (?, ?)", [(g, n) for n, g in enumerate(groups)])
        db.execute(f"""CREATE TABLE items(key TEXT PRIMARY KEY, path TEXT NOT NULL, format TEXT NOT NULL,
            title TEXT NOT NULL, title_source TEXT NOT NULL, author TEXT, description TEXT, licence TEXT,
            language TEXT, group_name TEXT NOT NULL DEFAULT '', ord INTEGER NOT NULL, bytes INTEGER NOT NULL,
            pdf_kind TEXT, part_of TEXT, work_key TEXT, work_title TEXT, part_no INTEGER, qid TEXT,
            zim_offset INTEGER, sha256 TEXT, edition TEXT, page_count INTEGER)""")
        rows = []
        for n, i in enumerate(manifest["items"]):
            work = i.get("work") or {}
            rows.append((i["key"], i["path"], i["format"], i["title"], i["titleSource"], i.get("author") or None,
                         i.get("description") or None, i.get("licence") or None, i.get("language") or None,
                         i.get("group", ""), n, i["bytes"], i.get("pdfKind"), i.get("partOf"), work.get("key"),
                         work.get("title"), i.get("order") if (work or i.get("partOf")) else None, i.get("qid"),
                         i.get("zimOffset"), i.get("sha256"),
                         json.dumps(i["edition"], ensure_ascii=False, sort_keys=True) if i.get("edition") else None,
                         i.get("pageCount")))
        db.executemany(f"INSERT INTO items VALUES ({','.join('?' * len(ITEM_COLUMNS))})", rows)
        if has_pages:
            db.execute("""CREATE TABLE pages(item_key TEXT NOT NULL, ord INTEGER NOT NULL, depth INTEGER NOT NULL,
                page_id TEXT NOT NULL, title TEXT NOT NULL, path TEXT NOT NULL, PRIMARY KEY(item_key, ord))""")
            db.executemany("INSERT INTO pages VALUES (?, ?, ?, ?, ?, ?)",
                           [(i["key"], r["ord"], r["depth"], r["pageId"], r["title"], r["path"])
                            for i in manifest["items"] if i.get("format") == "pages" for r in i["pages"]])
        db.commit()
        db.execute("VACUUM")
    finally:
        db.close()


def read_gbooks(path):
    """A `.gbooks` file (or a manifest .json) back in the builder's dict shape: collection, items, meta."""
    path = pathlib.Path(path)
    if path.suffix == ".json":
        return json.loads(path.read_text(encoding="utf-8"))
    import sqlite3
    db = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    try:
        meta = dict(db.execute("SELECT key, value FROM meta"))
        coll = dict(db.execute("SELECT key, value FROM collection"))
        items = []
        have = {r[1] for r in db.execute("PRAGMA table_info(items)")}
        cols = [c for c in ITEM_COLUMNS if c in have]
        for row in db.execute(f"SELECT {', '.join(cols)} FROM items ORDER BY ord"):
            r = dict.fromkeys(ITEM_COLUMNS)
            r.update(zip(cols, row))
            item = {"key": r["key"], "path": r["path"], "format": r["format"], "title": r["title"],
                    "titleSource": r["title_source"], "group": r["group_name"], "bytes": r["bytes"]}
            for k, col in (("author", "author"), ("description", "description"), ("licence", "licence"),
                           ("language", "language"), ("pdfKind", "pdf_kind"), ("partOf", "part_of"), ("qid", "qid")):
                if r[col] is not None:
                    item[k] = r[col]
            if r["work_key"]:
                item["work"] = {"key": r["work_key"], "title": r["work_title"]}
            if r["part_no"] is not None:
                item["order"] = r["part_no"]
            if r["zim_offset"] is not None:
                item["zimOffset"] = r["zim_offset"]
            if r["sha256"]:
                item["sha256"] = r["sha256"]
            if r["edition"]:
                item["edition"] = json.loads(r["edition"])
            if r["page_count"] is not None:
                item["pageCount"] = r["page_count"]
            items.append(item)
        if "pages" in {t for t, in db.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}:
            by_key = {i["key"]: i for i in items}
            for key, ord_, depth, page_id, title, path in db.execute(
                    "SELECT item_key, ord, depth, page_id, title, path FROM pages ORDER BY item_key, ord"):
                if key in by_key:
                    by_key[key].setdefault("pages", []).append(
                        {"ord": ord_, "depth": depth, "pageId": page_id, "title": title, "path": path})
        return {"meta": meta, "zimName": coll.pop("zimName", ""), "sourceDate": coll.pop("sourceDate", ""),
                "zimUuid": coll.pop("zimUuid", None),
                "collection": coll, "items": items}
    finally:
        db.close()


DATED = re.compile(r"_\d{4}-\d{2}$")


def zim_name_of(src):
    """`irp.fas.org_en_military-medicine` from `…/irp.fas.org_en_military-medicine_2026-10.zim`."""
    stem = urllib.parse.urlsplit(src).path.rsplit("/", 1)[-1] if src.startswith(("http://", "https://")) \
        else pathlib.Path(src).name
    return DATED.sub("", re.sub(r"\.zim$", "", stem))


def from_catalog(catalog_path, zim_name, src=None):
    """
    (the pack's sha256 for [src] when the catalog lists that file, the URL of its published `.gbooks`) from a catalog.
    The published `.gbooks` is the previous manifest for a rebuild: its keys are kept and drift is measured from it.
    """
    catalog = json.loads(pathlib.Path(catalog_path).read_text(encoding="utf-8"))
    sha, previous = None, None
    file_name = urllib.parse.urlsplit(src).path.rsplit("/", 1)[-1] if src else None
    for p in catalog.get("packs", []):
        if p.get("zimName") != zim_name:
            continue
        if file_name and any(u.endswith("/" + file_name) for u in p.get("urls", [])):
            sha = p.get("sha256")
        previous = previous or next((s["url"] for s in p.get("sidecars", []) if s.get("kind") == "gbooks"), None)
    return sha, previous


def fetch(url, folder):
    """Downloads a small file (a published `.gbooks`) into [folder]."""
    import urllib.request
    out = pathlib.Path(folder) / url.rsplit("/", 1)[-1]
    request = urllib.request.Request(url, headers={"User-Agent": zp.UA})
    with urllib.request.urlopen(request, timeout=120) as r:
        out.write_bytes(r.read())
    return out


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("name", help="the pack's ZIM name in book_packs.json, or `auto` to take it from SRC's file name")
    ap.add_argument("src", help="the ZIM: a local file or its URL")
    ap.add_argument("--catalog", help="a catalog.json: the source's sha256 (for a URL) and the published .gbooks as "
                                      "--previous, when they aren't given")
    ap.add_argument("--out", required=True, help="a .gbooks file (or .json, to review a manifest)")
    ap.add_argument("--source-sha256", help="the ZIM's sha256 (from the catalog), needed when SRC is a URL")
    ap.add_argument("--config", default=str(pathlib.Path(__file__).with_name("book_packs.json")))
    ap.add_argument("--previous", help="the pack's previous .gbooks (or .json): keys of moved files are kept")
    ap.add_argument("--hash", action="store_true", help="read every book whole for its sha256 (local or small packs)")
    ap.add_argument("--editions", help="a JSON file {item key: {url, sha256, bytes, title}} of reading editions")
    ap.add_argument("--sample", type=int, default=0, help="print N random items for grading")
    ap.add_argument("--no-body-check", action="store_true",
                    help="mindtouch: take Courses by the title rule alone, without reading 4-6 of their pages each")
    ap.add_argument("--elsewhere", help="mindtouch: a folder of the other LibreTexts packs' built .gbooks (their shelf "
                                        "pages count as shelf text; a pack set to coursesDropElsewhere drops the "
                                        "Courses they took)")
    a = ap.parse_args(argv)
    name = zim_name_of(a.src) if a.name == "auto" else a.name
    packs = json.loads(pathlib.Path(a.config).read_text(encoding="utf-8"))["packs"]
    if name not in packs:
        raise SystemExit(f"{name} isn't in {a.config}")
    cfg = packs[name]
    if a.catalog:
        sha, published = from_catalog(a.catalog, name, a.src)
        a.source_sha256 = a.source_sha256 or sha
        if not a.previous and published:
            import tempfile
            a.previous = str(fetch(published, tempfile.mkdtemp(prefix="gbooks-")))
    prev = read_gbooks(a.previous) if a.previous else None
    editions = json.loads(pathlib.Path(a.editions).read_text(encoding="utf-8")) if a.editions else None
    elsewhere = load_elsewhere(a.elsewhere, name) if a.elsewhere else None
    m = build(name, a.src, cfg, prev, hash_docs=a.hash, editions=editions, body_check=not a.no_body_check,
              elsewhere=elsewhere)
    out = pathlib.Path(a.out)
    if out.suffix == ".json":
        out.write_text(json.dumps(m, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    else:
        remote = a.src.startswith(("http://", "https://"))
        if remote and not a.source_sha256:
            raise SystemExit("a URL source needs --source-sha256 (the catalog's sha256 for that file)")
        sha = a.source_sha256 or sidecar_meta.sha256(a.src)
        source_name = urllib.parse.urlsplit(a.src).path.rsplit("/", 1)[-1] if remote else pathlib.Path(a.src).name
        write_gbooks(m, out, source_name, sha)
    print(json.dumps(m["stats"]))
    if a.sample:
        rnd = random.Random(16)
        for i in rnd.sample(m["items"], min(a.sample, len(m["items"]))):
            print(f'  [{i["titleSource"]:8}] {i["title"][:70]!r:72} {i.get("group","")[:20]:20} {i["path"][-45:]}')


if __name__ == "__main__":
    main(sys.argv[1:])
