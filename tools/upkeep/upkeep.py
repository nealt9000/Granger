#!/usr/bin/env python3
"""The upkeep loop, step 1 (docs/superpowers/specs/2026-11-09-upkeep-loop.md): find what needs doing, change nothing.

  upkeep.py check [--out DIR] [--published catalog/catalog.json] [--curated tools/catalog-gen/curated.json]
                  [--deadlines docs/deadlines.json] [--vendor tools/vendor.json]

`check` builds a candidate catalog against the published one (`catalog_gen.py build --previous`, so packs whose newer
snapshot isn't safe yet keep their pins), compares the two, checks every published link and the tier budgets,
raises the dates in docs/deadlines.json that are 90 days away or less, names the pins in tools/vendor.json that have a
newer upstream release, and writes to DIR (default ~/granger-upkeep/<date>):

  findings.json   one finding per thing to know or do: {kind, group, ids, summary, action}
  report.md       the same, short enough to read on a phone, grouped: needs Neal, ready, review, waiting
  candidate.json  the candidate catalog (unsigned), for the apply playbook; candidate-report.txt is its build report
  compare.md      the candidate beside the published catalog: bookSets, presets, titles, sizes (compare.py)

Each finding's `kind` is one of KINDS, and its `action` is that kind's playbook in tools/upkeep/README.md. An agent
running the loop takes one finding at a time and follows its playbook; it never signs, uploads, pushes or uses the
GPU. Run with ~/.venvs/granger-catalog/bin/python (catalog_gen's libraries).
"""
import argparse
import datetime
import json
import pathlib
import re
import subprocess
import sys
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
REPO_ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(REPO_ROOT / "tools/catalog-gen"))
sys.path.insert(0, str(REPO_ROOT / "tools/bookpacks"))
import catalog_gen as cg  # noqa: E402
import compare as comparison  # noqa: E402

DEADLINE_DAYS = 90

GROUPS = ("needs-neal", "ready", "review", "waiting")
GROUP_TITLES = {"needs-neal": "Needs Neal", "ready": "Ready to apply", "review": "Review", "waiting": "Waiting"}

# kind: (group, playbook). The playbooks are spelled out in README.md under the same names.
KINDS = {
    "snapshot-ready": ("ready", "apply-candidate"),
    "pack-added": ("ready", "apply-candidate"),
    "copy-changed": ("review", "review-copy"),
    "snapshot-held-mirror": ("waiting", "none: a later run takes it once every mirror has the file"),
    "snapshot-held-vectors": ("needs-neal", "rebuild-vectors (Mac GPU: ask Neal)"),
    "snapshot-held-timeindex": ("needs-neal", "rebuild-timeindex"),
    "snapshot-held-sidecar": ("needs-neal", "rebuild-sidecar"),
    "snapshot-held-format": ("needs-neal", "new-format"),
    "snapshot-forced": ("needs-neal", "rebuild-vectors / rebuild-timeindex: the old file is gone, so the pack moved anyway"),
    "derived-dropped": ("needs-neal", "rebuild-vectors / rebuild-timeindex / rebuild-sidecar"),
    "pack-withdrawn": ("review", "replace-or-drop (nothing breaks while its file answers)"),
    "pack-removed": ("needs-neal", "replace-or-drop"),
    "dead-link": ("needs-neal", "replace-or-drop"),
    "candidate-dead-link": ("needs-neal", "replace-or-drop"),
    "budget-over": ("needs-neal", "budget-call"),
    "repo-change": ("review", "review-repo-change"),
    "build-failed": ("needs-neal", "fix-build"),
    "bookpack-drift": ("needs-neal", "bookpack-drift"),
    "bookpack-candidate": ("needs-neal", "bookpack-candidate"),
    "deadline": ("needs-neal", "deadline"),
    "vendor-behind": ("review", "bump-vendor"),
    "vendor-unchecked": ("review", "bump-vendor"),
}


def finding(kind, ids, summary):
    group, action = KINDS[kind]
    return {"kind": kind, "group": group, "ids": sorted(ids), "summary": summary, "action": action}


def compare(published, candidate, holds):
    """Findings from the candidate catalog against the published one, and the hold records the build made."""
    out = []
    old = {p["id"]: p for p in published.get("packs", [])}
    new = {p["id"]: p for p in candidate.get("packs", [])}
    for h in holds:
        if "withdrawn" in h["reasons"]:
            if h["held"]:  # else the pack is gone from the candidate: pack-removed below
                out.append(finding("pack-withdrawn", h["ids"], f"{h['zim']}: no longer in Kiwix's catalog, kept at "
                                                               f"{h['from']} while its file answers"))
            continue
        if not h["held"]:
            out.append(finding("snapshot-forced", h["ids"], f"{h['zim']}: moved {h['from']} → {h['to']} because "
                                                            f"{h['from']} no longer answers; {', '.join(h['reasons'])}"))
            continue
        for reason, kind in (("vectors", "snapshot-held-vectors"), ("timeIndex", "snapshot-held-timeindex"),
                             ("mirror", "snapshot-held-mirror"), ("format", "snapshot-held-format")):
            if reason in h["reasons"]:
                out.append(finding(kind, h["ids"], f"{h['zim']}: {h['to']} waits, " + (f"{h['from']} kept" if h["from"]
                                                                                        else "not listed yet")))
        # Any other reason is a sidecar kind (gqid, glink…) the new file has no build of yet (Linked Library spec §5.2).
        for kind in [r for r in h["reasons"] if r not in ("vectors", "timeIndex", "mirror", "format")]:
            out.append(finding("snapshot-held-sidecar", h["ids"], f"{h['zim']}: {h['to']} waits for its {kind} sidecar, {h['from']} kept"))
    moved = {}
    for pid in new.keys() & old.keys():
        a, b = old[pid], new[pid]
        if a.get("sha256") != b.get("sha256"):
            moved.setdefault(b.get("zimName") or pid, []).append(pid)
        for field in ("title", "description"):
            if a.get(field) != b.get(field):
                out.append(finding("copy-changed", [pid], f"{pid} {field}: {a.get(field)!r} → {b.get(field)!r}"))
        for key, label in (("vectors", "search vectors"), ("timeIndex", "time index")):
            if a.get(key) and not b.get(key):
                out.append(finding("derived-dropped", [pid], f"{pid} loses its {label}"))
        lost = {s["kind"] for s in a.get("sidecars", [])} - {s["kind"] for s in b.get("sidecars", [])}
        for kind in sorted(lost):
            out.append(finding("derived-dropped", [pid], f"{pid} loses its {kind} sidecar"))
    forced = {pid for h in holds if not h["held"] for pid in h["ids"]}
    for zim, ids in sorted(moved.items()):
        if set(ids) & forced:
            continue
        p = new[ids[0]]
        gb = sum(new[i]["sizeBytes"] - old[i]["sizeBytes"] for i in ids) / 1e9
        out.append(finding("snapshot-ready", ids, f"{zim}: {old[ids[0]].get('snapshotDate')} → {p.get('snapshotDate')}"
                                                  f" ({gb:+.2f} GB)"))
    for pid in sorted(new.keys() - old.keys()):
        out.append(finding("pack-added", [pid], f"{pid}: {new[pid].get('title')} ({new[pid]['sizeBytes'] / 1e9:.2f} GB)"))
    for pid in sorted(old.keys() - new.keys()):
        out.append(finding("pack-removed", [pid], f"{pid}: {old[pid].get('title')} is no longer in Kiwix's catalog"))
    rest = lambda c: {k: v for k, v in c.items() if k not in ("packs", "generatedAt")}  # noqa: E731
    if rest(published) != rest(candidate):
        keys = sorted(k for k in rest(published).keys() | rest(candidate).keys()
                      if rest(published).get(k) != rest(candidate).get(k))
        out.append(finding("repo-change", [], f"the catalog's {', '.join(keys)} differ from the published one "
                                              "(a repo change since the last signing)"))
    return out


BOOK_MIMES = ("application/pdf", "application/epub+zip")


def looks_like_books(counter):
    """
    Plan KB2's audit rule, from a ZIM's Counter metadata: at least 3 PDFs/EPUBs, and either as many documents as half
    its HTML pages or no more than 10 pages (a container whose pages only wrap the files).
    """
    docs = sum(counter.get(m, 0) for m in BOOK_MIMES)
    html = sum(n for m, n in counter.items() if m.startswith("text/html"))
    return docs >= 3 and (docs >= 0.5 * html or html <= 10), docs, html


def _probe_counter(url):
    import zim_probe
    record = zim_probe.probe(url)
    if record.get("error"):
        raise IOError(record["error"])
    return zim_probe.parse_counter(record.get("metadata", {}).get("Counter"))


def _dry_rebuild(name, url, cfg, previous_url):
    """(drift lines, item count) for a rebuild of [name]'s manifest from [url], against its published one."""
    import tempfile
    import build as bookbuild
    import check as bookcheck
    previous = bookbuild.read_gbooks(bookbuild.fetch(previous_url, tempfile.mkdtemp(prefix="gbooks-"))) \
        if previous_url else None
    # No body reads for a drift check: Courses the release build took are kept as they were (Plan LB3 round 2).
    manifest = bookbuild.build(name, url, cfg, previous, body_check=False)
    return bookcheck.problems_of(manifest) + bookcheck.drift_of(manifest, previous), len(manifest["items"])


def bookpack_findings(published, candidate, holds, config=None, probe=_probe_counter, rebuild=_dry_rebuild):
    """
    Plan KB2 §5. A pack held for its gbooks sidecar is rebuilt in memory (range reads, nothing written or uploaded) and
    compared with its published manifest: drift or a failing extractor is `bookpack-drift`, so Neal looks before the
    agent uploads. A new pack, or a new snapshot, that looks like a book bundle and isn't in book_packs.json (as a pack
    or as reviewed `notBooks`) is a `bookpack-candidate`.
    """
    if config is None:
        file = REPO_ROOT / "tools/bookpacks/book_packs.json"
        config = json.loads(file.read_text(encoding="utf-8")) if file.exists() else {}
    packs, not_books = config.get("packs", {}), config.get("notBooks", {})
    out = []
    old = {p["id"]: p for p in published.get("packs", [])}
    new = {p["id"]: p for p in candidate.get("packs", [])}
    for h in holds:
        if not h["held"] or "gbooks" not in h["reasons"] or h["zim"] not in packs:
            continue
        name = h["zim"]
        url = h.get("toUrl")
        previous_url = next((s["url"] for p in published.get("packs", []) if p.get("zimName") == name
                             for s in p.get("sidecars", []) if s.get("kind") == "gbooks"), None)
        if not url:
            continue
        try:
            lines, n = rebuild(name, url, packs[name], previous_url)
        except Exception as e:  # noqa: BLE001 - an extractor that breaks on a new snapshot is the finding
            out.append(finding("bookpack-drift", h["ids"], f"{name}: the manifest builder failed on {h['to']}: {e}"))
            continue
        if lines:
            out.append(finding("bookpack-drift", h["ids"], f"{name} {h['to']} ({n} items): " + "; ".join(lines)))
    changed = [pid for pid in new if pid not in old or old[pid].get("sha256") != new[pid].get("sha256")]
    seen = set()
    for pid in sorted(changed):
        p = new[pid]
        name = p.get("zimName") or pid
        if name in seen or name in packs or name in not_books or p.get("content") == "books":
            continue
        seen.add(name)
        try:
            counter = probe(p["urls"][0])
        except Exception:  # noqa: BLE001 - an unreadable pack is the link check's business, not this one's
            continue
        books, docs, html = looks_like_books(counter)
        if books:
            out.append(finding("bookpack-candidate", [pid], f"{name}: {docs} PDF/EPUB files beside {html} HTML pages; "
                                                            "a book collection?"))
    return out


def budget_findings(catalog):
    out = []
    for language, budget in cg.TIER_BUDGETS.items():
        sizes = cg.tier_sizes(catalog, language).get("All")
        if not sizes:
            continue
        for name, size, limit in (("Efficient", sizes[0], budget[0]), ("Comprehensive", sizes[1], budget[1])):
            if size >= limit:
                out.append(finding("budget-over", [], f"{language} {name} is {size / 1e9:.1f} GB, over its "
                                                      f"{limit / 1e9:.0f} GB budget"))
    return out


def link_findings(published, candidate, status=None, sleep=None):
    """Dead links in the published catalog, and in the candidate's new links."""
    kw = {"status": status or cg.http_status}
    if sleep:
        kw["sleep"] = sleep
    old_urls = cg.catalog_urls(published)
    owners = {}
    for kind in ("packs", "models", "books", "voices"):
        for e in published.get(kind, []) + candidate.get(kind, []):
            for u in e.get("urls", []) + [e.get("url"), (e.get("vectors") or {}).get("url"),
                                          (e.get("timeIndex") or {}).get("url")] + [s.get("url") for s in e.get("sidecars", [])]:
                if u:
                    owners.setdefault(u, e["id"])
    out = [finding("dead-link", [owners.get(u, "?")], f"{u}: {why}") for u, why in cg.dead_links(old_urls, **kw)]
    fresh = sorted(set(cg.catalog_urls(candidate)) - set(old_urls))
    out += [finding("candidate-dead-link", [owners.get(u, "?")], f"{u}: {why}") for u, why in cg.dead_links(fresh, **kw)]
    return out


def deadline_findings(deadlines, today):
    """The dates in docs/deadlines.json at most DEADLINE_DAYS away, soonest first. A passed one stays until it's changed."""
    out = []
    for d in sorted(deadlines, key=lambda d: d["date"]):
        days = (datetime.date.fromisoformat(d["date"]) - today).days
        if days > DEADLINE_DAYS:
            continue
        when = f"in {days} days" if days > 1 else "tomorrow" if days == 1 else "today" if days == 0 else \
            f"PASSED {-days} day{'s' if days < -1 else ''} ago"
        guess = ", estimated: not announced when this was written" if d.get("estimated") else ""
        out.append(finding("deadline", [d["id"]], f"{d['title']}: {d['date']} ({when}{guess}). {d['action']}"))
    return out


def version_key(version):
    """14.2.1-2 → (14, 2, 1, 2), so versions compare as numbers."""
    return tuple(int(n) for n in re.findall(r"\d+", version))


def latest_version(upstream):
    """
    The newest version upstream offers: the highest vX.Y.Z tag of a GitHub repository, or the highest match in a
    download folder's listing. Tags, not GitHub's "latest release", which for sherpa-onnx is its `nightly`.
    """
    if "tags" in upstream:
        out = subprocess.run(["git", "ls-remote", "--tags", "--refs", f"https://github.com/{upstream['tags']}"],
                             capture_output=True, text=True, check=True, timeout=60).stdout
        found = re.findall(r"refs/tags/v(\d+\.\d+\.\d+)$", out, re.M)
    else:
        with urllib.request.urlopen(upstream["index"], timeout=60) as response:
            found = re.findall(upstream["pattern"], response.read().decode("utf-8", "replace"))
    if not found:
        raise ValueError("no versions found")
    return max(found, key=version_key)


def vendor_findings(pins, latest=latest_version):
    """The pins Dependabot can't see that upstream has moved past. One that can't be looked up is said, not skipped."""
    out, seen = [], {}
    for name, pin in pins.items():
        source = json.dumps(pin["upstream"], sort_keys=True)
        try:
            if source not in seen:
                seen[source] = latest(pin["upstream"])
            newest = seen[source]
        except Exception as e:  # noqa: BLE001 - an upstream that moved or is down must not stop the catalog check
            out.append(finding("vendor-unchecked", [name], f"{name}: could not ask upstream for its newest version: {e}"))
            continue
        if version_key(newest) > version_key(pin["version"]):
            out.append(finding("vendor-behind", [name], f"{name}: {newest} is out, {pin['version']} pinned"))
    return out


def report(findings, meta):
    lines = [f"# Upkeep check {meta['date']}", ""]
    counts = {g: sum(1 for f in findings if f["group"] == g) for g in GROUPS}
    lines.append(" · ".join(f"{GROUP_TITLES[g]}: {counts[g]}" for g in GROUPS))
    lines.append("")
    if not findings:
        lines += ["Nothing to do: the published catalog is current, every link answers, budgets fit.", ""]
    for g in GROUPS:
        group = [f for f in findings if f["group"] == g]
        if not group:
            continue
        lines += [f"## {GROUP_TITLES[g]}", ""]
        for f in group:
            lines.append(f"- **{f['kind']}**: {f['summary']}  \n  → {f['action']}")
        lines.append("")
    lines += [f"Published catalog generated {meta.get('published')}; {meta.get('links', 0)} links checked."]
    return "\n".join(lines) + "\n"


def check(out_dir, published_path, curated_path, build=cg.build, status=None, sleep=None, today=None,
          bookpacks=bookpack_findings, deadlines_path=REPO_ROOT / "docs/deadlines.json",
          vendor=vendor_findings, vendor_path=REPO_ROOT / "tools/vendor.json"):
    today = today or datetime.date.today()
    # First, so a mistake in the file stops the run at once and not after the build.
    deadlines = deadline_findings(json.loads(pathlib.Path(deadlines_path).read_text(encoding="utf-8"))["deadlines"], today)
    pins = json.loads(pathlib.Path(vendor_path).read_text(encoding="utf-8"))
    out_dir = pathlib.Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    published = json.loads(pathlib.Path(published_path).read_text(encoding="utf-8"))
    curated = json.loads(pathlib.Path(curated_path).read_text(encoding="utf-8"))
    findings, holds, lines = [], [], []
    try:
        candidate = build(curated, report=lines, previous=published, status=status, holds=holds)
    except SystemExit as e:  # catalog_gen stops a build with SystemExit("why")
        candidate = None
        findings.append(finding("build-failed", [], str(e)))
    if candidate is not None:
        (out_dir / "candidate.json").write_text(json.dumps(candidate, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        lines += cg.tier_tables(candidate)  # as `catalog_gen.py build` ends kiwix-report.txt
        (out_dir / "candidate-report.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
        (out_dir / "compare.md").write_text(comparison.markdown(published, candidate, "\n".join(lines)), encoding="utf-8")
        findings += compare(published, candidate, holds)
        findings += budget_findings(candidate)
        findings += bookpacks(published, candidate, holds)
    findings += link_findings(published, candidate or published, status, sleep)
    findings += vendor(pins)
    findings += deadlines
    order = {g: i for i, g in enumerate(GROUPS)}
    findings.sort(key=lambda f: (order[f["group"]], f["kind"], [] if f["kind"] == "deadline" else f["ids"]))
    meta = {"date": today.isoformat(), "published": published.get("generatedAt"),
            "links": len(cg.catalog_urls(published))}
    (out_dir / "findings.json").write_text(json.dumps({**meta, "findings": findings}, indent=1, ensure_ascii=False) + "\n",
                                           encoding="utf-8")
    (out_dir / "report.md").write_text(report(findings, meta), encoding="utf-8")
    return findings


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="command", required=True)
    c = sub.add_parser("check")
    c.add_argument("--out", default=str(pathlib.Path.home() / "granger-upkeep" / datetime.date.today().isoformat()))
    c.add_argument("--published", default=str(REPO_ROOT / "catalog/catalog.json"))
    c.add_argument("--curated", default=str(REPO_ROOT / "tools/catalog-gen/curated.json"))
    c.add_argument("--deadlines", default=str(REPO_ROOT / "docs/deadlines.json"))
    c.add_argument("--vendor", default=str(REPO_ROOT / "tools/vendor.json"))
    a = ap.parse_args(argv)
    findings = check(a.out, a.published, a.curated, deadlines_path=a.deadlines, vendor_path=a.vendor)
    counts = {g: sum(1 for f in findings if f["group"] == g) for g in GROUPS}
    print(f"{a.out}/report.md: " + ", ".join(f"{GROUP_TITLES[g].lower()} {counts[g]}" for g in GROUPS))
    return 0


if __name__ == "__main__":
    sys.exit(main())
