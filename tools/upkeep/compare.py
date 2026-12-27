#!/usr/bin/env python3
"""A candidate catalog beside the published one, as Neal reads it before signing.

  compare.py PUBLISHED CANDIDATE [--report candidate-report.txt]

Prints markdown: how many of each entry there are, which came and went, renamed titles, what every preset, book set and
readiness tier weighs before and after, the packs that move, and what the build report says it left out (search vectors
among them). `upkeep.py check` writes the same as DIR/compare.md. It reads two files and changes nothing.
"""
import argparse
import json
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "tools/catalog-gen"))
import catalog_gen as cg  # noqa: E402

KINDS = (("packs", "Packs"), ("books", "Books"), ("models", "Models"), ("voices", "Voices"), ("presets", "Presets"),
         ("bookSets", "Book sets"))
MOST = 60  # lines in one list; the rest is counted, not shown


def gb(size, sign=""):
    """GB, or MB under 100 MB, so a small change doesn't read as 0.00."""
    if abs(size) < 1e8:
        return f"{size / 1e6:{sign}.1f} MB"
    return f"{size / 1e9:{sign}.2f} GB"


def change(old, new):
    """`1.20 GB → 1.30 GB (+0.10 GB)`, or the one size when they're equal."""
    if old == new:
        return gb(new)
    return f"{gb(old)} → {gb(new)} ({gb(new - old, '+')})"


def size_of(entry):
    """An item's size as the app shows it: with its search vectors, time index and sidecars."""
    return (entry.get("sizeBytes", 0) + (entry.get("vectors") or {}).get("sizeBytes", 0)
            + (entry.get("timeIndex") or {}).get("sizeBytes", 0) + sum(s["sizeBytes"] for s in entry.get("sidecars", [])))


def by_id(entries):
    return {e["id"]: e for e in entries}


def sizes_in(catalog):
    """Every downloadable thing's size by id, book sets' own books included."""
    entries = [e for kind in ("packs", "books", "models", "voices") for e in catalog.get(kind, [])]
    entries += [b for s in catalog.get("bookSets", []) for b in s.get("books", [])]
    return {e["id"]: size_of(e) for e in entries}


def presets_in(catalog):
    """The catalog's presets and each book set's own (a set's all-books preset has the set's id)."""
    return by_id(catalog.get("presets", []) + [p for s in catalog.get("bookSets", []) for p in s.get("presets", [])])


def listed(lines):
    if len(lines) <= MOST:
        return lines
    return lines[:MOST] + [f"- …and {len(lines) - MOST} more"]


def section(title, lines):
    return [f"### {title}", ""] + (listed(lines) or ["none"]) + [""]


def counts(old, new):
    rows = ["| | published | candidate |", "|---|---|---|"]
    for key, label in KINDS:
        rows.append(f"| {label} | {len(old.get(key, []))} | {len(new.get(key, []))} |")
    rows.append(f"| All packs together | {gb(sum(map(size_of, old.get('packs', []))))} "
                f"| {gb(sum(map(size_of, new.get('packs', []))))} |")
    return rows + [""]


def came_and_went(old, new):
    out = []
    for key, label in KINDS:
        a, b = by_id(old.get(key, [])), by_id(new.get(key, []))
        out += [f"- {label}: **removed** `{i}` ({a[i].get('title')})" for i in sorted(a.keys() - b.keys())]
        out += [f"- {label}: added `{i}` ({b[i].get('title')})" for i in sorted(b.keys() - a.keys())]
    return out


def titles(old, new):
    out = []
    for key, label in KINDS:
        a, b = by_id(old.get(key, [])), by_id(new.get(key, []))
        out += [f"- {label}: `{i}` {a[i].get('title')!r} → {b[i].get('title')!r}"
                for i in sorted(a.keys() & b.keys()) if a[i].get("title") != b[i].get("title")]
    return out


def preset_lines(old, new):
    a, b, was, now = presets_in(old), presets_in(new), sizes_in(old), sizes_in(new)
    out = []
    for i in sorted(a.keys() | b.keys()):
        before, after = a.get(i, {}).get("items", []), b.get(i, {}).get("items", [])
        heavy_before, heavy_after = sum(was.get(x, 0) for x in before), sum(now.get(x, 0) for x in after)
        if before == after and heavy_before == heavy_after:
            continue
        gone, came = sorted(set(before) - set(after)), sorted(set(after) - set(before))
        notes = [f"items {len(before)} → {len(after)}"] if len(before) != len(after) else []
        if gone:
            notes.append("loses " + ", ".join(gone[:10]) + (f" and {len(gone) - 10} more" if len(gone) > 10 else ""))
        if came:
            notes.append("gains " + ", ".join(came[:10]) + (f" and {len(came) - 10} more" if len(came) > 10 else ""))
        out.append(f"- `{i}`: {change(heavy_before, heavy_after)}" + "".join(f"; {n}" for n in notes))
    return out


def book_set_lines(old, new):
    a, b = by_id(old.get("bookSets", [])), by_id(new.get("bookSets", []))
    out = []
    for i in sorted(a.keys() | b.keys()):
        before, after = a.get(i, {}).get("books", []), b.get(i, {}).get("books", [])
        books = f"{len(before)} → {len(after)} books" if len(before) != len(after) else f"{len(after)} books"
        same = "unchanged" if a.get(i) == b.get(i) else "changed"
        out.append(f"- `{i}`: {books}, {change(sum(map(size_of, before)), sum(map(size_of, after)))}, {same}")
    return out


def tier_lines(old, new):
    out = []
    for language in cg.tier_languages(new):
        a, b = cg.tier_sizes(old, language), cg.tier_sizes(new, language)
        for domain in list(b) + [d for d in a if d not in b]:
            before, after = a.get(domain, (0, 0)), b.get(domain, (0, 0))
            if before != after or domain == "All":
                out.append(f"- {language} {domain}: essential {change(before[0], after[0])}, "
                           f"comprehensive {change(before[1], after[1])}")
    return out


def move_lines(old, new):
    a, b = by_id(old.get("packs", [])), by_id(new.get("packs", []))
    out = []
    for i in sorted(a.keys() & b.keys()):
        if a[i] == b[i] or a[i].get("sha256") == b[i].get("sha256") and size_of(a[i]) == size_of(b[i]):
            continue
        out.append(f"- `{i}`: {a[i].get('snapshotDate')} → {b[i].get('snapshotDate')}, "
                   f"{change(size_of(a[i]), size_of(b[i]))}")
    return out


def left_out(report):
    """The build report's "… left out:" and "… kept from the previous catalog" blocks, "Search vectors left out" first."""
    blocks, block = [], None
    for line in report.splitlines():
        if line.endswith(":") and not line.startswith(" ") and (line.endswith(" left out:") or "kept from" in line):
            block = [line]
            blocks.append(block)
        elif block is not None and line.startswith("  "):
            block.append(line)
        else:
            block = None
    blocks.sort(key=lambda b: not b[0].startswith("Search vectors"))
    out = []
    for head, *lines in blocks:
        out += [f"**{head}**", ""] + listed([f"- {line.strip()}" for line in lines]) + [""]
    if not any(b[0].startswith("Search vectors") for b in blocks):
        out = ["**Search vectors left out: not in the build report. Check before signing.**", ""] + out
    return out


def other_keys(old, new):
    skip = {"packs", "books", "models", "voices", "presets", "bookSets", "generatedAt"}
    return [f"- `{k}` differs" for k in sorted((old.keys() | new.keys()) - skip) if old.get(k) != new.get(k)]


def markdown(published, candidate, report=""):
    """The comparison. What a signer must not miss comes first, so a cut-off copy still has it."""
    lines = ["## Candidate against published", "",
             f"Published generated {published.get('generatedAt')}, candidate {candidate.get('generatedAt')}.", ""]
    lines += counts(published, candidate)
    lines += left_out(report)
    lines += section("Added and removed", came_and_went(published, candidate))
    lines += section("Titles changed", titles(published, candidate))
    lines += section("Presets that changed", preset_lines(published, candidate))
    lines += section("Book sets", book_set_lines(published, candidate))
    lines += section("Readiness tiers", tier_lines(published, candidate))
    lines += section("Packs that move", move_lines(published, candidate))
    lines += section("Other parts of the catalog", other_keys(published, candidate))
    return "\n".join(lines).rstrip() + "\n"


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("published")
    ap.add_argument("candidate")
    ap.add_argument("--report", help="the candidate's build report, for what was left out")
    a = ap.parse_args(argv)
    load = lambda f: json.loads(pathlib.Path(f).read_text(encoding="utf-8"))  # noqa: E731
    report = pathlib.Path(a.report).read_text(encoding="utf-8") if a.report else ""
    print(markdown(load(a.published), load(a.candidate), report), end="")
    return 0


if __name__ == "__main__":
    sys.exit(main())
