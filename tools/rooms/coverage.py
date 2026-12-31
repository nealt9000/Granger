#!/usr/bin/env python3
"""GRA-223: how much of each room each Wikipedia pack holds, for "Keep this room" to show.

  coverage.py --classes CLASSES --subjects SUBJECTS.sqlite --items en=ITEMS_ENWIKI --items es=ITEMS_ESWIKI \
              --gqid DIR [--gqid DIR …]

A room is a lens (`subject.lens`, tools/subjects/lenses.json). Its size, per language, is every article in it: what any
published index says is in it, plus every article of the full Wikipedia (the items files) by the labels the indexes are
built from (SUBJECTS, and the same rules alone for articles no index holds). So a percentage is a share of the whole
room, not of what packs happen to have. Topics flagged as never volunteered (flags kind 1) count nowhere.

The DIRs must hold the index of every Wikipedia pack in the catalog (matched by sha256, so a stale one fails). One entry
per pack family (zimName), read from the flavour the app offers: no pictures, else with pictures. Writes
room_coverage.json, which `catalog_gen.py rooms` puts in the catalog:

  {"version": 1,
   "languages": {"en": {"packs": [zimName…], "general": [zimName…],
                        "rooms": {"religion.myths": {"total": N, "held": [[mask, count]…]}}}},
   "also": {"religion.myths": [pack id…]}}

`held` counts the room's articles by which packs hold them (bit i of mask is packs[i]), so the app can say what any
choice of packs holds together. A pack holding under 1% of a room has no bit there. `also` is also.json: hand-picked
packs on a room's subject that aren't Wikipedia, shown with no percentage.
"""
import argparse
import collections
import glob
import hashlib
import json
import os
import sqlite3
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
VERSION = 1
MIN_SHARE = 0.01
# Packs that aren't about one subject: the app lists them apart.
GENERAL = ("top", "top1m", "all", "100")
# No pictures, else with them (the "100" pack has one unnamed flavour). "mini" has only articles' openings: never offered.
FLAVOURS = ("nopic", "maxi", "")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def language_of(pack_id):
    return pack_id.split("_")[1]


def is_general(zim_name):
    return zim_name.split("_", 2)[2] in GENERAL


def families(catalog):
    """{language: {zimName: the gqid sha256 of the flavour offered}}, and the languages' `all` packs without an index
    (which hold every article by definition)."""
    by_name = collections.defaultdict(dict)
    for p in catalog["packs"]:
        if p["id"].startswith("wikipedia_") and p.get("zimName") and not p.get("sample"):
            sha = next((s["sha256"] for s in p.get("sidecars") or [] if s["kind"] == "gqid"), None)
            by_name[p["zimName"]][p.get("flavour") or ""] = sha
    out, whole = collections.defaultdict(dict), collections.defaultdict(list)
    for name, flavours in sorted(by_name.items()):
        offered = next((f for f in FLAVOURS if f in flavours), None)
        if offered is None:
            continue
        sha, lang = flavours[offered], language_of(name)
        if name.endswith("_all"):
            whole[lang].append(name)
        elif sha:
            out[lang][name] = sha
    return out, whole


def read_index(path):
    """(articles' qids, {qid: set of rooms}, never-volunteered qids) of one .gqid."""
    db = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    try:
        tables = {n for (n,) in db.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
        qids = {q for (q,) in db.execute("SELECT qid FROM articles")}
        rooms = collections.defaultdict(set)
        if "facets" in tables:
            listed = json.loads(db.execute("SELECT value FROM meta WHERE key = 'facets'").fetchone()[0])
            key = {f["code"]: f"{s}.{f['id']}" for s, fs in listed.items() for f in fs}
            for code, q in db.execute("SELECT facet, qid FROM facets"):
                rooms[q].add(key[code])
        flagged = {q for (q,) in db.execute("SELECT qid FROM flags WHERE kind = 1")} if "flags" in tables else set()
    finally:
        db.close()
    return qids, rooms, flagged


def labelled(subjects_path):
    """(qids SUBJECTS knows, {qid: rooms}): the labels the published indexes were built from."""
    db = sqlite3.connect(f"file:{subjects_path}?mode=ro", uri=True)
    known = {q for (q,) in db.execute("SELECT qid FROM how")}
    rooms = collections.defaultdict(set)
    for q, key in db.execute("SELECT qid, facet FROM facets"):
        rooms[q].add(key)
    db.close()
    return known, rooms


def rule_labeller(classes):
    """item record -> its rooms by the rules alone, as tools/subjects/build.py labels a pack without vectors."""
    sys.path.insert(0, os.path.join(HERE, "..", "subjects"))
    from assign import Rules, load_classes, load_spec
    from facets import Facets, load_facets
    from lenses import Lenses, load_lenses
    parents, labels = load_classes(classes)
    spec, bad = load_spec(labels)
    facet_spec, fbad, weak = load_facets(spec)
    lenses, lbad = load_lenses(spec, labels, facet_spec=facet_spec)
    if bad or fbad or lbad:
        raise SystemExit("subjects/facets/lenses problems:\n  " + "\n  ".join(bad + fbad + lbad))
    rules, fx, lx = Rules(spec, parents, labels), Facets(facet_spec, parents, spec, weak), Lenses(lenses, parents, spec)

    def rooms_of(r):
        main, subjects, _ = rules.rules_only(r)
        if not main:
            return []
        facet = fx.rule(r, main)
        return lx.match(r, subjects, f"{main}.{facet}" if facet else None)

    return rooms_of


def full_items(items_path, known, known_rooms, rooms_of):
    """(qid, rooms) for every article of a full Wikipedia that is in a room."""
    with open(items_path, encoding="utf8") as f:
        for line in f:
            r = json.loads(line)
            q = int(r["q"][1:])
            rooms = known_rooms.get(q) if q in known else rooms_of(r)
            if rooms:
                yield q, rooms


def language_coverage(indexes, whole, full):
    """One language: {packs, general, rooms}. indexes: {zimName: read_index()}; whole: zimNames holding everything;
    full: (qid, rooms) pairs of the full Wikipedia."""
    member = collections.defaultdict(set)   # qid -> rooms
    flagged = set()
    for _, rooms, bad in indexes.values():
        flagged |= bad
        for q, keys in rooms.items():
            member[q].update(keys)
    for q, keys in full:
        member[q].update(keys)
    names = sorted(set(indexes) | set(whole))
    everywhere = sum(1 << i for i, n in enumerate(names) if n in whole)
    held = collections.defaultdict(int)     # qid -> mask of the packs holding it
    for i, name in enumerate(names):
        if name in indexes:
            for q in indexes[name][0]:
                if q in member:
                    held[q] |= 1 << i
    counts = collections.defaultdict(collections.Counter)   # room -> {mask: articles}
    for q, keys in member.items():
        if q not in flagged:
            for key in keys:
                counts[key][held.get(q, 0) | everywhere] += 1
    out, used = {}, 0
    for key, by_mask in sorted(counts.items()):
        total = sum(by_mask.values())
        keep = 0
        for i in range(len(names)):
            if sum(n for m, n in by_mask.items() if m >> i & 1) >= MIN_SHARE * total:
                keep |= 1 << i
        merged = collections.Counter()
        for m, n in by_mask.items():
            if m & keep:
                merged[m & keep] += n
        used |= keep
        out[key] = {"total": total, "held": merged}
    # Packs that hold 1% of no room are left out, and the masks renumbered.
    kept = [i for i in range(len(names)) if used >> i & 1]
    for room in out.values():
        room["held"] = sorted([sum(1 << j for j, i in enumerate(kept) if m >> i & 1), n] for m, n in room["held"].items())
    packs = [names[i] for i in kept]
    return {"packs": packs, "general": [n for n in packs if is_general(n)], "rooms": out}


def find_indexes(dirs, wanted):
    """{sha256: path} for the wanted hashes among the .gqid files of dirs; fails naming what's missing."""
    found = {}
    for d in dirs:
        for f in sorted(glob.glob(os.path.join(d, "*.gqid"))):
            digest = sha256(f)
            if digest in wanted:
                found[digest] = f
    missing = sorted(name for digest, name in wanted.items() if digest not in found)
    if missing:
        raise SystemExit("No index matching the catalog for: " + ", ".join(missing))
    return found


def check_also(also, catalog, rooms):
    ids = {p["id"] for p in catalog["packs"]}
    bad = [f"{room}: no such room" for room in also if room not in rooms]
    bad += [f"{room}: no pack {i}" for room, listed in also.items() for i in listed if i not in ids]
    if bad:
        raise SystemExit("also.json:\n  " + "\n  ".join(bad))


def build(catalog, dirs, items, known, known_rooms, rooms_of, also, log=print):
    fams, whole = families(catalog)
    paths = find_indexes(dirs, {sha: name for f in fams.values() for name, sha in f.items()})
    languages = {}
    for lang in sorted(items):
        if lang not in fams:
            continue
        indexes = {name: read_index(paths[sha]) for name, sha in fams[lang].items()}
        languages[lang] = language_coverage(indexes, whole.get(lang, []), full_items(items[lang], known, known_rooms, rooms_of))
        log(f"{lang}: {len(languages[lang]['packs'])} packs, {len(languages[lang]['rooms'])} rooms")
    check_also(also, catalog, {r for c in languages.values() for r in c["rooms"]})
    return {"version": VERSION, "languages": languages, "also": also}


def dump(data):
    return json.dumps(data, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n"


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--catalog", default=os.path.join(HERE, "..", "..", "catalog", "catalog.json"))
    p.add_argument("--classes", required=True)
    p.add_argument("--subjects", required=True, help="tools/subjects/build.py's file")
    p.add_argument("--items", action="append", required=True, help="LANG=wdfilter items file of the full Wikipedia")
    p.add_argument("--gqid", action="append", required=True, help="a folder of the catalog's .gqid indexes")
    p.add_argument("--also", default=os.path.join(HERE, "also.json"))
    p.add_argument("--out", default=os.path.join(HERE, "room_coverage.json"))
    a = p.parse_args(argv)
    catalog = json.load(open(a.catalog, encoding="utf8"))
    known, known_rooms = labelled(a.subjects)
    data = build(catalog, a.gqid, dict(x.split("=", 1) for x in a.items), known, known_rooms, rule_labeller(a.classes),
                 json.load(open(a.also, encoding="utf8")), log=lambda m: print(m, file=sys.stderr, flush=True))
    with open(a.out, "w", encoding="utf8") as f:
        f.write(dump(data))


if __name__ == "__main__":
    main()
