#!/usr/bin/env python3
"""Builds, signs and verifies Granger's catalog of packs and models.

Packs come from Kiwix's OPDS catalog plus the hand-picked list in curated.json; each pack is pinned to
one snapshot by its sha256 from Kiwix's metalink file. Models are listed in curated.json as-is.

  catalog_gen.py keygen --out ~/.config/granger/catalog-signing.key   # once; prints the public key
  catalog_gen.py build  --curated tools/catalog-gen/curated.json --out catalog/catalog.json [--previous catalog/catalog.json]
  catalog_gen.py check-links catalog/catalog.json                       # HEADs every download URL (Plan DL)
  catalog_gen.py sign   --key ~/.config/granger/catalog-signing.key catalog/catalog.json
  catalog_gen.py verify --public-key catalog/public-key.txt catalog/catalog.json
  catalog_gen.py vectors --releases tools/vectors/releases --release-url URL catalog/catalog.json
                                         # puts the search vectors on an already-built catalog (Plan R1)
  catalog_gen.py cards --descriptor WORK/out/book-cards.release.json --release-url URL catalog/catalog.json
                                         # puts the book cards on an already-built catalog (GRA-226)
  catalog_gen.py sets catalog/catalog.json   # puts pack_sets.json's sets and subjects on a built catalog (Plan WF)
  catalog_gen.py domains catalog/catalog.json   # puts kiwix_families.json's domains on a built catalog's untagged packs (Plan LB)

With a "kiwix" setting in curated.json, every pack in Kiwix's catalog in one of its languages is listed too, when its
family has a row in the family table (kiwix_families.json) that gives its license and no hold. The curated rows win
for their own packs and are marked featured. `build` writes what it kept and left out to catalog/kiwix-report.txt.

Packs we build ourselves (tools/pack-builder) are listed with a "release" row in curated.json that names
their release descriptor; the hosted file's size is checked against it. A "books" row names the descriptor
of an e-book collection (`pack_builder.py describe-epubs`): every book becomes a catalog entry and the
collection gets a preset. "@<collection>" in a preset's items expands to that collection's book ids. A book's
`description` and `level` come from its descriptor.

Volumes (classics volumes spec, 2026-11-21): a books row whose descriptor lists `volumes` (Granger Classics, Clásicos
Granger) files each book under its volume: its `category` is the volume's title, while `domain` and `subjects` still
follow its section. Each volume gets a preset after the collection's, `<collection>-<volume id>`, titled
"<collection title>: <volume title>", with `setOf: <collection>`; released apps list it as one more set of books.
"@<collection>/<volume id>" in a curated preset or an onboarding use case expands to that volume's book ids, so older
apps read plain ids; readiness refuses it (its "@<collection>" already means the domain's books).

Book sets (Plan KB2 Task 3.2, African Storybook): a "bookSets" row names a descriptor as a books row does, plus `title`,
`language`, `shelf`, `license`, optional `provider` (else the descriptor's), `i18n` and `levelSets` ({"label": "Level
{n}", "i18n": {"es": "Nivel {n}"}}). Each becomes one entry of the top-level `bookSets` array, holding its own presets
and books. Released apps file every `books` entry into Granger Classics and skip keys they don't know, so a set must
never go in `books` (a books row with `shelf` or `levelSets` fails the build).

Search vectors (Plan R1): a "vectors" setting in curated.json names the folder of `tools/vectors/build.py`'s release
descriptors and the release URL their files are uploaded under; each descriptor's vectors go on the entries built from
its exact source file. `vectors` does the same to a catalog that's already built, with a fresh generatedAt.

Dead links (Plan DL): `check-links` asks every download URL, mirrors included, whether it is still there, and fails
listing the dead ones. It leaves `<file>.links-ok` holding the checked file's sha256; `sign` refuses a file without a
matching one, so a catalog is never signed with a link Kiwix has withdrawn (WikEM, 2026-10).

Book packs (Plan KB): a pack whose ZIM name pack_contents.json gives a book scraper (gutenberg2zim, nautiluszim) is marked
`content: "books"`; every pack carries its `flavour` ("maxi", "nopic", "mini" or blank). `zim_probe.py probe` refreshes
pack_contents.json from the packs themselves.

Wikipedia as one family (Plan WF): pack_sets.json (from `zim_probe.py titles`) names the sets, each a ladder of ZIM
names from smallest to biggest, and the subject packs with the share of their articles each slice lacks. Every
flavour of a slice gets `set`, `setRank`, `setLabel`, `articles` and the title "<set>: <label>"; every flavour of a
subject gets `subjectOf`, `adds` and `articles`, and a sample `sample: true`. Every flavour of a curated pack takes the
curated title less its flavour words ("WikiMed", never "WikiMed (no pictures)"). `build` applies them when curated.json
has a "sets" setting; `sets` applies them to a built catalog with a fresh generatedAt.

Languages (Plan L3): every `language` is BCP-47 primary subtags ("en", "es", "en,es" for Kiwix's "eng,spa"); `bcp47`
maps Kiwix's ISO 639-3 codes. English stays where it was, and `formatVersion` stays 1, so older builds still read the
catalog: a readiness domain keeps its English `essential` and `comprehensive` and gains `languages: {"es": {...}}`; a use
case keeps its English `items` and gains `languages: {"es": {"items": [...]}}`; and `efficient-<code>` and
`comprehensive-<code>` presets with `language` sit beside the English two. Copy keeps its English field and gains
`i18n: {"es": {"title": ..., "blurb": ...}}` (domains, presets, use cases, sets and their slices, curated packs); the app
shows the app language's copy and falls back to English. A family row's `flavours` lists the only flavours it lists
(the stale unflavoured `wiktionary_es_all`). `tier_sizes` takes a language, and `build` prints a table per language.

The app trusts only catalogs signed by the key whose public half is in catalog/public-key.txt.
"""
import argparse
import copy
import collections
import base64
import concurrent.futures
import datetime
import hashlib
import json
import os
import pathlib
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

FORMAT_VERSION = 1
OPDS_ENTRIES = "https://library.kiwix.org/catalog/v2/entries"
ACQUISITION = "http://opds-spec.org/acquisition/open-access"
ATOM = "{http://www.w3.org/2005/Atom}"
METALINK = "{urn:ietf:params:xml:ns:metalink}"
# Mirrors that have been around for years; the canonical download.kiwix.org URL already picks a nearby one.
STABLE_MIRRORS = ("ftpmirror.your.org", "dumps.wikimedia.org")
MAX_URLS = 3
SAFE_NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]*$")
REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
RELEASE_KEYS = ("id", "description", "language", "sizeBytes", "sha256", "urls", "snapshotDate",
                "hasFulltextIndex", "zimUuid", "zimName")
# Readiness (Plan H1): a Classics book's domain comes from its section; what isn't scripture or philosophy is literature.
# A descriptor whose manifest names each section's domain (Clásicos Granger, Plan L3) carries it per book, and that wins.
BOOK_DOMAINS = {"Scripture & religion": "thought", "Philosophy": "thought"}
BOOK_DOMAIN_DEFAULT = "literature"


# Plan L3: Kiwix's ISO 639-3 codes as BCP-47 primary subtags (every code in its catalog with a two-letter form, 2026-10-30).
# A code not in the table passes through: "mul", and the codes with no two-letter form ("nso", "efi").
ISO639_3 = {"afr": "af", "aka": "ak", "amh": "am", "ara": "ar", "aym": "ay", "aze": "az", "bel": "be", "ben": "bn",
            "bis": "bi", "bod": "bo", "bos": "bs", "bre": "br", "bul": "bg", "cat": "ca", "ces": "cs", "cym": "cy",
            "dan": "da", "deu": "de", "ell": "el", "eng": "en", "epo": "eo", "est": "et", "eus": "eu", "ewe": "ee",
            "fao": "fo", "fas": "fa", "fin": "fi", "fra": "fr", "fry": "fy", "gle": "ga", "glg": "gl", "guj": "gu",
            "hat": "ht", "hau": "ha", "heb": "he", "hin": "hi", "hrv": "hr", "hun": "hu", "hye": "hy", "ibo": "ig",
            "iku": "iu", "ina": "ia", "ind": "id", "isl": "is", "ita": "it", "jpn": "ja", "kan": "kn", "kat": "ka",
            "kaz": "kk", "khm": "km", "kik": "ki", "kin": "rw", "kor": "ko", "kur": "ku", "lao": "lo", "lat": "la",
            "lav": "lv", "lit": "lt", "lug": "lg", "mal": "ml", "mar": "mr", "mkd": "mk", "mlg": "mg", "mlt": "mt",
            "mon": "mn", "mri": "mi", "msa": "ms", "mya": "my", "nep": "ne", "nld": "nl", "nno": "nn", "nob": "nb",
            "nor": "no", "nya": "ny", "oci": "oc", "ori": "or", "orm": "om", "pol": "pl", "por": "pt", "pus": "ps",
            "que": "qu", "ron": "ro", "rus": "ru", "san": "sa", "sin": "si", "slk": "sk", "slv": "sl", "sme": "se",
            "sna": "sn", "snd": "sd", "sot": "st", "spa": "es", "sqi": "sq", "srp": "sr", "swa": "sw", "swe": "sv",
            "tam": "ta", "tel": "te", "tgk": "tg", "tgl": "tl", "tha": "th", "tir": "ti", "tsn": "tn", "tuk": "tk",
            "tur": "tr", "twi": "tw", "ukr": "uk", "urd": "ur", "uzb": "uz", "vie": "vi", "wol": "wo", "xho": "xh",
            "yid": "yi", "yor": "yo", "zho": "zh", "zul": "zu"}
LANGUAGE_CODE = re.compile(r"^[a-z]{2,3}$")


def bcp47(code):
    """[code] as BCP-47 primary subtags: "eng" -> "en", "eng,spa" -> "en,es" (order kept, duplicates dropped)."""
    codes = [ISO639_3.get(c.strip().lower(), c.strip().lower()) for c in (code or "").split(",") if c.strip()]
    return ",".join(dict.fromkeys(codes))


def http_get(url):
    request = urllib.request.Request(url, headers={"User-Agent": "granger-catalog-gen"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return response.read()


def http_head(url):
    """The Content-Length the URL finally serves, after redirects (GitHub releases redirect to a CDN)."""
    request = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "granger-catalog-gen"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return int(response.headers["Content-Length"])


def opds_entries(xml_bytes):
    entries = []
    for entry in ET.fromstring(xml_bytes).findall(f"{ATOM}entry"):
        def text(tag):
            return (entry.findtext(f"{ATOM}{tag}") or "").strip()
        link = next((l for l in entry.findall(f"{ATOM}link") if l.get("rel") == ACQUISITION), None)
        if link is None:
            continue
        href = link.get("href")
        entries.append({
            "uuid": text("id").removeprefix("urn:uuid:"),
            "title": text("title"),
            "summary": text("summary"),
            "language": bcp47(text("language")),
            "name": text("name"),
            "flavour": text("flavour"),
            "updated": text("updated"),
            "tags": text("tags").split(";"),
            "category": text("category"),
            # Kiwix linked the metalink until 2026-12, then the ZIM itself; the metalink is still beside it.
            "meta4": href if href.endswith(".meta4") else href + ".meta4",
            "length": int(link.get("length")),
        })
    return entries


def metalink(xml_bytes):
    file = ET.fromstring(xml_bytes).find(f"{METALINK}file")
    sha256 = next(h.text.strip() for h in file.findall(f"{METALINK}hash") if h.get("type") == "sha-256")
    urls = sorted(file.findall(f"{METALINK}url"), key=lambda u: int(u.get("priority", "999")))
    return {
        "name": file.get("name"),
        "size": int(file.findtext(f"{METALINK}size")),
        "sha256": sha256.lower(),
        "mirrors": [u.text.strip() for u in urls],
    }


def kiwix_feed(fetch=http_get):
    """Every entry in Kiwix's catalog, in one request."""
    return opds_entries(fetch(f"{OPDS_ENTRIES}?count=-1"))


def pack_entry(curated, fetch=http_get, feed=None):
    """A curated Kiwix pack: its newest snapshot, from [feed] when given, else from a query for its name."""
    name, flavour = curated["name"], curated.get("flavour", "")
    if feed is None:
        query = urllib.parse.urlencode({"name": name, "count": 50})
        feed = opds_entries(fetch(f"{OPDS_ENTRIES}?{query}"))
    matches = [e for e in feed if e["name"] == name and e["flavour"] == flavour]
    if not matches:
        raise SystemExit(f"{name} ({flavour or 'no flavour'}): not in the Kiwix catalog")
    return pin(max(matches, key=lambda e: e["updated"]), curated, fetch)


def pin(entry, row, fetch=http_get):
    """[entry] pinned to its snapshot's sha256 and mirrors; title, category and license come from [row]."""
    name, flavour = entry["name"], entry["flavour"]
    meta4_url = urllib.parse.urljoin(OPDS_ENTRIES, entry["meta4"])
    meta = metalink(fetch(meta4_url))
    # OPDS rounds the length to whole KiB; the metalink size is exact. Only a big gap means a mix-up.
    if abs(meta["size"] - entry["length"]) > entry["length"] // 100:
        raise SystemExit(f"{name}: OPDS says {entry['length']} bytes, metalink says {meta['size']}")
    canonical = meta4_url.removesuffix(".meta4").replace("://lb.download.kiwix.org/", "://download.kiwix.org/")
    stable = [u for u in meta["mirrors"]
              if u.startswith("https://") and urllib.parse.urlparse(u).hostname in STABLE_MIRRORS]
    result = {
        "id": f"{name}_{flavour}" if flavour else name,
        "title": gutenberg_title(name, entry["summary"]) if row.get("family") == "gutenberg" else row.get("title", entry["title"]),
        "description": row.get("description", gutenberg_subject(entry["summary"]) if row.get("family") == "gutenberg"
                               else entry["summary"]),
        "category": row["category"],
        "language": entry["language"],
        "sizeBytes": meta["size"],
        "sha256": meta["sha256"],
        "urls": ([canonical] + stable)[:MAX_URLS],
        "snapshotDate": entry["updated"][:10],
        "license": row["license"],
        "hasFulltextIndex": "_ftindex:yes" in entry["tags"],
        "topics": [],
        "zimUuid": entry["uuid"],
        "zimName": entry["name"],
        "featured": row.get("featured", False),
        "family": row.get("family", ""),
        # The readiness domain (spec §3.2); blank means storage only.
        "domain": row.get("domain") or "",
        # Plan KB: "books" for a bundle of books (gutenberg2zim, nautiluszim), and the flavour of a flavoured ZIM.
        "content": row.get("content") or "",
        "flavour": flavour if flavour in FLAVOURS else "",
    }
    if row.get("shelf"):  # Plan KB2: the Books shelf of a book pack (old apps ignore the key)
        result["shelf"] = row["shelf"]
    if row.get("provider"):  # Plan KB2: who made a book pack (old apps ignore the key)
        result["provider"] = row["provider"]
    if row.get("subjects"):  # Plan KB2 Task 4.8: Explore's subject ids (old apps ignore the key)
        result["subjects"] = check_subjects(result.get("id", "pack"), row["subjects"])
    if row.get("nonCommercial"):
        result["nonCommercial"] = True
    # Plan L3: a curated row's copy in other languages ("i18n": {"en": {"title": …}} on a Spanish pack).
    i18n = check_i18n(result["id"], row.get("i18n"))
    if i18n:
        result["i18n"] = i18n
    return result


# Plan KB Decision 2: the scrapers whose packs are bundles of books, each listing its own books; and the flavours.
BOOK_SCRAPERS = ("gutenberg2zim", "nautiluszim")
FLAVOURS = ("maxi", "nopic", "mini")
CONTENTS = "tools/catalog-gen/pack_contents.json"


def content_of(name, contents):
    """
    "books" when the pack named [name] was made by a book scraper, by its Scraper in [contents], else blank. papers2zim
    (Kiwix's Gutenberg packs from 2026-11) counts only for a `gutenberg_` pack, the only kind the app lists books of.
    """
    scraper = (contents or {}).get(name, "")
    if scraper.startswith("papers2zim"):
        return "books" if name.startswith("gutenberg_") else ""
    return "books" if scraper.startswith(BOOK_SCRAPERS) else ""


BOOKPACKS = "tools/bookpacks/book_packs.json"


def load_shelves(root=None, path=BOOKPACKS):
    """(Plan KB2) {ZIM name: shelf} for manifest packs and [(name prefix, shelf)] for list-carrying book packs."""
    file = pathlib.Path(root or REPO_ROOT) / path
    if not file.exists():
        return {}, []
    config = json.loads(file.read_text(encoding="utf-8"))
    return ({name: row["shelf"] for name, row in config.get("packs", {}).items() if row.get("shelf")},
            sorted(config.get("shelves", {}).items(), key=lambda kv: -len(kv[0])))


def shelf_of(name, content, shelves):
    """
    The Books shelf a book pack sits on (Plan KB2 Decision 4: literature, children, manuals, learning): a manifest
    pack's own, or a book pack's by name prefix (gutenberg_ → literature). Blank for every other pack.
    """
    by_name, prefixes = shelves
    if name in by_name:
        return by_name[name]
    if content == "books":
        return next((shelf for prefix, shelf in prefixes if name.startswith(prefix)), "")
    return ""


def stamp_shelves(packs, shelves, providers):
    """
    Puts each book pack's `shelf` and `provider` on [packs] in place, and takes them off any other pack (Plan KB2).
    Returns how many packs changed.
    """
    changed = 0
    for p in packs:
        name, content = p.get("zimName") or p["id"], p.get("content", "")
        before = (p.get("shelf", ""), p.get("provider", ""))
        for key, value in (("shelf", shelf_of(name, content, shelves)), ("provider", provider_of(name, content, providers))):
            if value:
                p[key] = value
            else:
                p.pop(key, None)
        changed += before != (p.get("shelf", ""), p.get("provider", ""))
    return changed


# Plan KB2 Task 4.8: Explore's subject ids, v1 (tools/subjects/subjects.json on ll-linked-library, e227798e). Ids are
# final and never renamed; display names live in that file and the app, not the catalog.
SUBJECT_IDS = ("history", "society", "business", "places", "science", "nature", "health", "technology", "art",
               "literature", "music", "film", "sports", "games", "religion", "languages", "food")


def check_subjects(scope, subjects):
    """[subjects] as a list after checking it holds 1–3 distinct ids from [SUBJECT_IDS]; a bad one fails the build."""
    subjects = list(subjects)
    bad = [s for s in subjects if s not in SUBJECT_IDS]
    if bad or not 1 <= len(subjects) <= 3 or len(set(subjects)) != len(subjects):
        raise SystemExit(f"{scope}: subjects must be 1-3 distinct ids of {SUBJECT_IDS}, got {subjects}")
    return subjects


def load_subjects(root=None, path=BOOKPACKS):
    """
    (Plan KB2 Task 4.8) {ZIM name: subjects} for manifest packs and [(prefix, subjects)] from `subjectsByPrefix` (list-
    carrying book packs by ZIM name, book sets by collection id), longest prefix first, every id checked.
    """
    file = pathlib.Path(root or REPO_ROOT) / path
    if not file.exists():
        return {}, []
    config = json.loads(file.read_text(encoding="utf-8"))
    by_name = {name: check_subjects(name, row["subjects"]) for name, row in config.get("packs", {}).items()
               if row.get("subjects")}
    prefixes = sorted(((k, check_subjects(k, v)) for k, v in config.get("subjectsByPrefix", {}).items()),
                      key=lambda kv: -len(kv[0]))
    return by_name, prefixes


# Gutenberg's Library of Congress classes (gutenberg_en_lcc-<class>) as subjects: two-letter exceptions, then letters.
LCC_SUBJECTS = {"hb": ["business"], "hc": ["business"], "hd": ["business"], "he": ["business"], "hf": ["business"],
                "hg": ["business"], "hj": ["business"], "pe": ["languages", "literature"],
                **{f"p{x}": ["literature", "languages"] for x in "abcdfghjklm"},
                "a": ["society"], "b": ["religion"], "c": ["history"], "d": ["history"], "e": ["history"],
                "f": ["history"], "g": ["places"], "h": ["society"], "j": ["society"], "k": ["society"],
                "l": ["society"], "m": ["music"], "n": ["art"], "p": ["literature"], "q": ["science"],
                "r": ["health"], "s": ["food", "nature"], "t": ["technology"], "u": ["history"], "v": ["history"],
                "z": ["literature"]}


def subjects_of(name, content, subjects):
    """
    Explore's subject ids for a book pack (Plan KB2 Task 4.8): a manifest pack's own; a Gutenberg LCC pack's by its
    class; else a book pack's by name prefix. Empty for every other pack (web packs are tagged elsewhere).
    """
    by_name, prefixes = subjects
    if name in by_name:
        return list(by_name[name])
    if content != "books":
        return []
    match = re.fullmatch(r"gutenberg_en_lcc-([a-z]+)", name)
    if match:
        lcc = match.group(1)
        found = LCC_SUBJECTS.get(lcc[:2]) or LCC_SUBJECTS.get(lcc[:1])
        if found:
            return list(found)
    return next((list(v) for prefix, v in prefixes if name.startswith(prefix)), [])


def book_subjects(category):
    """A Classics / Clásicos book's subjects from its section (Plan KB2 Task 4.8), by keyword; literature otherwise."""
    c = category.lower()
    for words, found in ((("libretti", "opera", "ópera"), ["literature", "music"]),
                         (("econom",), ["business", "society"]),
                         (("scripture", "religi", "philosoph", "filosof", "escritura"), ["religion"]),
                         (("histor", "biograf", "biograph", "crónica"), ["history"]),
                         (("politic", "polític", " law", "derecho"), ["society"]),
                         (("science", "ciencia"), ["science"])):
        if any(w in c for w in words):
            return list(found)
    return ["literature"]


def set_subjects(collection, subjects):
    """A book set's subjects by its collection id (`african-storybook-` prefix), or empty."""
    return next((list(v) for prefix, v in subjects[1] if collection.startswith(prefix)), [])


def stamp_subjects(catalog, subjects):
    """
    Puts `subjects` on each book pack, book and book set (and its books) of a built [catalog] in place. It never takes
    `subjects` off (web packs' subjects come from another tool). Returns how many entries changed.
    """
    changed = 0

    def put(item, value):
        nonlocal changed
        if value and item.get("subjects") != value:
            item["subjects"] = value
            changed += 1

    for p in catalog.get("packs", []):
        put(p, subjects_of(p.get("zimName") or p["id"], p.get("content", ""), subjects))
    for b in catalog.get("books", []):
        put(b, book_subjects(b.get("category", "")))
    for s in catalog.get("bookSets", []):
        value = set_subjects(s["id"], subjects)
        put(s, value)
        for b in s.get("books", []):
            put(b, value)
    return changed


def load_contents(root=None, path=CONTENTS):
    """pack_contents.json's {ZIM name: scraper}; empty when there's no such file."""
    file = pathlib.Path(root or REPO_ROOT) / path
    return json.loads(file.read_text(encoding="utf-8"))["packs"] if file.exists() else {}


# Plan GB: the two everything-packs, whose summaries describe the producer rather than a subject.
GUTENBERG_EVERYTHING = {
    "gutenberg_en_all": "Every English book",
    "gutenberg_es_all": "Todos los libros en español",  # Plan L3: named in its own language, as the app's GutenbergNames
    "gutenberg_mul_all": "Every book, all languages",
}


def gutenberg_subject(summary):
    """The subject in a Gutenberg pack's OPDS summary: "Law", which papers2zim writes as "Project Gutenberg books: Law"."""
    return re.sub(r"^Project Gutenberg books:\s*", "", summary.strip(), flags=re.IGNORECASE)


def gutenberg_title(name, summary):
    """
    A Project Gutenberg pack's title (Plan GB Decision 2): "{Subject} · Project Gutenberg", its subject the OPDS
    summary with its first letter capitalised. Every pack is titled "Project Gutenberg Library" in Kiwix's catalog.
    The app's `GutenbergNames` follows the same rule for an installed pack.
    """
    subject = GUTENBERG_EVERYTHING.get(name) or gutenberg_subject(summary)
    subject = subject[:1].upper() + subject[1:]
    return f"{subject} · Project Gutenberg" if subject else "Project Gutenberg"


def family_of(entry, families):
    """The first family-table row that matches [entry]'s ZIM name (or its Kiwix category), else None."""
    for row in families:
        match = row["match"]
        if isinstance(match, dict):
            if entry["category"] == match["kiwixCategory"]:
                return row
        elif re.match(match, entry["name"]):
            return row
    return None


def kiwix_copy(name, copy):
    """
    The "kiwix" setting's `copy` for one ZIM name: Kiwix's own title or description replaced where it reads wrong
    ("Equipo por Wikipedia" for the computing pack), on every flavour, without making the pack a curated row (which
    would mark it featured). Only `title` and `description`, as non-blank strings.
    """
    if not isinstance(copy, dict) or not copy or set(copy) - {"title", "description"} or \
            any(not isinstance(v, str) or not v.strip() for v in copy.values()):
        raise SystemExit(f"kiwix copy {name}: only a non-blank title and description, got {copy!r}")
    return dict(copy)


def load_providers(root=None, path=BOOKPACKS):
    """
    (Plan KB2 review) {ZIM name: provider} for manifest packs and [(name prefix, provider)] for list-carrying book
    packs (`providers` in book_packs.json), the same shape as [load_shelves].
    """
    file = pathlib.Path(root or REPO_ROOT) / path
    if not file.exists():
        return {}, []
    config = json.loads(file.read_text(encoding="utf-8"))
    return ({name: row["provider"] for name, row in config.get("packs", {}).items() if row.get("provider")},
            sorted(config.get("providers", {}).items(), key=lambda kv: -len(kv[0])))


def provider_of(name, content, providers):
    """
    Who made a book pack, for the app's "From Kiwix · <provider>" (Plan KB2): a manifest pack's own, or a book pack's by
    name prefix (gutenberg_ → Project Gutenberg). Blank for every other pack. [shelf_of]'s rule, over `providers`.
    """
    return shelf_of(name, content, providers)


def kiwix_entries(config, families, feed, curated_keys, fetch=http_get, workers=8, tries=3, sleep=time.sleep,
                  contents=None, shelves=({}, []), providers=({}, []), subjects=({}, [])):
    """
    Every pack in [feed] in one of the configured languages whose family has a license and no hold, pinned, except
    the curated ones ([curated_keys], (name, flavour) pairs). Returns (packs, report lines).
    """
    languages = {bcp47(code) for code in config["languages"]}
    newest = {}
    for e in feed:
        if languages & set(e["language"].split(",")):
            key = (e["name"], e["flavour"])
            if key not in newest or e["updated"] > newest[key]["updated"]:
                newest[key] = e
    kept, held, no_row, no_license, unsafe = [], {}, {}, {}, []
    for key, e in sorted(newest.items()):
        if key in curated_keys:
            continue
        row = family_of(e, families)
        family = row["family"] if row else e["name"].split("_")[0]
        if row is None:
            no_row[family] = no_row.get(family, 0) + 1
        elif row.get("hold") or ("flavours" in row and e["flavour"] not in row["flavours"]):
            hold = row.get("hold") or "flavour"  # Plan L3: a row's `flavours` are the only ones it lists
            held.setdefault(hold, {}).setdefault(family, 0)
            held[hold][family] += 1
        elif not row.get("license"):
            no_license[family] = no_license.get(family, 0) + 1
        elif not SAFE_NAME.match(f"{e['name']}_{e['flavour']}" if e["flavour"] else e["name"]):
            unsafe.append(e["name"])
        else:
            kept.append((e, row))

    def pin_with_retries(item):
        e, row = item
        fields = {"family": row["family"], "category": row["category"], "license": row["license"],
                  "nonCommercial": row.get("nonCommercial", False), "domain": row.get("domain"),
                  "content": content_of(e["name"], contents)}
        fields["shelf"] = shelf_of(e["name"], fields["content"], shelves)
        fields["provider"] = provider_of(e["name"], fields["content"], providers)
        fields["subjects"] = subjects_of(e["name"], fields["content"], subjects)
        for attempt in range(tries):
            try:
                return pin(e, fields, fetch), None
            except SystemExit as error:  # a size mix-up won't fix itself
                return None, f"{e['name']} {e['flavour']}: {error}"
            except Exception as error:
                if attempt == tries - 1:
                    return None, f"{e['name']} {e['flavour']}: {error}"
                sleep(2 ** attempt)

    with concurrent.futures.ThreadPoolExecutor(workers) as pool:
        results = list(pool.map(pin_with_retries, kept))
    # Kiwix sometimes renames a ZIM (gardenology_en_all became gardenology.org_en_all "full", 2026-12). Phones and
    # presets know a pack by its id, so "renamed" ({new id: our id}) keeps it; zimName stays the file's own.
    renamed = config.get("renamed", {})
    for p, _ in results:
        if p:
            p["id"] = renamed.get(p["id"], p["id"])
    copy = config.get("copy", {})
    for p, _ in results:
        if p and p["zimName"] in copy:
            p.update(kiwix_copy(p["zimName"], copy[p["zimName"]]))
    packs = sorted((p for p, _ in results if p), key=lambda p: (p["category"], p["title"].lower(), p["id"]))
    failed = [f for _, f in results if f]

    report = [f"Kiwix packs in {', '.join(sorted(config['languages']))}: {len(newest)}; listed {len(packs)}, "
              f"curated {len(curated_keys & set(newest))}"]
    if len(languages) > 1:  # Plan L3: a multilingual pack counts in each of its languages
        for code in sorted(languages):
            has = [k for k, e in newest.items() if code in e["language"].split(",")]
            report.append(f"  {code}: {len(has)}; listed {sum(1 for p in packs if code in p['language'].split(','))}, "
                          f"curated {len(curated_keys & set(has))}")
    report.append("")
    by_family = {}
    for p in packs:
        by_family[(p["category"], p["family"])] = by_family.get((p["category"], p["family"]), 0) + 1
    report += ["Listed, by category and family:"] + [f"  {c} / {f}: {n}" for (c, f), n in sorted(by_family.items())]
    by_domain = {}
    for p in packs:
        by_domain[p["domain"] or "(storage only)"] = by_domain.get(p["domain"] or "(storage only)", 0) + 1
    books = sorted(p["id"] for p in packs if p["content"] == "books")
    report += ["", f"Book packs (Plan KB): {len(books)}"] + [f"  {b}" for b in books]
    report += ["", "Listed, by readiness domain:"] + [f"  {d}: {n}" for d, n in sorted(by_domain.items())]
    for hold, counts in sorted(held.items()):
        report += ["", f"Held back ({hold}): {sum(counts.values())}"] + [f"  {f}: {n}" for f, n in sorted(counts.items())]
    report += ["", f"No license found: {sum(no_license.values())}"] + [f"  {f}: {n}" for f, n in sorted(no_license.items())]
    report += ["", f"No family-table row: {sum(no_row.values())}"] + [f"  {f}: {n}" for f, n in sorted(no_row.items())]
    report += ["", f"Unsafe ids: {len(unsafe)}"] + [f"  {n}" for n in unsafe]
    report += ["", f"Failed to pin: {len(failed)}"] + [f"  {f}" for f in failed]
    return packs, report


def release_entry(curated, head=http_head, root=None):
    """A pack we build and host ourselves, from the descriptor `pack_builder.py describe` wrote."""
    path = pathlib.Path(root or REPO_ROOT) / curated["release"]
    descriptor = json.loads(path.read_text(encoding="utf-8"))
    missing = [key for key in RELEASE_KEYS if key not in descriptor]
    if missing:
        raise SystemExit(f"{path}: missing {missing}")
    if not descriptor["urls"] or not all(u.startswith("https://") for u in descriptor["urls"]):
        raise SystemExit(f"{path}: every URL must be https, got {descriptor['urls']}")
    for url in descriptor["urls"]:
        served = head(url)
        if served != descriptor["sizeBytes"]:
            raise SystemExit(f"{url} serves {served} bytes; the descriptor says {descriptor['sizeBytes']}")
    return with_i18n({
        "id": descriptor["id"],
        "title": curated["title"],
        "description": descriptor["description"],
        "category": curated["category"],
        "language": bcp47(descriptor["language"]),
        "sizeBytes": descriptor["sizeBytes"],
        "sha256": descriptor["sha256"],
        "urls": descriptor["urls"],
        "snapshotDate": descriptor["snapshotDate"],
        "license": curated["license"],
        "hasFulltextIndex": descriptor["hasFulltextIndex"],
        "topics": [],
        "zimUuid": descriptor["zimUuid"],
        "zimName": descriptor["zimName"],
        "featured": False,
        "family": "",
        "domain": curated.get("domain", ""),
        "content": curated.get("content", ""),
        "flavour": "",
    }, check_i18n(descriptor["id"], curated.get("i18n")))


BOOK_KEYS = ("releaseDate", "collection", "books")
BOOK_FIELDS = ("id", "title", "author", "language", "sizeBytes", "sha256", "urls", "published", "section")


def book_entries(curated, head=http_head, root=None):
    """Every e-book of a release descriptor `pack_builder.py describe-epubs` wrote, as (collection, entries)."""
    path = pathlib.Path(root or REPO_ROOT) / curated["bookRelease"]
    descriptor = json.loads(path.read_text(encoding="utf-8"))
    missing = [key for key in BOOK_KEYS if key not in descriptor]
    if missing:
        raise SystemExit(f"{path}: missing {missing}")
    with concurrent.futures.ThreadPoolExecutor(16) as pool:  # one at a time, 1,700 books took 20 minutes
        sizes = {b.get("id"): [(u, pool.submit(head, u)) for u in b.get("urls", []) if u.startswith("https://")]
                 for b in descriptor["books"]}
    entries = []
    for book in descriptor["books"]:
        missing = [key for key in BOOK_FIELDS if key not in book]
        if missing:
            raise SystemExit(f"{path}: {book.get('id')}: missing {missing}")
        if not book["urls"] or not all(u.startswith("https://") for u in book["urls"]):
            raise SystemExit(f"{path}: {book['id']}: every URL must be https, got {book['urls']}")
        for url, size in sizes[book["id"]]:
            served = size.result()
            if served != book["sizeBytes"]:
                raise SystemExit(f"{url} serves {served} bytes; the descriptor says {book['sizeBytes']}")
        entry = {
            "id": book["id"], "title": book["title"], "author": book["author"],
            "description": book.get("description") or "",
            # Classics volumes: the book is filed under its volume; domain and subjects stay with its section.
            "category": book.get("volume") or book["section"], "language": bcp47(book["language"]),
            "sizeBytes": book["sizeBytes"],
            "sha256": book["sha256"], "urls": book["urls"], "releaseDate": book.get("releaseDate") or descriptor["releaseDate"],
            "license": curated["license"], "collection": descriptor["collection"],
            "published": book["published"],
            "domain": book.get("domain") or BOOK_DOMAINS.get(book["section"], BOOK_DOMAIN_DEFAULT),
            "subjects": book_subjects(book["section"]),  # Plan KB2 Task 4.8 (a set's books take the set's instead)
        }
        # Plan KB2 (African Storybook): a reading level, when the set has them (its shelf is the set's).
        if book.get("level") is not None:
            entry["level"] = book["level"]
        entries.append(entry)
    return descriptor["collection"], entries


def level_presets(name, row, entries):
    """
    Plan KB2: a set per reading level beside a collection's all-books preset, when its books row has `levelSets`
    ({"label": "Level {n}", "i18n": {"es": "Nivel {n}"}}): `<collection>-level-<n>`, titled "<row title>: Level n",
    with the row's copy in each of its languages ("African Storybook · inglés: Nivel n").
    """
    levels = row.get("levelSets")
    if not levels:
        return []
    label, labels = levels.get("label", "Level {n}"), levels.get("i18n") or {}
    title = row.get("title") or name
    by_level = {}
    for e in entries:
        if e.get("level") is None:
            raise SystemExit(f"books {name}: {e['id']} has no level, but the row asks for level sets")
        by_level.setdefault(e["level"], []).append(e["id"])
    presets = []
    for n in sorted(by_level):
        preset = {"id": f"{name}-level-{n}", "title": f"{title}: {label.format(n=n)}", "items": by_level[n],
                  "level": n, "setOf": name}
        if row.get("language"):
            preset["language"] = bcp47(row["language"])
        i18n = {code: {"title": f"{copy['title']}: {labels.get(code, label).format(n=n)}"}
                for code, copy in (row.get("i18n") or {}).items() if copy.get("title")}
        presets.append(with_i18n(preset, check_i18n(f"books {name} level {n}", i18n or None)))
    return presets


def volume_presets(name, row, descriptor, entries):
    """
    Classics volumes: one preset per volume of a descriptor that lists `volumes`, in its order, after the collection's
    all-books preset: `<collection>-<volume id>`, "<descriptor title>: <volume title>", `setOf: <collection>`, the row's
    language and the volume's copy in each of its languages. The volumes must hold every book exactly once.
    Returns (presets, {"<collection>/<volume id>": [book ids]}).
    """
    volumes = descriptor.get("volumes")
    if not volumes:
        return [], {}
    title = descriptor.get("title") or row.get("title") or name
    known = {b["id"]: b.get("volumeId") for b in descriptor["books"]}
    by_volume = {v["id"]: [] for v in volumes}
    if len(by_volume) != len(volumes):
        raise SystemExit(f"books {name}: a volume is listed twice")
    for e in entries:
        vid = known.get(e["id"])
        if vid not in by_volume:
            raise SystemExit(f"books {name}: {e['id']} is in no listed volume ({vid!r})")
        by_volume[vid].append(e["id"])
    presets, tokens = [], {}
    for v in volumes:
        items = by_volume[v["id"]]
        if not items:
            raise SystemExit(f"books {name}: volume {v['id']!r} holds no books")
        preset = {"id": f"{name}-{v['id']}", "title": f"{title}: {v['title']}", "items": items, "setOf": name}
        if row.get("language"):
            preset["language"] = bcp47(row["language"])
        i18n = {code: {"title": f"{title}: {copy['title']}"} for code, copy in (v.get("i18n") or {}).items()
                if copy.get("title")}
        presets.append(with_i18n(preset, check_i18n(f"books {name} volume {v['id']}", i18n or None)))
        tokens[f"{name}/{v['id']}"] = items
    return presets, tokens


SET_ROW_KEYS = ("bookRelease", "license", "title", "language", "shelf")


def book_set(row, head=http_head, root=None):
    """
    Plan KB2 Task 3.2: one `bookSets` entry (African Storybook, one per language) from a curated `bookSets` row, which
    names a release descriptor as a `books` row does. Released apps file every `books` entry into Granger Classics, and
    one catalog serves every app version, so a set's books live inside the set, in a top-level array old apps skip
    (their parser reads only the keys it knows). Its presets (all books, then one per level) live inside it too: an old
    app's `presets` would keep such a preset with its unknown items filtered out, an empty set on Granger's screen.

    {id, title, language, shelf, provider, license, description, i18n?, presets: [...], books: [BookEntry-shaped]}.
    The id is the descriptor's `collection` (`african-storybook-en`); `provider` is the row's, else the descriptor's.
    """
    missing = [key for key in SET_ROW_KEYS if not row.get(key)]
    if missing:
        raise SystemExit(f"bookSets {row.get('bookRelease')}: missing {missing}")
    descriptor = json.loads((pathlib.Path(root or REPO_ROOT) / row["bookRelease"]).read_text(encoding="utf-8"))
    collection, entries = book_entries(row, head, root)
    provider = row.get("provider") or descriptor.get("provider") or ""
    if not provider:
        raise SystemExit(f"bookSets {collection}: no provider in the row or its descriptor")
    language = bcp47(row["language"])
    i18n = check_i18n(f"bookSets {collection}", row.get("i18n"))
    subjects = check_subjects(f"bookSets {collection}", row["subjects"]) if row.get("subjects") else \
        set_subjects(collection, load_subjects(root))
    if subjects:  # Plan KB2 Task 4.8: the set and each of its books carry the set's subjects
        for e in entries:
            e["subjects"] = subjects
    everything = with_i18n({"id": collection, "title": row["title"], "items": [e["id"] for e in entries],
                            "language": language}, i18n)
    return with_i18n({
        "id": collection, "title": row["title"], "language": language, "shelf": row["shelf"], "provider": provider,
        "license": row["license"], "description": row.get("description", ""),
        **({"subjects": subjects} if subjects else {}),
        "presets": [everything] + level_presets(collection, row, entries),
        "books": entries,
    }, i18n)


def book_sets_of(curated, other_ids, head=http_head, root=None):
    """
    The `bookSets` entries of [curated]'s `bookSets` rows. A set's books and presets are its own: their ids must be safe
    file names and clash with nothing in [other_ids] (the catalog's packs, models, books and voices) or each other.
    """
    sets = [book_set(row, head, root) for row in curated.get("bookSets", [])]
    set_books = [b for s in sets for b in s["books"]]
    for book in set_books:
        if not SAFE_NAME.match(book["id"]):
            raise SystemExit(f"unsafe id: {book['id']!r}")
    # (A set's id is its all-books preset's id, so the presets stand for it.)
    set_ids = [b["id"] for b in set_books] + [p["id"] for s in sets for p in s["presets"]]
    seen, clashes = set(), set()
    for i in set_ids + list(other_ids):
        (clashes if i in seen else seen).add(i)
    if clashes:
        raise SystemExit(f"bookSets: duplicate ids {sorted(clashes)[:10]}")
    return sets


def apply_book_sets(catalog, curated, head=http_head, root=None):
    """
    Plan KB2: puts [curated]'s book sets on an already-built [catalog] in place (replacing any it had), without a full
    `build --previous`, which would also move every Kiwix pack to its newest safe snapshot. Returns the sets.
    """
    others = [i["id"] for key in ("packs", "models", "books", "voices") for i in catalog.get(key, [])]
    others += [p["id"] for p in catalog.get("presets", [])]
    sets = book_sets_of(curated, others, head, root)
    if sets:
        catalog["bookSets"] = sets
    else:
        catalog.pop("bookSets", None)
    return sets


# Readiness tier budgets for English, (Efficient, Comprehensive) bytes as tier_sizes counts them ("All"). With pictures by
# default (Neal, 2026-10-28), the 14.8 GB English Wiktionary accepted (Neal, 2026-11-09), and Efficient raised to 19 GB
# when iFixit's 2026-12 file took it to 18.6 GB (Neal, 2026-12-19: "raise Efficient to 19 GB"). Comprehensive raised from
# 107 to 115 GB when the Top 1M snapshot's new sidecars took it to 111.8 GB (Neal, 2026-12-26). Efficient raised to 20 GB
# when the December Kiwix files took it to 19.5 GB (Neal, 2026-12-28: "Up efficient to 20gb").
TIER_BUDGETS = {"en": (20e9, 115e9)}

PIN_KEYS = ("sha256", "sizeBytes", "urls", "snapshotDate", "zimUuid", "hasFulltextIndex")


def pack_id(name, flavour):
    return f"{name}_{flavour}" if flavour else name


def settle_flavours(feed, known_ids):
    """
    Kiwix sometimes adds a flavour to a ZIM that had none (wikipedia_en_100 became wikipedia_en_100 "full", 2026-11).
    Phones know a pack by its id, so when the name alone is a known id, the name's only entries all carry one new
    flavour and that longer id isn't known, the entries go on without it. Anything less clear is left as Kiwix has it.
    """
    flavours = {}
    for e in feed:
        flavours.setdefault(e["name"], set()).add(e["flavour"])
    return [{**e, "flavour": ""} if e["flavour"] and flavours[e["name"]] == {e["flavour"]} and e["name"] in known_ids
            and pack_id(e["name"], e["flavour"]) not in known_ids else e for e in feed]


def withdrawn_packs(feed, previous, dropped=(), status=None, sleep=time.sleep, renamed={}):
    """
    The [previous] catalog's Kiwix packs that are no longer in [feed]. Kiwix takes a pack off its catalog before (or
    without) deleting the file, and one missing pack must not stop a build, so a pack stays listed, as it was, for as
    long as a link of its file answers (links that don't are left out). [dropped] (curated.json, kiwix.dropped) are the
    ids to let go. Returns (packs by id, hold records as [hold_back]'s, reason "withdrawn"; "held" False when no link
    answers and the pack goes).
    """
    status = status or http_status
    listed = {pack_id(e["name"], e["flavour"]) for e in feed}
    listed = {renamed.get(i, i) for i in listed}
    kept, records = {}, []
    for p in previous.get("packs", []):
        kiwix = any("://download.kiwix.org/" in u for u in p.get("urls", []))
        if not kiwix or p["id"] in listed or p["id"] in dropped:
            continue
        dead = {u for u, _ in dead_links(p["urls"], status, sleep=sleep)}
        alive = [u for u in p["urls"] if u not in dead]
        if alive:
            kept[p["id"]] = {**copy.deepcopy(p), "urls": alive}
        snapshot = p.get("snapshotDate")
        records.append({"zim": p.get("zimName") or p["id"], "ids": [p["id"]], "from": snapshot, "to": None,
                        "reasons": ["withdrawn"], "held": bool(alive), "toUrl": None, "toSha256": None,
                        "text": f"  {p['id']}: not in Kiwix's catalog; " +
                                (f"kept at {snapshot}, its file still answers" if alive else "dropped, its file is gone too")})
    return kept, records


def format_of(scraper):
    """The tool and major version a pack's Scraper metadata names first: "mwoffliner 2.1.1" -> "mwoffliner 2"."""
    m = re.match(r"\s*([^\s,]+?)(?:[\s-]+v?(\d+)\S*)?(?:[\s,]|$)", scraper or "")
    return " ".join(x for x in m.groups() if x) if m else ""


def format_check(contents, accepted=None):
    """
    A pack's links can answer while its insides changed: in November 2026 Kiwix rebuilt its Gutenberg packs with
    papers2zim, without the book list the app reads. Returns check(zim name, new Scraper) -> why the app may not read
    it, or None. Fine is the tool the pack had ([contents], pack_contents.json) in a major version some published pack
    already has, or a format [accepted] (curated.json, kiwix.acceptedFormats) lists for the old tool once the app was
    tried with it. A pack that is new to the catalog needs a format some published pack has.
    """
    known = {format_of(s) for s in contents.values()} - {""}
    accepted = accepted or {}

    def check(name, scraper):
        new, old = format_of(scraper), format_of(contents.get(name))
        if not new:
            return None if not contents.get(name) else "its new file names no tool"
        tool = old.split(" ")[0]
        if new in accepted.get(tool, ()) or new in known and (not old or new.split(" ")[0] == tool):
            return None
        return f"made by {new}" + (f", not {old}" if old else "") + " (try the app with it first)"
    return check


def read_scraper(url):
    """The Scraper metadata of the ZIM at [url], by small range reads."""
    import zim_probe
    record = zim_probe.probe(url)
    if record.get("error"):
        raise OSError(record["error"])
    return zim_probe.scraper_of(record)


def hold_formats(packs, previous, check, scraper=read_scraper, workers=8):
    """
    Reads the Scraper of every pack in [packs] whose file isn't the [previous] catalog's, and runs [check]
    ([format_check]) on it. Returns {pack id: why} for the ones that should wait; a file that can't be read waits too.
    """
    before = {p["id"]: p.get("sha256") for p in previous.get("packs", [])}
    moved = [p for p in packs if p.get("zimName") and before.get(p["id"]) != p.get("sha256")
             and any("://download.kiwix.org/" in u for u in p.get("urls", []))]

    def why(p):
        try:
            return check(p["zimName"], scraper(p["urls"][0]))
        except Exception as e:  # noqa: BLE001 - a mirror's hiccup: the next run reads it
            return f"its new file couldn't be read ({type(e).__name__})"
    # One file speaks for a ZIM's other flavours, which Kiwix makes in the same run and which move together.
    first = {}
    for p in sorted(moved, key=lambda p: p["sizeBytes"]):
        first.setdefault((p["zimName"], p.get("snapshotDate", "")[:7]), p)
    with concurrent.futures.ThreadPoolExecutor(workers) as pool:
        reasons = dict(zip(first, pool.map(why, first.values())))
    found = {p["id"]: reasons[(p["zimName"], p.get("snapshotDate", "")[:7])] for p in moved}
    return {pid: w for pid, w in found.items() if w}


def hold_back(packs, previous, derived, status=None, sleep=time.sleep, formats=None):
    """
    Upkeep (2026-11-09): a pack moves to a newer snapshot only when that is safe; otherwise it keeps the [previous]
    catalog's pin (PIN_KEYS) and a report line says why. Unsafe means either
      - a link of the new file doesn't answer yet (Kiwix's redirector sends some downloads to mirrors that haven't
        synced a file published days ago), or
      - the pack carried search vectors or a time index and no descriptor is built from the new file yet, so the move
        would silently drop them. [derived] maps "vectors" / "timeIndex" to the sourceSha256s descriptors exist for, or
      - the new file is in a format the app wasn't tried with ([formats], from [hold_formats]).
    Flavours of one ZIM name move together, since vectors and time indexes are shared across them. A pack is held only
    when its previous file still answers; if that is gone too it moves anyway, and the line says so.
    Returns one record per ZIM name held or forced: {"zim", "ids", "from", "to", "reasons" (of "mirror", "vectors",
    "timeIndex", "format" or a sidecar kind), "held" (False when the previous file was gone too), "text" (the report line)}; packs change in place.
    """
    status = status or http_status
    before = {p["id"]: p for p in previous.get("packs", [])}
    groups = {}
    for p in packs:
        groups.setdefault(p.get("zimName") or p["id"], []).append(p)
    lines = []
    for name, group in sorted(groups.items()):
        moved = [p for p in group if p["id"] in before and p.get("sha256") != before[p["id"]].get("sha256")]
        if not moved:
            continue
        why, reasons = [], []
        for key, label in (("vectors", "search vectors"), ("timeIndex", "time index")):
            if any(before[p["id"]].get(key) for p in group if p["id"] in before) and \
                    not any(p.get("sha256") in derived.get(key, ()) for p in group):
                why.append(f"would drop its {label} (rebuild for the new file)")
                reasons.append(key)
        # Each sidecar kind the pack carried needs a descriptor built from the new file too (Linked Library spec §5.2).
        carried = sorted({s["kind"] for p in group if p["id"] in before for s in before[p["id"]].get("sidecars", [])})
        for kind in carried:
            if not any((kind, p.get("sha256")) in derived.get("sidecars", ()) for p in group):
                why.append(f"would drop its {kind} sidecar (rebuild for the new file)")
                reasons.append(kind)
        new_format = next((formats[p["id"]] for p in moved if p["id"] in (formats or {})), None)
        if new_format:
            why.append(new_format)
            reasons.append("format")
        dead = dead_links([u for p in moved for u in p.get("urls", [])], status, sleep=sleep)
        if dead:
            why.append(f"{len(dead)} link(s) not answering yet ({dead[0][0].split('/')[2]}: {dead[0][1]})")
            reasons.append("mirror")
        if not why:
            continue
        old, new = before[moved[0]["id"]].get("snapshotDate"), moved[0].get("snapshotDate")
        record = {"zim": name, "ids": [p["id"] for p in moved], "from": old, "to": new, "reasons": reasons,
                  # Plan KB2: the new file, for a sidecar rebuild (and upkeep's dry manifest build) before it's pinned
                  "toUrl": (moved[0].get("urls") or [None])[0], "toSha256": moved[0].get("sha256")}
        if dead_links([u for p in moved for u in before[p["id"]].get("urls", [])], status, sleep=sleep):
            lines.append({**record, "held": False,
                          "text": f"  {name}: moved to {new} anyway, {old} no longer answers; " + "; ".join(why)})
            continue
        for p in moved:
            p.update({k: before[p["id"]][k] for k in PIN_KEYS if k in before[p["id"]]})
            for k in PIN_KEYS:
                if k not in before[p["id"]]:
                    p.pop(k, None)
        lines.append({**record, "held": True, "text": f"  {name}: held at {old}, not {new}: " + "; ".join(why)})
    return lines


def build(curated, fetch=http_get, now=None, head=http_head, report=None, root=None, previous=None, status=None,
          holds=None, scraper=read_scraper):
    """
    The catalog. With a "kiwix" setting, the Kiwix report's lines are appended to [report]. With a [previous] catalog,
    packs whose newer snapshot isn't safe to take yet keep their previous pin ([hold_back]); their records are appended
    to [holds]. A pack Kiwix no longer lists stays while its file answers ([withdrawn_packs]).
    """
    gone = []
    now = now or datetime.datetime.now(datetime.timezone.utc)
    kiwix = curated.get("kiwix")
    if kiwix is None:
        packs = [release_entry(c, head) if "release" in c else pack_entry(c, fetch) for c in curated["packs"]]
    else:
        families = json.loads((pathlib.Path(root or REPO_ROOT) / kiwix["families"]).read_text(encoding="utf-8"))["families"]
        curated_ids = {pack_id(c["name"], c.get("flavour", "")) for c in curated["packs"] if "release" not in c}
        feed = settle_flavours(kiwix_feed(fetch), curated_ids | {p["id"] for p in (previous or {}).get("packs", [])})
        withdrawn = {}
        if previous is not None:
            withdrawn, gone = withdrawn_packs(feed, previous, kiwix.get("dropped", ()), status,
                                              renamed=kiwix.get("renamed", {}))
        contents = load_contents(root, kiwix.get("contents", CONTENTS))
        by_key = {(e["name"], e["flavour"]): e for e in feed}
        packs = []
        for c in curated["packs"]:
            if "release" in c:
                packs.append(release_entry(c, head))
                continue
            stays = withdrawn.pop(pack_id(c["name"], c.get("flavour", "")), None)
            if stays:
                packs.append(stays)
                continue
            sample = by_key.get((c["name"], c.get("flavour", "")))
            row = family_of(sample, families) if sample else None
            packs.append(pack_entry({**c, "featured": True, "family": row["family"] if row else "",
                                     "domain": c.get("domain", row.get("domain") if row else ""),
                                     "content": content_of(c["name"], contents),
                                     "shelf": c.get("shelf") or shelf_of(c["name"], content_of(c["name"], contents),
                                                                         load_shelves(root)),
                                     "provider": c.get("provider") or provider_of(
                                         c["name"], content_of(c["name"], contents), load_providers(root)),
                                     "subjects": c.get("subjects") or subjects_of(
                                         c["name"], content_of(c["name"], contents), load_subjects(root))}, fetch, feed))
        curated_keys = {(c["name"], c.get("flavour", "")) for c in curated["packs"] if "release" not in c}
        bulk, lines = kiwix_entries(kiwix, families, feed, curated_keys, fetch, contents=contents,
                                    shelves=load_shelves(root), providers=load_providers(root),
                                    subjects=load_subjects(root))
        packs += sorted(bulk + list(withdrawn.values()), key=lambda p: (p["category"], p["title"].lower(), p["id"]))
        if report is not None:
            report += lines
    if previous is not None:
        base = pathlib.Path(root or REPO_ROOT)
        derived = {}
        if "vectors" in curated:
            derived["vectors"] = {d["sourceSha256"] for d in vector_descriptors(base / curated["vectors"]["releases"])}
        if "timeIndex" in curated:
            derived["timeIndex"] = {d["sourceSha256"] for d in
                                    vector_descriptors(base / curated["timeIndex"]["releases"], TIMEINDEX_KEYS)}
        if "sidecars" in curated:
            derived["sidecars"] = {(d["sidecar"], d["sourceSha256"]) for d in
                                   vector_descriptors(base / curated["sidecars"]["releases"], SIDECAR_KEYS)}
        formats = {}
        if kiwix is not None:
            formats = hold_formats(packs, previous, format_check(contents, kiwix.get("acceptedFormats")), scraper)
            known_ids = {p["id"] for p in previous["packs"]}
            for p in [p for p in packs if p["id"] in formats and p["id"] not in known_ids]:  # new to the catalog: not yet
                packs.remove(p)
                gone.append({"zim": p["zimName"], "ids": [p["id"]], "from": None, "to": p["snapshotDate"],
                             "reasons": ["format"], "held": True, "toUrl": p["urls"][0], "toSha256": p["sha256"],
                             "text": f"  {p['id']}: new, not listed yet: {formats[p['id']]}"})
        held = gone + hold_back(packs, previous, derived, status, formats=formats)
        if holds is not None:
            holds += held
        if report is not None:
            report += ["", "Newer snapshots held back:"] + ([h["text"] for h in held] or ["  none"])
    models = curated["models"]
    voices = curated.get("voices", [])       # Plan V1: one zip per voice, hand-written like models
    books, collections, collection_rows, collection_entries, descriptors = [], {}, {}, {}, {}
    for row in curated.get("books", []):
        if row.get("levelSets") or row.get("shelf"):
            # Plan KB2 Task 3.2: released apps file every `books` entry into Granger Classics.
            raise SystemExit(f"books {row['bookRelease']}: a set with a shelf or levels goes under bookSets, not books")
        collection, entries = book_entries(row, head)
        descriptors[collection] = json.loads((pathlib.Path(root or REPO_ROOT) / row["bookRelease"]).read_text(encoding="utf-8"))
        books += entries
        collections[collection] = [e["id"] for e in entries]
        collection_rows[collection] = row
        collection_entries[collection] = entries
    for item in packs + models + voices:
        for key in ("id", "fileName"):
            if key in item and not SAFE_NAME.match(item[key]):
                raise SystemExit(f"unsafe {key}: {item[key]!r}")
    for book in books:
        if not SAFE_NAME.match(book["id"]):
            raise SystemExit(f"unsafe id: {book['id']!r}")
    ids = [item["id"] for item in packs + models + books + voices]
    if len(ids) != len(set(ids)):
        raise SystemExit(f"duplicate ids in {ids}")
    book_sets = book_sets_of(curated, ids, head)
    volume_sets, volumes = {}, {}
    for name, row in collection_rows.items():
        volume_sets[name], found = volume_presets(name, row, descriptors[name], collection_entries[name])
        volumes.update(found)
    # "@<collection>" in a preset stands for every book of that collection, "@<collection>/<volume>" for a volume's.
    presets = [with_i18n({**{k: v for k, v in p.items() if k != "i18n"},
                          "items": [i for item in p["items"] for i in
                                    ({**collections, **volumes}.get(item[1:], [item]) if item.startswith("@") else [item])]},
                         check_i18n(f"preset {p['id']}", p.get("i18n")))
               for p in curated["presets"]]
    # A collection's preset takes its books row's `title`, `language` and `i18n` when given (Plan L3: Clásicos Granger).
    for name, ids_ in collections.items():
        row = collection_rows[name]
        preset = {"id": name, "title": row.get("title") or "Granger Classics: all books", "items": ids_}
        if row.get("language"):
            preset["language"] = bcp47(row["language"])
        presets.append(with_i18n(preset, check_i18n(f"books {name}", row.get("i18n"))))
        presets += level_presets(name, row, collection_entries[name])
        presets += volume_sets[name]
    vector_lines = []
    if "vectors" in curated:
        v = curated["vectors"]
        _, vector_lines = attach_vectors({"packs": packs, "books": books, "models": models},
                                         vector_descriptors(pathlib.Path(root or REPO_ROOT) / v["releases"]), v.get("releaseUrl"))
        if report is not None:
            report += ["", "Search vectors left out:"] + (vector_lines or ["  none"])
    if "timeIndex" in curated:
        t = curated["timeIndex"]
        _, time_lines = attach_timeindex({"packs": packs}, vector_descriptors(pathlib.Path(root or REPO_ROOT) / t["releases"], TIMEINDEX_KEYS),
                                         t.get("releaseUrl"))
        if report is not None:
            report += ["", "Time indexes left out:"] + (time_lines or ["  none"])
    if "sidecars" in curated:
        sc = curated["sidecars"]
        _, sidecar_lines = attach_sidecars({"packs": packs, "books": books},
                                           vector_descriptors(pathlib.Path(root or REPO_ROOT) / sc["releases"], SIDECAR_KEYS),
                                           sc.get("releaseUrl"))
        if report is not None:
            report += ["", "Sidecars left out:"] + (sidecar_lines or ["  none"])
    if previous is not None:
        kept = keep_sidecars(packs + books, previous)
        if report is not None:
            report += ["", "Sidecars kept from the previous catalog (no descriptor; add one):"] + (kept or ["  none"])
    if "records" in curated:
        rc = curated["records"]
        _, record_lines = attach_records({"packs": packs}, vector_descriptors(pathlib.Path(root or REPO_ROOT) / rc["releases"], RECORD_KEYS),
                                         rc.get("releaseUrl"))
        if report is not None:
            report += ["", "Topic records left out:"] + (record_lines or ["  none"])
    if "sets" in curated:
        missing = apply_sets(packs, load_sets(pathlib.Path(root or REPO_ROOT) / curated["sets"]), curated["packs"])
        if missing:
            raise SystemExit(f"pack_sets.json names packs the catalog hasn't: {missing}")
    readiness = None
    if "readiness" in curated:
        readiness, tier_presets = readiness_block(curated["readiness"], packs, books, collections)
        presets += tier_presets
    onboarding = onboarding_block(curated["onboarding"], packs, books, collections, volumes) if "onboarding" in curated else None
    for preset in presets:
        unknown = set(preset["items"]) - set(ids)
        if unknown:
            raise SystemExit(f"preset {preset['id']} lists unknown items {sorted(unknown)}")
    catalog = {
        "formatVersion": FORMAT_VERSION,
        "generatedAt": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "packs": packs,
        "models": models,
        "books": books,
        "presets": presets,
        "voices": voices,
    }
    # A set another tool put on the published catalog (tools/readable/publish_editions.py) isn't in curated.json: a build
    # keeps it as it was rather than dropping it. `dropped` lets one go.
    built = {s["id"] for s in book_sets}
    book_sets += [copy.deepcopy(s) for s in (previous or {}).get("bookSets", [])
                  if s["id"] not in built and s["id"] not in (kiwix or {}).get("dropped", ())]
    if book_sets:  # Plan KB2 Task 3.2: absent when there are none, so the catalog is unchanged
        catalog["bookSets"] = book_sets
    if readiness is not None:
        catalog["readiness"] = readiness
    if onboarding is not None:
        catalog["onboarding"] = onboarding
    if "rooms" in curated:  # GRA-223
        attach_rooms(catalog, pathlib.Path(root or REPO_ROOT) / curated["rooms"])
    return catalog


def attach_rooms(catalog, path):
    """The catalog's `rooms` object (GRA-223): how much of each room the Wikipedia packs hold, from
    tools/rooms/coverage.py, and the hand-picked packs listed beside them, which must be in the catalog. Apps that don't
    know the key skip it."""
    rooms = json.loads(pathlib.Path(path).read_text(encoding="utf-8"))
    ids = {p["id"] for p in catalog["packs"]}
    unknown = sorted({i for listed in rooms.get("also", {}).values() for i in listed if i not in ids})
    if unknown:
        raise SystemExit(f"{path}: rooms.also names packs the catalog hasn't: {unknown}")
    catalog["rooms"] = rooms
    return rooms


VECTOR_KEYS = ("id", "kind", "fileName", "sizeBytes", "sha256", "dims", "dtype", "chunkerVersion", "embedderSha256",
               "sourceSha256")
TIMEINDEX_KEYS = ("id", "kind", "fileName", "sizeBytes", "sha256", "count", "format", "lanesVersion", "sourceSha256")
# Linked Library spec §5.1: one descriptor shape for every later sidecar kind ("gqid", "glink"); `tools/sidecar/meta.py` writes it.
SIDECAR_KEYS = ("id", "kind", "sidecar", "fileName", "sizeBytes", "sha256", "schemaVersion", "sourceSha256")
RECORD_KEYS = ("id", "fileName", "dirFileName", "sizeBytes", "dirSizeBytes", "dirSha256", "gqidSha256", "version")


FLAVOUR_WORDS = re.compile(r"\s*\(((no|with) pictures|(sin|con) imágenes)\)\s*$", re.IGNORECASE)  # Spanish: Plan L3
SET_FIELDS = ("set", "setRank", "setLabel", "setTitle", "setDescription", "subjectOf", "adds", "articles", "sample")


def base_title(title):
    """[title] less a flavour's words: "WikiMed (no pictures)" -> "WikiMed", "Wikcionario (sin imágenes)" -> "Wikcionario"."""
    return FLAVOUR_WORDS.sub("", title).strip()


def slice_i18n(s, x):
    """
    A slice's copy in each language its set has copy for (Plan L3): `title` "<set>: <label>", `setLabel`, `setTitle`
    and `setDescription`, each falling back to the set's own where that language lacks one.
    """
    out = {}
    for code, copy in (s.get("i18n") or {}).items():
        label = ((x.get("i18n") or {}).get(code) or {}).get("label", x["label"])
        title = copy.get("title", s["title"])
        out[code] = {"title": f"{title}: {label}", "setLabel": label, "setTitle": title}
        if copy.get("description") or s.get("description"):
            out[code]["setDescription"] = copy.get("description") or s["description"]
    return out


def load_sets(path):
    """pack_sets.json, checked: ranks 1..n per set, every subject's `adds` naming slices of its own set."""
    sets = json.loads(pathlib.Path(path).read_text(encoding="utf-8"))
    slices = {}
    for key, s in sets["sets"].items():
        ranks = [x["rank"] for x in s["slices"]]
        if ranks != list(range(1, len(ranks) + 1)):
            raise SystemExit(f"{path}: set {key} ranks {ranks}, not 1..{len(ranks)}")
        check_i18n(f"{path}: set {key}", s.get("i18n"))
        for x in s["slices"]:
            slices[x["zimName"]] = key
            check_i18n(f"{path}: {x['zimName']}", x.get("i18n"))
    for name, subject in sets["subjects"].items():
        if subject["subjectOf"] not in sets["sets"]:
            raise SystemExit(f"{path}: {name} is a subject of unknown set {subject['subjectOf']}")
        bad = [k for k, v in subject.get("adds", {}).items() if slices.get(k) != subject["subjectOf"] or not 0 <= v <= 1]
        if bad:
            raise SystemExit(f"{path}: {name} adds to {bad}, not slices of {subject['subjectOf']} with a share 0..1")
    return sets


def apply_sets(packs, sets, curated_rows=()):
    """
    Puts [sets]' fields on every flavour of each slice and subject in [packs], in place, and the family titles: a
    slice is "<set>: <label>", every flavour of a curated pack ([curated_rows] with a title) the curated base title.
    Returns the ZIM names [sets] names that no pack has.
    """
    by_zim = {}
    for p in packs:
        if p.get("zimName"):
            by_zim.setdefault(p["zimName"], []).append(p)
    for row in curated_rows:
        if row.get("title") and "release" not in row:
            i18n = {code: {**copy, "title": base_title(copy["title"])} if "title" in copy else copy
                    for code, copy in (row.get("i18n") or {}).items()}
            for p in by_zim.get(row["name"], []):
                p["title"] = base_title(row["title"])
                p.pop("i18n", None)
                if i18n:
                    p["i18n"] = {code: dict(copy) for code, copy in i18n.items()}
    missing = []
    for key, s in sets.get("sets", {}).items():
        for x in s["slices"]:
            if x["zimName"] not in by_zim:
                missing.append(x["zimName"])
            for p in by_zim.get(x["zimName"], []):
                for f in SET_FIELDS:
                    p.pop(f, None)
                p.update({"set": key, "setRank": x["rank"], "setLabel": x["label"], "articles": x["articles"],
                          "title": f"{s['title']}: {x['label']}", "setTitle": s["title"]})
                if s.get("description"):
                    p["setDescription"] = s["description"]
                # Plan L3: the set's copy in other languages, as "<set>: <label>" like the title.
                i18n = slice_i18n(s, x)
                p.pop("i18n", None)
                if i18n:
                    p["i18n"] = i18n
    for name, subject in sets.get("subjects", {}).items():
        if name not in by_zim:
            missing.append(name)
        for p in by_zim.get(name, []):
            for f in SET_FIELDS:
                p.pop(f, None)
            p.update({"subjectOf": subject["subjectOf"], "adds": dict(subject.get("adds", {})),
                      "articles": subject["articles"]})
            if subject.get("sample"):
                p["sample"] = True
    return missing


def vector_descriptors(folder, keys=VECTOR_KEYS):
    """The release descriptors `tools/vectors/build.py` (or `tools/timeindex/build.py`) wrote, one per file."""
    out = []
    for path in sorted(pathlib.Path(folder).glob("*.json")):
        d = json.loads(path.read_text(encoding="utf-8"))
        missing = [key for key in keys if key not in d]
        if missing:
            raise SystemExit(f"{path}: missing {missing}")
        out.append(d)
    return out


def attach_vectors(catalog, descriptors, release_url=None):
    """
    Puts each descriptor's vectors on the catalog entries built from its exact source file (sha256), replacing any
    earlier ones, and returns (the uploads, report lines). A pack's vectors also go on its other flavours of the same
    snapshot, which share its text, except `_mini` (lead sections only). A source the catalog no longer lists (another
    snapshot) is reported, not attached: vectors are valid for one file only. The uploads are the descriptors used.
    """
    embedders = {m["sha256"] for m in catalog["models"] if m.get("role") == "embedder"}
    packs, books = catalog["packs"], catalog.get("books", [])
    for entry in packs + books:
        entry.pop("vectors", None)
    used, lines = [], []
    for d in descriptors:
        if d["embedderSha256"] not in embedders:
            raise SystemExit(f"{d['id']}: embedded by {d['embedderSha256'][:12]}, which is no embedder in the catalog")
        url = d.get("url") or (release_url.rstrip("/") + "/" + d["fileName"] if release_url else None)
        if not url or not url.startswith("https://"):
            lines.append(f"  {d['id']}: no https URL, left out")
            continue
        if d["kind"] == "book":
            targets = [b for b in books if b["id"] == d["id"] and b["sha256"] == d["sourceSha256"]]
        else:
            source = next((p for p in packs if p["sha256"] == d["sourceSha256"]), None)
            targets = [] if source is None else [
                p for p in packs if p["zimName"] == source["zimName"] and p["snapshotDate"] == source["snapshotDate"]
                and not p["id"].endswith("_mini")]
        if not targets:
            now = [e["snapshotDate"] if "snapshotDate" in e else e.get("releaseDate") for e in packs + books if e["id"] == d["id"]]
            lines.append(f"  {d['id']}: built from {d['fileName']}, but the catalog has {now[0] if now else 'no such entry'}; rebuild it")
            continue
        vectors = {"url": url, "sha256": d["sha256"], "sizeBytes": d["sizeBytes"], "embedderSha256": d["embedderSha256"],
                   "dims": d["dims"], "dtype": d["dtype"], "chunkerVersion": d["chunkerVersion"]}
        for entry in targets:
            entry["vectors"] = dict(vectors)
        used.append(d)
    return used, lines


def attach_timeindex(catalog, descriptors, release_url=None):
    """
    Puts each time index (Plan H5b, `tools/timeindex`) on the packs built from its exact ZIM (sha256), and on that ZIM's
    other flavours of the same snapshot, `_mini` included: the index is keyed by article path, which every flavour
    shares. Replaces earlier ones and returns (the uploads, report lines), as [attach_vectors] does. Every phone gets
    the index; unlike vectors it isn't held back on phones too small for Ask.
    """
    packs = catalog["packs"]
    for entry in packs:
        entry.pop("timeIndex", None)
    used, lines = [], []
    for d in descriptors:
        url = d.get("url") or (release_url.rstrip("/") + "/" + d["fileName"] if release_url else None)
        if not url or not url.startswith("https://"):
            lines.append(f"  {d['id']}: no https URL, left out")
            continue
        source = next((p for p in packs if p["sha256"] == d["sourceSha256"]), None)
        targets = [] if source is None else [
            p for p in packs if p["zimName"] == source["zimName"] and p["snapshotDate"] == source["snapshotDate"]]
        if not targets:
            now = [e["snapshotDate"] for e in packs if e["id"] == d["id"]]
            lines.append(f"  {d['id']}: built from {d['fileName']}, but the catalog has {now[0] if now else 'no such pack'}; rebuild it")
            continue
        index = {"url": url, "sha256": d["sha256"], "sizeBytes": d["sizeBytes"], "count": d["count"],
                 "format": d["format"], "lanesVersion": d["lanesVersion"]}
        for entry in targets:
            entry["timeIndex"] = dict(index)
        used.append(d)
    return used, lines


def attach_sidecars(catalog, descriptors, release_url=None):
    """
    Puts each sidecar (Linked Library spec §5.1: the QID index, the Classics' links…) on the entries built from its exact
    source file (sha256): a pack's on every flavour of that snapshot, as [attach_timeindex] does (sidecars are keyed by
    article path, which every flavour shares), a book's on that book. One per kind per entry, as `sidecars: [...]`.
    Replaces earlier ones and returns (the uploads, report lines), as [attach_vectors] does.
    """
    packs, books = catalog["packs"], catalog.get("books", [])
    for entry in packs + books:
        entry.pop("sidecars", None)
    used, lines = [], []
    for d in descriptors:
        url = d.get("url") or (release_url.rstrip("/") + "/" + d["fileName"] if release_url else None)
        if not url or not url.startswith("https://"):
            lines.append(f"  {d['id']} {d['sidecar']}: no https URL, left out")
            continue
        if d["kind"] == "book":
            targets = [b for b in books if b["id"] == d["id"] and b["sha256"] == d["sourceSha256"]]
        else:
            source = next((p for p in packs if p["sha256"] == d["sourceSha256"]), None)
            targets = [] if source is None else [
                p for p in packs if p["zimName"] == source["zimName"] and p["snapshotDate"] == source["snapshotDate"]]
        if not targets:
            lines.append(f"  {d['id']} {d['sidecar']}: built from {d['fileName']}, which the catalog no longer lists; rebuild it")
            continue
        sidecar = {"kind": d["sidecar"], "url": url, "sha256": d["sha256"], "sizeBytes": d["sizeBytes"],
                   "schemaVersion": d["schemaVersion"]}
        for entry in targets:
            entry["sidecars"] = [s for s in entry.get("sidecars", []) if s["kind"] != d["sidecar"]] + [dict(sidecar)]
        used.append(d)
    return used, lines


def keep_sidecars(entries, previous):
    """
    A sidecar the [previous] catalog has on the very same file, of a kind no descriptor gave this build, stays: the file
    it was built from hasn't changed, so losing it could only be a missing descriptor. Returns a report line for each.
    """
    before = {(e["id"], e.get("sha256")): e.get("sidecars", []) for e in previous.get("packs", []) + previous.get("books", [])}
    lines = []
    for e in entries:
        have = {s["kind"] for s in e.get("sidecars", [])}
        for s in before.get((e["id"], e.get("sha256")), []):
            if s["kind"] not in have:
                e.setdefault("sidecars", []).append(dict(s))
                lines.append(f"  {e['id']}: {s['kind']}")
    return lines


def attach_records(catalog, descriptors, release_url=None):
    """
    Plan O6: puts each topic-records pair (tools/topicrecords) on every pack whose QID index it was built from (its
    .gqid sidecar's sha256), as `records: {url, dirUrl, dirSha256, dirSizeBytes, sizeBytes, version}`. Records are read
    online by range, never downloaded whole: they add nothing to a pack's size. Must run after [attach_sidecars].
    Returns (the uploads, report lines), as [attach_sidecars] does.
    """
    packs = catalog["packs"]
    for entry in packs:
        entry.pop("records", None)
    used, lines = [], []
    for d in descriptors:
        base = release_url.rstrip("/") + "/" if release_url else None
        if not base or not base.startswith("https://"):
            lines.append(f"  {d['id']} records: no https URL, left out")
            continue
        targets = [p for p in packs if any(s["kind"] == "gqid" and s["sha256"] == d["gqidSha256"] for s in p.get("sidecars", []))]
        if not targets:
            lines.append(f"  {d['id']} records: built from a QID index the catalog no longer lists; rebuild them")
            continue
        records = {"url": base + d["fileName"], "dirUrl": base + d["dirFileName"], "dirSha256": d["dirSha256"],
                   "dirSizeBytes": d["dirSizeBytes"], "sizeBytes": d["sizeBytes"], "version": d["version"]}
        for entry in targets:
            entry["records"] = dict(records)
        used.append(d)
    return used, lines


CARD_KEYS = ("format", "fileName", "sha256", "sizeBytes", "textFileName", "textSha256", "textSizeBytes", "count", "embedderSha256")


def attach_cards(catalog, descriptor, release_url):
    """
    GRA-226: puts the book cards (tools/cards) on the catalog as the top-level `bookCards: {format, url, sha256,
    sizeBytes, textUrl, textSha256, textSizeBytes, count, embedder}`: one vector per book, and its Wikipedia excerpt.
    Cards embedded by another model than the catalog's can't be searched, so they are refused.
    """
    missing = [key for key in CARD_KEYS if key not in descriptor]
    if missing:
        raise SystemExit(f"book cards descriptor lacks {', '.join(missing)}")
    if not (release_url or "").startswith("https://"):
        raise SystemExit(f"book cards need an https release URL, got {release_url!r}")
    embedders = [m["sha256"] for m in catalog.get("models", []) if m.get("role") == "embedder"]
    if descriptor["embedderSha256"] not in embedders:
        raise SystemExit("book cards were embedded by another model than the catalog's embedder; rebuild them")
    base = release_url.rstrip("/") + "/"
    catalog["bookCards"] = {"format": descriptor["format"], "url": base + descriptor["fileName"], "sha256": descriptor["sha256"],
                            "sizeBytes": descriptor["sizeBytes"], "textUrl": base + descriptor["textFileName"],
                            "textSha256": descriptor["textSha256"], "textSizeBytes": descriptor["textSizeBytes"],
                            "count": descriptor["count"], "embedder": descriptor["embedderSha256"]}


def check_i18n(scope, i18n):
    """
    [i18n] checked (Plan L3): a map from a language code to a map of string fields, {"es": {"title": "…"}}. Anything
    else fails the build. Returns a copy, or None when there's nothing to copy.
    """
    if i18n is None:
        return None
    if not isinstance(i18n, dict):
        raise SystemExit(f"{scope}: i18n must map a language code to its copy, got {i18n!r}")
    out = {}
    for code, copy in i18n.items():
        if not LANGUAGE_CODE.match(code) or not isinstance(copy, dict) or not copy:
            raise SystemExit(f"{scope}: i18n {code!r} must be a language code mapping to string fields")
        bad = [k for k, v in copy.items() if not isinstance(k, str) or not isinstance(v, str) or not v.strip()]
        if bad:
            raise SystemExit(f"{scope}: i18n {code} fields {bad} must be text")
        out[code] = dict(copy)
    return out or None


def with_i18n(item, i18n):
    """[item] with an `i18n` key when [i18n] has any copy; older catalogs and English-only items stay as they were."""
    return {**item, "i18n": i18n} if i18n else item


def language_lists(scope, languages, keys):
    """
    A `languages` object (Plan L3), {"es": {"essential": [...], ...}}, checked: language codes, each with lists under
    [keys] only. Returns {code: {key: list}} in the file's order.
    """
    if not isinstance(languages or {}, dict):
        raise SystemExit(f"{scope}: languages must map a language code to its lists")
    out = {}
    for code, lists in (languages or {}).items():
        if not LANGUAGE_CODE.match(code) or code == "en" or not isinstance(lists, dict):
            raise SystemExit(f"{scope}: languages {code!r} must be a language code other than en mapping to its lists")
        unknown = set(lists) - set(keys)
        if unknown or not all(isinstance(lists.get(k, []), list) for k in keys):
            raise SystemExit(f"{scope}: languages {code} takes lists {list(keys)}, got {sorted(lists)}")
        out[code] = {k: list(lists.get(k, [])) for k in keys}
    return out


def check_token(scope, token, pack_ids, book_ids, families, collections):
    """A readiness-style token names a catalog item, "@<collection>" or "family:<name>"; anything else fails the build."""
    if token.startswith("@"):
        if "/" in token:
            raise SystemExit(f"{scope}: a volume ({token}) goes in a preset or a use case, which name its books")
        if token[1:] not in collections:
            raise SystemExit(f"{scope}: unknown collection {token}")
    elif token.startswith("family:"):
        if token[len("family:"):] not in families:
            raise SystemExit(f"{scope}: unknown family {token}")
    elif token not in pack_ids and token not in book_ids:
        raise SystemExit(f"{scope}: unknown item {token}")


def onboarding_block(block, packs, books, collections, volumes=None):
    """
    The catalog's `onboarding` object (Plan H3, spec §6): the use cases with their items (readiness tokens) and the
    maps packs that are continents or multi-country areas (`larger`), so the region picker lists countries first.
    A "@<collection>/<volume id>" item becomes that volume's book ids ([volumes]), which every app version reads.
    """
    volumes = volumes or {}

    def expanded(scope, items):
        out = []
        for token in items:
            if token.startswith("@") and "/" in token:
                if token[1:] not in volumes:
                    raise SystemExit(f"{scope}: unknown volume {token}")
                out += volumes[token[1:]]
            else:
                out.append(token)
        return list(dict.fromkeys(out))

    pack_ids = {p["id"] for p in packs}
    book_ids = {b["id"] for b in books}
    families = {p["family"] for p in packs if p.get("family")}
    maps = {p["id"] for p in packs if p.get("family") == "maps"}
    ids, use_cases = set(), []
    for u in block.get("useCases", []):
        uid, title = u.get("id") or "", u.get("title") or ""
        if not uid or not title or uid in ids:
            raise SystemExit(f"onboarding: bad or duplicate use case id {uid!r}")
        ids.add(uid)
        items = expanded(f"onboarding {uid}", u.get("items", []))
        if not items:
            raise SystemExit(f"onboarding {uid}: no items")
        for token in items:
            check_token(f"onboarding {uid}", token, pack_ids, book_ids, families, collections)
        use_case = {"id": uid, "title": title, "blurb": u.get("blurb") or "", "items": items}
        # Plan L3: the use case's items in other languages; one with no items in a language isn't offered in it.
        languages = {}
        for code, lists in language_lists(f"onboarding {uid}", u.get("languages"), ("items",)).items():
            lang_items = expanded(f"onboarding {uid} ({code})", lists["items"])
            for token in lang_items:
                check_token(f"onboarding {uid} ({code})", token, pack_ids, book_ids, families, collections)
            if lang_items:
                languages[code] = {"items": lang_items}
        if languages:
            use_case["languages"] = languages
        use_cases.append(with_i18n(use_case, check_i18n(f"onboarding {uid}", u.get("i18n"))))
    regions = block.get("regions", {})
    larger = list(dict.fromkeys(regions.get("larger", [])))
    for pack_id in larger:
        if pack_id not in maps:
            raise SystemExit(f"onboarding regions.larger: {pack_id!r} is not a maps pack")
    covered = {}
    for pack_id, places in regions.get("covered", {}).items():
        if pack_id not in maps:
            raise SystemExit(f"onboarding regions.covered: {pack_id!r} is not a maps pack")
        names = [str(n).strip() for n in places if str(n).strip()]
        if names:
            covered[pack_id] = list(dict.fromkeys(names))
    return {"useCases": use_cases, "larger": larger, "covered": covered}


# The generated tier presets: id, English title, other languages' titles. Friend review (L2): "Comienzo eficiente" and
# "Biblioteca completa" wait for the native speaker's read, like the rest of L2's Spanish. Not "Inicio eficiente": the
# L2 glossary gives "Inicio" to Home, and L2's own strings say "el comienzo Eficiente".
TIER_PRESETS = (("efficient", "Efficient start", {"es": {"title": "Comienzo eficiente"}}),
                ("comprehensive", "Comprehensive library", {"es": {"title": "Biblioteca completa"}}))


def readiness_block(block, packs, books, collections):
    """
    The catalog's `readiness` object (Plan H1, spec §3.2) and the presets it generates. Every tier token is checked:
    a catalog id, "@<collection>" (that collection's books of the domain) or "family:<name>" (any pack of the family).
    Essential items are folded into comprehensive. A pack or book whose domain isn't one of the block's ids fails the build.
    `contains` (Plan H4) maps a ZIM name to the ZIM names it holds ("prefix*" allowed); the presets carry one pack per ZIM
    (the flavour the bigger tier names) and leave out a ZIM held by another in the same preset.
    Plan L3: a domain's `languages.<code>` lists are checked and folded the same way, and each language with any gets
    its own `efficient-<code>` and `comprehensive-<code>` presets carrying `language`; `i18n` copy is passed through.
    """
    zim_names = {p["zimName"] for p in packs if p.get("zimName")}
    contains = block.get("contains", {})
    for key, held in contains.items():
        for name in [key] + [h for h in held if not h.endswith("*")]:
            if name not in zim_names:
                raise SystemExit(f"readiness contains: unknown ZIM {name!r}")
    pack_ids = {p["id"] for p in packs}
    book_ids = {b["id"] for b in books}
    families = {p["family"] for p in packs if p.get("family")}
    books_by_domain = {}
    for b in books:
        books_by_domain.setdefault((b["collection"], b["domain"]), []).append(b["id"])
    ids, domains = set(), []
    tiers = {"en": ([], [])}  # language -> (efficient, comprehensive) items, English first
    for d in block.get("domains", []):
        did, title = d.get("id") or "", d.get("title") or ""
        if not did or not title or did in ids:
            raise SystemExit(f"readiness: bad or duplicate domain id {did!r}")
        ids.add(did)

        def folded(scope, essential, comprehensive):
            essential = list(dict.fromkeys(essential))
            full = list(dict.fromkeys(essential + list(comprehensive)))
            for token in full:
                check_token(scope, token, pack_ids, book_ids, families, collections)
            return essential, full

        def expand(tokens):
            out = []
            for token in tokens:
                if token.startswith("@"):
                    out += books_by_domain.get((token[1:], did), [])
                elif not token.startswith("family:"):  # the region's map is picked in onboarding
                    out.append(token)
            return out

        essential, full = folded(f"readiness {did}", d.get("essential", []), d.get("comprehensive", []))
        domain = {"id": did, "title": title, "essential": essential, "comprehensive": full}
        by_language = {"en": (essential, full)}
        for code, lists in language_lists(f"readiness {did}", d.get("languages"), ("essential", "comprehensive")).items():
            by_language[code] = folded(f"readiness {did} ({code})", lists["essential"], lists["comprehensive"])
        languages = {code: {"essential": e, "comprehensive": c} for code, (e, c) in by_language.items()
                     if code != "en" and c}
        if languages:
            domain["languages"] = languages
        domains.append(with_i18n(domain, check_i18n(f"readiness {did}", d.get("i18n"))))
        for code, (e, c) in by_language.items():
            efficient, comprehensive = tiers.setdefault(code, ([], []))
            efficient += expand(e)
            comprehensive += expand(c)
    for item in packs + books:
        if item.get("domain") and item["domain"] not in ids and item["domain"] not in SHELF_DOMAINS:
            raise SystemExit(f"{item['id']}: domain {item['domain']!r} is not in the readiness block")
    zim_of = {p["id"]: p.get("zimName") for p in packs}
    presets = []
    for code, lists in tiers.items():
        if code != "en" and not any(lists):
            continue
        for (pid, title, i18n), items in zip(TIER_PRESETS, lists):
            preset = {"id": pid if code == "en" else f"{pid}-{code}", "title": title,
                      "items": one_per_zim(items, zim_of, contains)}
            if code != "en":
                preset["language"] = code
            presets.append(with_i18n(preset, i18n))
    out = {"domains": domains}
    if contains:
        out["contains"] = contains
    return out, presets


def holds(contains, container, zim):
    """Whether ZIM [container] holds ZIM [zim]'s articles by the `contains` table (Plan H4, Decision 5)."""
    return zim != container and any(zim == h or (h.endswith("*") and zim.startswith(h[:-1])) for h in contains.get(container, []))


def one_per_zim(items, zim_of, contains):
    """
    [items] with one pack per ZIM, the last listed (comprehensive's flavour comes after essential's) at the first one's
    place, and without a ZIM another of them holds. Books and packs without a ZIM name pass through.
    """
    last = {zim_of[i]: i for i in items if zim_of.get(i)}
    names = set(last)
    out = []
    for i in dict.fromkeys(items):
        zim = zim_of.get(i)
        if not zim:
            out.append(i)
        elif last[zim] not in out and not any(holds(contains, c, zim) for c in names):
            out.append(last[zim])
    return out


def tier_tables(catalog):
    """The readiness-tier tables that end kiwix-report.txt: one per language (Plan L3)."""
    tables = []
    if catalog.get("readiness"):
        for language in tier_languages(catalog):
            tables += ["", f"Readiness tiers in {language}, essential / comprehensive "
                           "(one pack per ZIM, held ZIMs and the region's map left out):"]
            tables += [f"  {d}: {e / 1e9:.1f} GB / {c / 1e9:.1f} GB" for d, (e, c) in tier_sizes(catalog, language).items()]
    return tables


def tier_sizes(catalog, language="en"):
    """
    Per readiness domain and for "All", (essential, comprehensive) bytes as the presets count them: one pack per ZIM,
    a held ZIM left out, `family:` tokens (the region's map) left out. [language]'s lists (Plan L3); a domain with none
    in it counts nothing.
    """
    readiness = catalog.get("readiness") or {}
    contains = readiness.get("contains", {})
    packs = {p["id"]: p for p in catalog["packs"]}
    books = catalog.get("books", [])

    def expand(tokens, domain):
        out = []
        for t in tokens:
            if t.startswith("@"):
                out += [b["id"] for b in books if b["collection"] == t[1:] and b["domain"] == domain]
            elif not t.startswith("family:"):
                out.append(t)
        return out

    # An item's size counts its search vectors (Plan R1), time index (Plan H5b) and sidecars (LL0), as the app shows it.
    def size(e):
        return e["sizeBytes"] + (e.get("vectors") or {}).get("sizeBytes", 0) + (e.get("timeIndex") or {}).get("sizeBytes", 0) + \
            sum(s["sizeBytes"] for s in e.get("sidecars", []))

    sizes_of = {**{b["id"]: size(b) for b in books}, **{i: size(p) for i, p in packs.items()}}
    zim_of = {i: p.get("zimName") for i, p in packs.items()}

    def total(items):
        return sum(sizes_of[i] for i in one_per_zim(items, zim_of, contains))

    sizes, all_e, all_c = {}, [], []
    for d in readiness.get("domains", []):
        lists = d if language == "en" else d.get("languages", {}).get(language, {})
        e, c = expand(lists.get("essential", []), d["id"]), expand(lists.get("comprehensive", []), d["id"])
        sizes[d["id"]] = (total(e), total(c))
        all_e += e
        all_c += c
    sizes["All"] = (total(all_e), total(all_c))
    return sizes


def tier_languages(catalog):
    """The languages the readiness block has tiers for: English, then the others in the order the domains name them."""
    codes = ["en"]
    for d in (catalog.get("readiness") or {}).get("domains", []):
        codes += [c for c in d.get("languages", {}) if c not in codes]
    return codes


def catalog_urls(catalog):
    """Every URL the app may download from: each entry's URLs (mirrors included), models' and voices' URL, vectors, time indexes."""
    urls = []
    for kind in ("packs", "models", "books", "voices"):
        for entry in catalog.get(kind, []):
            urls += entry.get("urls", [])
            if entry.get("url"):
                urls.append(entry["url"])
            if entry.get("vectors", {}).get("url"):
                urls.append(entry["vectors"]["url"])
            if entry.get("timeIndex", {}).get("url"):
                urls.append(entry["timeIndex"]["url"])
            urls += [s["url"] for s in entry.get("sidecars", []) if s.get("url")]
            if entry.get("records"):
                urls += [entry["records"]["url"], entry["records"]["dirUrl"]]
    if catalog.get("bookCards"):
        urls += [catalog["bookCards"]["url"], catalog["bookCards"]["textUrl"]]
    for book_set_ in catalog.get("bookSets", []):  # Plan KB2: a set's books are downloads too
        for entry in book_set_.get("books", []):
            urls += entry.get("urls", [])
    return list(dict.fromkeys(urls))


def http_status(url):
    """The status a HEAD finally gets, after redirects (Kiwix sends you to a mirror, GitHub to its CDN)."""
    request = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "granger-catalog-gen"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status
    except urllib.error.HTTPError as e:
        return e.code


def dead_links(urls, status=http_status, workers=16, tries=3, sleep=time.sleep):
    """[(url, why)] for every URL that isn't there. A 404 or 410 is dead at once; anything else but 2xx is asked again."""
    def check(url):
        why = None
        for attempt in range(tries):
            try:
                code = status(url)
            except Exception as e:  # a timeout, a reset, DNS: ask again
                why = f"{type(e).__name__}: {e}"
            else:
                if 200 <= code < 300:
                    return None
                why = f"HTTP {code}"
                if code in (404, 410):
                    break
            if attempt < tries - 1:
                sleep(2 ** attempt)
        return url, why

    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        return [r for r in pool.map(check, urls) if r]


def links_ok_path(path):
    return pathlib.Path(f"{path}.links-ok")


def file_sha256(path):
    return hashlib.sha256(pathlib.Path(path).read_bytes()).hexdigest()


def check_links(path, status=http_status, workers=16, sleep=time.sleep):
    """Checks [path]'s URLs; on success writes `<path>.links-ok`, otherwise removes it. Returns (count, dead)."""
    urls = catalog_urls(json.loads(pathlib.Path(path).read_text(encoding="utf-8")))
    dead = dead_links(urls, status, workers, sleep=sleep)
    stamp = links_ok_path(path)
    if dead:
        stamp.unlink(missing_ok=True)
    else:
        stamp.write_text(file_sha256(path) + "\n")
    return len(urls), dead


def links_checked(path):
    """Whether `check-links` passed on [path] as it is now."""
    stamp = links_ok_path(path)
    return stamp.is_file() and stamp.read_text().strip() == file_sha256(path)


def public_key(seed):
    return Ed25519PrivateKey.from_private_bytes(seed).public_key().public_bytes(Encoding.Raw, PublicFormat.Raw)


def sign_bytes(seed, data):
    return Ed25519PrivateKey.from_private_bytes(seed).sign(data)


def sign_file(seed, path):
    path = pathlib.Path(path)
    signature = sign_bytes(seed, path.read_bytes())
    pathlib.Path(f"{path}.sig").write_text(base64.b64encode(signature).decode() + "\n")


def verify_file(public, path):
    path = pathlib.Path(path)
    signature = base64.b64decode(pathlib.Path(f"{path}.sig").read_text().strip())
    try:
        Ed25519PublicKey.from_public_bytes(public).verify(signature, path.read_bytes())
        return True
    except InvalidSignature:
        return False


def keygen(out):
    out = pathlib.Path(out).expanduser()
    if out.exists():
        raise SystemExit(f"{out} exists; refusing to overwrite a signing key")
    out.parent.mkdir(parents=True, exist_ok=True)
    seed = os.urandom(32)
    fd = os.open(out, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(seed.hex() + "\n")
    return base64.b64encode(public_key(seed)).decode()


# Library shelves that aren't readiness domains (Plan LB call 9a): a pack tagged with one goes on that shelf in the app's
# Library and counts in storage only in Outfitting, as an untagged pack does.
SHELF_DOMAINS = {"games"}


def apply_domains(catalog, families):
    """
    Plan LB: each untagged pack of a built catalog takes its family-table row's domain (the game and hobby families'
    "games"), matched on its ZIM name as `build` matches. Returns how many packs changed.
    """
    changed = 0
    for pack in catalog["packs"]:
        if pack.get("domain"):
            continue
        row = family_of({"name": pack.get("zimName", ""), "category": None}, families)
        if row and row.get("domain"):
            pack["domain"] = row["domain"]
            changed += 1
    return changed


# Where keygen puts the catalog signing key on the Mac (tools/dev/MAC-SETUP.md, "Signing the catalog").
DEFAULT_SIGNING_KEY = "~/.config/granger/catalog-signing.key"


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("keygen"); p.add_argument("--out", required=True)
    p = sub.add_parser("build"); p.add_argument("--curated", required=True); p.add_argument("--out", required=True)
    p.add_argument("--previous", help="the catalog now published: newer snapshots that aren't safe yet keep its pins")
    p = sub.add_parser("check-links"); p.add_argument("file")
    p = sub.add_parser("sign"); p.add_argument("file")
    group = p.add_mutually_exclusive_group()
    group.add_argument("--key", default=DEFAULT_SIGNING_KEY,
                       help=f"the private key file (default {DEFAULT_SIGNING_KEY}, made by keygen; see tools/dev/MAC-SETUP.md)")
    group.add_argument("--key-hex")
    p = sub.add_parser("verify"); p.add_argument("--public-key", required=True); p.add_argument("file")
    p = sub.add_parser("vectors"); p.add_argument("--releases", required=True); p.add_argument("--release-url")
    p.add_argument("file")
    p = sub.add_parser("timeindex"); p.add_argument("--releases", required=True); p.add_argument("--release-url")
    p.add_argument("file")
    p = sub.add_parser("sidecars"); p.add_argument("--releases", required=True); p.add_argument("--release-url")
    p.add_argument("file")
    p = sub.add_parser("records"); p.add_argument("--releases", required=True); p.add_argument("--release-url", required=True)
    p.add_argument("file")
    p = sub.add_parser("cards"); p.add_argument("--descriptor", required=True, help="tools/cards' book-cards.release.json")
    p.add_argument("--release-url", required=True); p.add_argument("file")
    p = sub.add_parser("shelves"); p.add_argument("file")
    p = sub.add_parser("booksets"); p.add_argument("file")
    p.add_argument("--curated", default=str(REPO_ROOT / "tools/catalog-gen/curated.json"))
    p = sub.add_parser("domains"); p.add_argument("file")
    p.add_argument("--families", default=str(REPO_ROOT / "tools/catalog-gen/kiwix_families.json"))
    p = sub.add_parser("sets"); p.add_argument("file")
    p.add_argument("--sets", default=str(REPO_ROOT / "tools/catalog-gen/pack_sets.json"))
    p.add_argument("--curated", default=str(REPO_ROOT / "tools/catalog-gen/curated.json"))
    p = sub.add_parser("rooms"); p.add_argument("file")
    p.add_argument("--rooms", default=str(REPO_ROOT / "tools/rooms/room_coverage.json"))
    args = parser.parse_args(argv)

    if args.command == "keygen":
        print(keygen(args.out))
    elif args.command == "build":
        report = []
        previous = json.loads(pathlib.Path(args.previous).read_text(encoding="utf-8")) if args.previous else None
        catalog = build(json.loads(pathlib.Path(args.curated).read_text()), report=report, previous=previous)
        tables = tier_tables(catalog)
        report += tables
        out = pathlib.Path(args.out)
        out.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        if report:
            (out.parent / "kiwix-report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
        print(f"{args.out}: {len(catalog['packs'])} packs, {len(catalog['models'])} models, "
              f"{out.stat().st_size / 1e6:.2f} MB")
        for line in tables:
            print(line)
    elif args.command == "check-links":
        count, dead = check_links(args.file)
        if dead:
            for url, why in dead:
                print(f"  DEAD {url}: {why}")
            raise SystemExit(f"{args.file}: {len(dead)} of {count} links dead")
        print(f"{args.file}: all {count} links answer")
    elif args.command == "sign":
        if not links_checked(args.file):
            raise SystemExit(f"{args.file}: run check-links on this file first (it changed since, or never passed)")
        key_file = pathlib.Path(args.key).expanduser()
        if not args.key_hex and not key_file.exists():
            raise SystemExit(f"no signing key at {key_file}: pass --key (see tools/dev/MAC-SETUP.md, Signing the catalog)")
        hex_seed = args.key_hex or key_file.read_text().strip()
        sign_file(bytes.fromhex(hex_seed), args.file)
        print(f"wrote {args.file}.sig")
    elif args.command == "cards":
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        attach_cards(catalog, json.loads(pathlib.Path(args.descriptor).read_text(encoding="utf-8")), args.release_url)
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"{path}: {catalog['bookCards']['count']} book cards")
    elif args.command == "vectors":
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        used, lines = attach_vectors(catalog, vector_descriptors(args.releases), args.release_url)
        # A fresh date: the app refuses a catalog older than the one it has.
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        entries = sum(1 for e in catalog["packs"] + catalog.get("books", []) if "vectors" in e)
        print(f"{path}: vectors on {entries} entries from {len(used)} files, "
              f"{sum(d['sizeBytes'] for d in used) / 1e6:.1f} MB to upload")
        for line in lines:
            print(line)
    elif args.command == "timeindex":
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        used, lines = attach_timeindex(catalog, vector_descriptors(args.releases, TIMEINDEX_KEYS), args.release_url)
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        entries = sum(1 for e in catalog["packs"] if "timeIndex" in e)
        print(f"{path}: time indexes on {entries} packs from {len(used)} files, "
              f"{sum(d['sizeBytes'] for d in used) / 1e6:.1f} MB to upload")
        for line in lines:
            print(line)
    elif args.command == "sidecars":
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        used, lines = attach_sidecars(catalog, vector_descriptors(args.releases, SIDECAR_KEYS), args.release_url)
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        entries = sum(1 for e in catalog["packs"] + catalog.get("books", []) if e.get("sidecars"))
        print(f"{path}: sidecars on {entries} entries from {len(used)} files, "
              f"{sum(d['sizeBytes'] for d in used) / 1e6:.1f} MB to upload")
        for line in lines:
            print(line)
    elif args.command == "records":  # Plan O6: topic records on the packs built on their QID index
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        used, lines = attach_records(catalog, vector_descriptors(args.releases, RECORD_KEYS), args.release_url)
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"{path}: records on {sum(1 for e in catalog['packs'] if e.get('records'))} packs from {len(used)} pairs, "
              f"{sum(d['sizeBytes'] + d['dirSizeBytes'] for d in used) / 1e6:.1f} MB to upload")
        for line in lines:
            print(line)
    elif args.command == "shelves":  # Plan KB2: stamp each book pack's Books shelf and provider on a built catalog
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        changed = stamp_shelves(catalog["packs"], load_shelves(), load_providers())
        tagged = stamp_subjects(catalog, load_subjects())  # Plan KB2 Task 4.8
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        counts = collections.Counter(p["shelf"] for p in catalog["packs"] if p.get("shelf"))
        makers = collections.Counter(p["provider"] for p in catalog["packs"] if p.get("provider"))
        print(f"{path}: {changed} packs changed; shelves {dict(sorted(counts.items()))}; "
              f"providers {dict(sorted(makers.items()))}; {tagged} subjects stamped")
    elif args.command == "domains":  # Plan LB call 9a: the family table's domains onto a built catalog's untagged packs
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        changed = apply_domains(catalog, json.loads(pathlib.Path(args.families).read_text(encoding="utf-8"))["families"])
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        left = sum(1 for p in catalog["packs"] if not p.get("domain"))
        print(f"{path}: {changed} packs tagged; {left} untagged")
    elif args.command == "booksets":  # Plan KB2 Task 3.2: the curated book sets onto a built catalog, in place
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        sets = apply_book_sets(catalog, json.loads(pathlib.Path(args.curated).read_text(encoding="utf-8")))
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"{path}: {len(sets)} book sets, {sum(len(s['books']) for s in sets)} books, "
              f"{sum(len(s['presets']) for s in sets)} presets, "
              f"{sum(b['sizeBytes'] for s in sets for b in s['books']) / 1e9:.2f} GB")
    elif args.command == "sets":
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        curated = json.loads(pathlib.Path(args.curated).read_text(encoding="utf-8"))
        missing = apply_sets(catalog["packs"], load_sets(args.sets), curated["packs"])
        if missing:
            raise SystemExit(f"{args.sets} names packs {path} hasn't: {missing}")
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"{path}: {sum(1 for p in catalog['packs'] if 'set' in p)} slice entries, "
              f"{sum(1 for p in catalog['packs'] if 'subjectOf' in p)} subject entries")
    elif args.command == "rooms":  # GRA-223: room coverage onto a built catalog, in place
        path = pathlib.Path(args.file)
        catalog = json.loads(path.read_text(encoding="utf-8"))
        rooms = attach_rooms(catalog, args.rooms)
        catalog["generatedAt"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"{path}: rooms " + ", ".join(f"{k} {len(v['rooms'])}" for k, v in rooms["languages"].items()))
    elif args.command == "verify":
        public = base64.b64decode(pathlib.Path(args.public_key).read_text().strip())
        if not verify_file(public, args.file):
            raise SystemExit(f"{args.file}: BAD signature")
        print(f"{args.file}: signature OK")


if __name__ == "__main__":
    main(sys.argv[1:])
