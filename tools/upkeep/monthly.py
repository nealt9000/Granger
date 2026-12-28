#!/usr/bin/env python3
"""The monthly Mac batch for Kiwix's new Wikipedia files (GRA-006; guide: tools/upkeep/MONTHLY.md).

  ~/.venvs/granger-catalog/bin/python tools/upkeep/monthly.py --plan    # what is new, how big, how long; builds nothing
  ~/.venvs/granger-catalog/bin/python tools/upkeep/monthly.py           # download, rebuild, check, candidate catalog

A job is a Wikipedia release descriptor (search vectors, time index or gqid) whose source file is no longer the newest one
Kiwix lists. Every step skips what is already done, so a stopped run is started again with the same command. It uploads,
signs, commits and deletes nothing; it ends with the files Neal uploads.
"""
import argparse
import datetime
import hashlib
import json
import os
import pathlib
import shutil
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
HOME = pathlib.Path.home()
DRIVE = HOME / "Developer/Granger"  # a link to the X10 Pro
CATALOG_PY = HOME / ".venvs/granger-catalog/bin/python"
VECTORS_PY = HOME / ".venvs/granger-vectors/bin/python"
PACK_PY = HOME / ".venvs/granger-pack/bin/python"
ITEMS = "/Volumes/X10 Pro/granger-ll/items-{site}.jsonl"
CLASSES = DRIVE / "granger-g1/classes.jsonl"
REPO = "nealt9000/Granger"
RELEASE = "https://github.com/" + REPO + "/releases/download/{tag}/{name}"
# Kind -> (descriptor folder, descriptor name's ending, release tag's stem)
KINDS = {"vectors": ("tools/vectors/releases", ".json", "vectors-v2"),
         "timeindex": ("tools/timeindex/releases", ".json", "timeindex"),
         "gqid": ("tools/sidecar/releases", ".gqid.json", "sidecars")}
CHUNKS_PER_GPU_HOUR = 80_000
MAX_GPU_HOURS = 24


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 22), b""):
            h.update(block)
    return h.hexdigest()


def descriptors(root=ROOT):
    """(kind, path, descriptor) of every Wikipedia pack's vectors, time index and gqid."""
    for kind, (folder, ending, _) in KINDS.items():
        for path in sorted((pathlib.Path(root) / folder).glob("wikipedia_*" + ending)):
            d = json.loads(path.read_text(encoding="utf-8"))
            # `<id>.gqid.2026-04.json` keeps an old file's index for a flavour held there; it is never rebuilt.
            if path.name == d["id"] + ending:
                yield kind, path, d


def jobs_of(found, pins, published):
    """
    The [found] descriptors built from another file than the one Kiwix lists now ([pins], by pack id), and those a
    stopped run left half done: a file the [published] catalog doesn't name, with no upload address yet.
    """
    known = json.dumps(published)
    return [{"kind": kind, "id": d["id"], "descriptor": str(path), "old": d, "pin": pins[d["id"]]}
            for kind, path, d in found if d["id"] in pins
            and (d["sourceSha256"] != pins[d["id"]]["sha256"] or not d.get("url") and d["fileName"] not in known)]


def estimate(jobs, published, sources):
    """(bytes to download, GPU hours). A new file's chunk count is taken to grow as its size did."""
    old = {p["id"]: p["sizeBytes"] for p in published["packs"]}
    need = {j["id"]: j["pin"] for j in jobs}
    download = sum(p["sizeBytes"] for i, p in need.items() if not zim_path(sources, p).exists())
    hours = sum(j["old"]["count"] * j["pin"]["sizeBytes"] / old.get(j["id"], j["pin"]["sizeBytes"])
                for j in jobs if j["kind"] == "vectors") / CHUNKS_PER_GPU_HOUR
    return download, hours


def zim_path(sources, pin):
    return pathlib.Path(sources) / f"{pin['id']}_{pin['snapshotDate']}.zim"


def newest_pins(published, ids):
    """{pack id: entry pinned to Kiwix's newest file} for [ids]."""
    sys.path.insert(0, str(ROOT / "tools/catalog-gen"))
    import catalog_gen as cg
    rows = {p["id"]: p for p in published["packs"]}
    feed = cg.kiwix_feed()
    out = {}
    for pid in sorted(ids):
        row = rows.get(pid)
        if not row:
            continue
        name = row["zimName"]
        matches = [e for e in feed if e["name"] == name and cg.pack_id(name, e["flavour"]) == pid]
        if matches:
            out[pid] = cg.pin(max(matches, key=lambda e: e["updated"]), row)
    return out


def run(cmd, log=None, shell=False, env=None):
    print("$ " + (cmd if shell else " ".join(map(str, cmd))), flush=True)
    subprocess.run(cmd, check=True, shell=shell, cwd=ROOT, env=env, executable="/bin/bash" if shell else None)


def download(pin, sources):
    """The pin's file, verified by sha256. A part file is resumed; Wikimedia's mirror is tried first (far faster)."""
    path = zim_path(sources, pin)
    mark = path.with_name(path.name + ".ok")
    if path.exists() and mark.exists():
        return path
    part = path if path.exists() else path.with_name(path.name + ".part")
    if not path.exists():
        name = pin["urls"][0].rsplit("/", 1)[1]
        mirrors = [f"https://dumps.wikimedia.org/kiwix/zim/wikipedia/{name}"] + pin["urls"]
        for url in mirrors:
            print(f"downloading {url}", flush=True)
            if subprocess.run(["curl", "-sfL", "--retry", "5", "-C", "-", "-o", str(part), url]).returncode == 0:
                break
        else:
            raise SystemExit(f"{pin['id']}: no mirror served the file; run again later")
    got = sha256(part)
    if got != pin["sha256"]:
        raise SystemExit(f"{part}: sha256 {got} is not Kiwix's {pin['sha256']}; move it aside and run again")
    if part != path:
        part.rename(path)
    mark.write_text(got + "\n")
    return path


def publish_fields(job, built, out, tag_date):
    """Writes the descriptor with [built]'s size, sha256 and the address it will be uploaded to."""
    path = pathlib.Path(job["descriptor"])
    d = json.loads(path.read_text(encoding="utf-8"))
    out = pathlib.Path(out)
    tag = f"{KINDS[job['kind']][2]}-{tag_date}"
    target = out / "release" / tag / built.name
    target.parent.mkdir(parents=True, exist_ok=True)
    target.unlink(missing_ok=True)  # only ever a second name for [built]
    os.link(built, target)
    d.update(sizeBytes=target.stat().st_size, sha256=sha256(target), url=RELEASE.format(tag=tag, name=built.name))
    path.write_text(json.dumps(d, indent=1) + "\n", encoding="utf-8")


def locked(ticket, cmd):
    return ["vault", "lock", "gpu", ticket, "--"] + cmd


def build_vectors(job, zim, a):
    pin, pid = job["pin"], job["id"]
    work = a.out / "vectors" / zim.stem  # one per file: build.py's cache doesn't know which snapshot it holds
    work.mkdir(parents=True, exist_ok=True)
    catalog = work / "catalog.json"
    catalog.write_text(json.dumps({"packs": [pin], "books": []}) + "\n", encoding="utf-8")
    sets = "set-es.json" if pid.startswith("wikipedia_es_") else "set.json"
    run(locked(a.ticket, [str(VECTORS_PY), "tools/vectors/build.py", str(zim.parent), str(a.out / "no-books"), str(work),
                          "--only", pid, "--set", f"tools/vectors/{sets}", "--catalog", str(catalog)]))
    name = f"{zim.stem}.gvec"
    built = work / "v2" / name
    built.parent.mkdir(exist_ok=True)
    run([str(VECTORS_PY), "-I", "tools/vectors/ivf.py", "convert", str(work / "out" / name), str(built)])
    run([str(VECTORS_PY), "-I", "tools/vectors/ivf.py", "check", str(built)])
    publish_fields(job, built, a.out, a.tag_date)


def filter_items(source, out, zims):
    """The items whose article is in one of [zims]: the whole file doesn't need to sit in memory. Runs in granger-pack."""
    from libzim.reader import Archive
    wanted = set()
    for z in zims:
        archive = Archive(pathlib.Path(z))
        wanted.update(archive._get_entry_by_id(i).path for i in range(archive.entry_count))
    kept = 0
    with open(source, encoding="utf-8") as f, open(out, "w", encoding="utf-8") as g:
        for line in f:
            if json.loads(line)["t"] in wanted:
                g.write(line)
                kept += 1
    print(f"{kept:,} items for {len(zims)} file(s)", flush=True)


def build_timeindex(job, zim, a):
    site = job["id"].split("_")[1] + "wiki"
    out = a.out / "timeindex"
    out.mkdir(parents=True, exist_ok=True)
    items = out / f"items-{zim.stem}.jsonl"
    run([str(PACK_PY), "-I", str(HERE / "monthly.py"), "--filter-items", ITEMS.format(site=site), str(items), str(zim)])
    releases = str(pathlib.Path(job["descriptor"]).parent)
    run([str(PACK_PY), "-I", "tools/timeindex/build.py", str(items), str(CLASSES), "tools/timeindex/lanes.json", str(out),
         str(zim), "--releases", releases])
    built = out / f"{zim.stem}.gtime"
    run([str(PACK_PY), "-I", "tools/timeindex/check.py", str(built)])
    publish_fields(job, built, a.out, a.tag_date)


def build_gqid(job, zim, a):
    out = a.out / "gqid"
    out.mkdir(parents=True, exist_ok=True)
    kind = json.loads((ROOT / "tools/sidecar/kinds.json").read_text(encoding="utf-8"))["gqid"]
    fill = {"{site}": job["id"].split("_")[1] + "wiki", "{out}": f"'{out}'", "{zim}": f"'{zim}'", "{stem}": zim.stem}
    for step in ("build", "check"):
        cmd = kind[step]
        if step == "check":
            cmd = cmd.replace("{out}/{stem}", f"'{out}'/{zim.stem}")
        for key, value in fill.items():
            cmd = cmd.replace(key, value)
        run(cmd, shell=True)
    publish_fields(job, out / f"{zim.stem}.gqid", a.out, a.tag_date)


BUILDERS = {"vectors": build_vectors, "timeindex": build_timeindex, "gqid": build_gqid}


def left_out(report):
    """{section: its lines} for the candidate report's "... left out:" sections."""
    out, section = {}, None
    for line in report.splitlines():
        if line.endswith("left out:"):
            section = line[:-1]
            out[section] = []
        elif not line.strip():
            section = None
        elif section and line.strip() != "none":
            out[section].append(line.strip())
    return out


def lost(published, candidate):
    """(pack id, what) for each search file a published pack had and the candidate's doesn't."""
    def has(p):
        return ({k for k in ("vectors", "timeIndex") if p.get(k)}
                | {f"{s['kind']} sidecar" for s in p.get("sidecars") or []})

    new = {p["id"]: p for p in candidate["packs"]}
    return [(p["id"], what) for p in published["packs"] if p["id"] in new
            for what in sorted(has(p) - has(new[p["id"]]))]


def problems(report, findings, published, candidate):
    """Why the candidate isn't good yet: vectors left out, a published pack that lost a search file, or a Wikipedia pack
    held for something this batch builds. A "Time indexes left out" or "Sidecars left out" line alone isn't one: each
    also names an old copy of a descriptor that no published file uses any more."""
    sections = left_out(report)
    out = [f"{section}: {line}" for section, lines in sections.items() if section == "Search vectors left out"
           for line in lines]
    if "Search vectors left out" not in sections:
        out.append("the report has no 'Search vectors left out' section")
    out += [f"{pid} lost its {what}" for pid, what in lost(published, candidate)]
    kinds = ("snapshot-held-vectors", "snapshot-held-timeindex", "snapshot-held-sidecar", "derived-dropped",
             "snapshot-forced", "build-failed")
    out += [f"{f['kind']}: {f['summary']}" for f in findings
            if f["kind"] in kinds and (not f["ids"] or any(i.startswith("wikipedia_") for i in f["ids"]))]
    return out


def uploads(published, out, root=ROOT):
    """(release tag, file) of each rebuilt file the published catalog doesn't name yet."""
    known = json.dumps(published)
    for _, _, d in descriptors(root):
        url = d.get("url")
        if url and url not in known:
            tag = url.rsplit("/", 2)[1]
            file = pathlib.Path(out) / "release" / tag / d["fileName"]
            if file.exists():
                yield tag, file


def upload_command(tag, files):
    """The command Neal runs to upload [files] as release [tag], from any folder."""
    quoted = " ".join(f"'{f}'" for f in files)
    return f"gh release create {tag} -R {REPO} --title {tag} --notes 'Rebuilt for newer Kiwix files.' {quoted}"


def candidate(a, published):
    check = a.run / "check"
    run([str(CATALOG_PY), "tools/upkeep/upkeep.py", "check", "--out", str(check)])
    report = (check / "candidate-report.txt").read_text(encoding="utf-8")
    findings = json.loads((check / "findings.json").read_text(encoding="utf-8"))["findings"]
    if (HERE / "compare.py").exists():
        with open(check / "compare.md", "w", encoding="utf-8") as f:
            subprocess.run([str(CATALOG_PY), str(HERE / "compare.py"), str(ROOT / "catalog/catalog.json"),
                            str(check / "candidate.json"), "--report", str(check / "candidate-report.txt")],
                           check=True, stdout=f)
    new = json.loads((check / "candidate.json").read_text(encoding="utf-8"))
    wrong = problems(report, findings, published, new)
    for section in ("Time indexes left out", "Sidecars left out"):
        for line in left_out(report).get(section, []):
            print(f"note, {section}: {line}")
    files = sorted(set(uploads(published, a.out)))
    lines = ["# Upload these, then run `upkeep.py check` again and sign", ""]
    for tag in sorted({t for t, _ in files}):
        lines += ["```sh", upload_command(tag, [f for t, f in files if t == tag]), "```", ""]
    (a.run / "uploads.md").write_text("\n".join(lines), encoding="utf-8")
    print(f"candidate: {check}/candidate.json\nupload commands: {a.run}/uploads.md")
    if wrong:
        print("NOT READY:\n  " + "\n  ".join(wrong))
        return 1
    print("Ready: no search file left out or lost, no Wikipedia pack held for a rebuild.")
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    today = datetime.date.today().isoformat()
    ap.add_argument("--plan", action="store_true", help="say what would be built and stop")
    ap.add_argument("--ticket", default="GRA-006", help="the ticket the GPU lock is taken under")
    ap.add_argument("--sources", type=pathlib.Path, default=DRIVE / "vectors-work/sources")
    ap.add_argument("--out", type=pathlib.Path, default=DRIVE / "vectors-work/monthly", help="builds and files to upload")
    ap.add_argument("--run", type=pathlib.Path, default=HOME / "granger-upkeep" / f"{today}-monthly", help="reports")
    ap.add_argument("--tag-date", default=today, help="the date in the new release tags")
    ap.add_argument("--filter-items", nargs=3, help=argparse.SUPPRESS)
    a = ap.parse_args(argv)
    if a.filter_items:
        filter_items(a.filter_items[0], a.filter_items[1], a.filter_items[2:])
        return 0
    a.sources, a.out, a.run = a.sources.resolve(), a.out.resolve(), a.run.resolve()
    published = json.loads((ROOT / "catalog/catalog.json").read_text(encoding="utf-8"))
    found = list(descriptors())
    jobs = jobs_of(found, newest_pins(published, {d["id"] for _, _, d in found}), published)
    size, hours = estimate(jobs, published, a.sources)
    free = shutil.disk_usage(a.sources).free
    for j in jobs:
        print(f"rebuild {j['kind']:9} {j['id']} {j['pin']['snapshotDate']}")
    print(f"{len(jobs)} job(s); download {size / 1e9:.1f} GB, about {hours:.1f} GPU hours, {free / 1e9:.0f} GB free",
          flush=True)
    if a.plan:
        return 0
    if hours > MAX_GPU_HOURS or free < 3 * size:
        raise SystemExit(f"over the limit ({MAX_GPU_HOURS} GPU hours, or three times the download free): ask Neal first")
    if any(j["kind"] == "vectors" for j in jobs) and not (ROOT / "tools/chunker/build/install").exists():
        raise SystemExit("build the chunker first: vault lock heavy-build TICKET -- ./gradlew :tools:chunker:installDist")
    a.run.mkdir(parents=True, exist_ok=True)
    zims = {j["id"]: download(j["pin"], a.sources) for j in jobs}
    # The quick ones first, so a broken input shows before hours of GPU work.
    for j in sorted(jobs, key=lambda j: ("gqid", "timeindex", "vectors").index(j["kind"])):
        BUILDERS[j["kind"]](j, zims[j["id"]], a)
    return candidate(a, published)


if __name__ == "__main__":
    sys.exit(main())
