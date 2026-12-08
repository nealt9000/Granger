#!/usr/bin/env python3
"""
Checks a `.gbooks` book manifest (Plan KB2, schema.md).

  check.py FILE [--source ZIM_FILE_OR_URL] [--previous FILE] [--online URL [--sample N]]

--online reads N random books from the pack's URL (a Kiwix mirror) by their byte ranges, as a phone would (Plan BK):
the ZIM header's UUID must match the manifest's, each book must start as a PDF/EPUB does, and match its sha256 when
the manifest has one.

Exit 0: it keeps the contract and nothing drifted. Exit 1: a problem (the meta contract, a duplicate or empty title,
an unknown format, a path the source ZIM doesn't hold as a PDF/EPUB). Exit 2: no problem, but it drifted from
--previous beyond the thresholds below, which the upkeep loop reports as `bookpack-drift` (the pack stays held).

Drift thresholds (design §5):
- any book lost: a key in the previous manifest that isn't in this one (its readers' places would be orphaned);
- the item count moved by more than 10%;
- titles from file names (the weakest source) over 5% of items, and more than in the previous manifest.
"""
import argparse
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import build  # noqa: E402

COUNT_DRIFT = 0.10
FILENAME_SHARE = 0.05
FORMATS = {"pdf", "epub", "pages"}
PAGES_DRIFT = 0.10
PAGE_SAMPLE = 60


def problems_of(manifest, source=None):
    out = []
    items = manifest["items"]
    if not items:
        out.append("no items")
    keys = [i["key"] for i in items]
    if len(set(keys)) != len(keys):
        out.append(f"{len(keys) - len(set(keys))} duplicate keys")
    for i in items:
        if not (i.get("title") or "").strip():
            out.append(f"{i['key']}: empty title")
        if i.get("format") not in FORMATS:
            out.append(f"{i['key']}: format {i.get('format')!r}")
        if i.get("format") == "pages":
            out += page_problems(i)
    for k in ("title", "noun"):
        if not manifest["collection"].get(k):
            out.append(f"collection lacks {k}")
    if source is not None and any(i.get("format") == "pages" for i in items):
        out += page_source_problems(items, source)
    if source is not None and any(i.get("format") in DOC_FORMATS for i in items):
        pack = build.Pack(source)
        try:
            for i in items:
                if i.get("format") not in DOC_FORMATS:
                    continue
                e = pack.lookup(i["path"])
                if e is None or e["mimeType"] not in build.DOC_MIMES:
                    out.append(f"{i['key']}: {i['path']} isn't a PDF/EPUB in {source}")
        finally:
            pack.close()
    return out


DOC_FORMATS = {"pdf", "epub"}


def page_problems(item):
    """A textbook made of pages (Plan LB3): it has pages, in order 0…n-1, each a page id and a title, no page twice."""
    out = []
    pages = item.get("pages") or []
    if not pages:
        return [f"{item['key']}: a textbook with no pages"]
    if [p["ord"] for p in pages] != list(range(len(pages))):
        out.append(f"{item['key']}: its pages aren't in order 0…{len(pages) - 1}")
    ids = [p["pageId"] for p in pages]
    if len(set(ids)) != len(ids):
        out.append(f"{item['key']}: {len(ids) - len(set(ids))} pages twice")
    if any(not (p.get("title") or "").strip() for p in pages):
        out.append(f"{item['key']}: a page with no title")
    if item.get("pageCount") not in (None, len(pages)):
        out.append(f"{item['key']}: page_count {item.get('pageCount')} but {len(pages)} pages")
    return out


def page_source_problems(items, source, sample=PAGE_SAMPLE, seed=3):
    """Each textbook's first page, and a sample of the rest, must have its `content/page_content_<id>.json` in [source]."""
    import random
    import zim_probe as zp  # on build's path
    r = zp.Reader(source, budget=1 << 30)
    out = []
    try:
        z = zp.Zim(r)
        books = [i for i in items if i.get("format") == "pages" and i.get("pages")]
        wanted = [(i["key"], i["pages"][0]) for i in books]
        rest = [(i["key"], p) for i in books for p in i["pages"][1:]]
        wanted += random.Random(seed).sample(rest, min(sample, len(rest)))
        for key, p in wanted:
            if z.find(f"content/page_content_{p['pageId']}.json") is None:
                out.append(f"{key}: page {p['pageId']} ({p['title']!r}) isn't in {source}")
    finally:
        r.close()
    return out


MAGIC = {"pdf": b"%PDF", "epub": b"PK\x03\x04"}


def online_problems(manifest, url, sample=20, seed=20):
    """Reads [sample] located books from [url] by range, as the phone does."""
    import hashlib
    import random
    import zim_probe as zp  # on build's path
    r = zp.Reader(url, budget=1 << 34)
    out = []
    try:
        uuid = r.raw(0, 24)[8:24].hex()
        if manifest.get("zimUuid") and uuid != manifest["zimUuid"]:
            return [f"the file at {url} has UUID {uuid}, the manifest {manifest['zimUuid']}"]
        docs = [i for i in manifest["items"] if i.get("format") in DOC_FORMATS]
        located = [i for i in docs if "zimOffset" in i]
        if len(located) < len(docs):
            out.append(f"{len(docs) - len(located)} items have no byte range")
        for i in random.Random(seed).sample(located, min(sample, len(located))):
            if i.get("sha256"):
                h = hashlib.sha256()
                head = b""
                for chunk in r.stream(i["zimOffset"], i["zimOffset"] + i["bytes"], chunk=1 << 20):
                    head = head or chunk[:4]
                    h.update(chunk)
                if h.hexdigest() != i["sha256"]:
                    out.append(f"{i['key']}: sha256 differs online")
            else:
                head = r.raw(i["zimOffset"], 4)
            if head != MAGIC[i["format"]]:
                out.append(f"{i['key']}: starts {head!r} online, not a {i['format']}")
    finally:
        r.close()
    return out


def drift_of(manifest, previous):
    if previous is None:
        return []
    out = []
    now = {i["key"]: i for i in manifest["items"]}
    before = {i["key"]: i for i in previous["items"]}
    lost = [k for k in before if k not in now]
    if lost:
        sample = ", ".join(f"{before[k]['title']!r}" for k in lost[:5])
        out.append(f"{len(lost)} books lost (keys gone): {sample}{' …' if len(lost) > 5 else ''}")
    if before and abs(len(now) - len(before)) / len(before) > COUNT_DRIFT:
        out.append(f"item count {len(before)} -> {len(now)}")

    def filename_share(items):
        return sum(1 for i in items if i.get("titleSource") == "filename") / max(1, len(items))

    def page_count(items):
        return sum(len(i.get("pages") or []) for i in items)

    pages, prev_pages = page_count(manifest["items"]), page_count(previous["items"])
    if prev_pages and abs(pages - prev_pages) / prev_pages > PAGES_DRIFT:
        out.append(f"textbook pages {prev_pages} -> {pages}")
    share, prev_share = filename_share(manifest["items"]), filename_share(previous["items"])
    if share > FILENAME_SHARE and share > prev_share:
        out.append(f"titles from file names {prev_share:.0%} -> {share:.0%} (the pages may have changed shape)")
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("file")
    ap.add_argument("--source")
    ap.add_argument("--previous")
    ap.add_argument("--online", help="the pack's URL: read a sample of books by range, as a phone does")
    ap.add_argument("--sample", type=int, default=20)
    ap.add_argument("--catalog", help="a catalog.json: its published .gbooks for this pack is --previous")
    a = ap.parse_args(argv)
    if a.catalog and not a.previous:
        name = build.read_gbooks(a.file).get("zimName") if not a.file.endswith(".json") else None
        _, published = build.from_catalog(a.catalog, name) if name else (None, None)
        if published:
            import tempfile
            a.previous = str(build.fetch(published, tempfile.mkdtemp(prefix="gbooks-")))
    problems = []
    if not a.file.endswith(".json"):
        sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "sidecar"))
        import meta
        problems += meta.check(a.file, a.source if a.source and not a.source.startswith("http") else None)
    manifest = build.read_gbooks(a.file)
    problems += problems_of(manifest, a.source)
    if a.online:
        problems += online_problems(manifest, a.online, a.sample)
    drift = drift_of(manifest, build.read_gbooks(a.previous) if a.previous else None)
    for line in problems:
        print(f"problem: {line}")
    for line in drift:
        print(f"drift: {line}")
    if not problems and not drift:
        print(f"ok: {len(manifest['items'])} items")
    return 1 if problems else 2 if drift else 0


if __name__ == "__main__":
    sys.exit(main())
