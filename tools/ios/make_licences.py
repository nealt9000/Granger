"""Writes both apps' open-source licences data from tools/ios/licences/ (Plan I7 call 8, GRA-206).

    python3 -I tools/ios/make_licences.py            # write the two files below
    python3 -I tools/ios/make_licences.py --check    # exit 1 if a library isn't listed or the file is out of date

Out: ios/Granger/Resources/Licences.json and app/src/main/assets/licences.json, each with the entries 'on' that app.

licences/licences.json lists every library and asset the apps bundle; licences/texts/ holds each licence text once.
--check fails when an Xcode package (the project's Package.resolved, so Readium's own packages count too) or a vendor
script (tools/ios/fetch-*.sh, build-*.sh: what lands in ios/Vendor) has no entry, when an entry names a package or
script that's gone, when a text is missing, when an Android dependency in gradle/libs.versions.toml has no entry, or
when an output file isn't what this would write. GrangerTests runs
--check before every test build (project.yml), as it runs make_text_ids.py --check.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "tools/ios/licences"
OUTS = {"ios": ROOT / "ios/Granger/Resources/Licences.json", "android": ROOT / "app/src/main/assets/licences.json"}
TOML = ROOT / "gradle/libs.versions.toml"
RESOLVED = ROOT / "ios/Granger/Granger.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"


def entry(lib, platform):
    """The fields [platform]'s screen shows of one library."""
    out = {k: lib[k] for k in ("name", "version", "licence", "url", "note", "texts") if k in lib}
    if platform == "android":
        # The listed version and note are the iPhone build's when the entry is on both.
        if "ios" in lib.get("on", ["ios"]):
            for field, own in (("version", "androidVersion"), ("note", "androidNote")):
                if own in lib:
                    out[field] = lib[own]
                elif field == "version" and lib["from"] == "vendor:fetch-corekiwix.sh":
                    out.pop(field, None)
    return out


def build():
    listed = json.loads((SRC / "licences.json").read_text())["libraries"]
    problems = []
    texts = {}
    for k in sorted({k for lib in listed for k in lib["texts"]}):
        f = SRC / "texts" / f"{k}.txt"
        if f.is_file():
            texts[k] = f.read_text().strip() + "\n"
        else:
            problems.append(f"licence text {f.relative_to(ROOT)} is missing")
    data = {}
    for platform in OUTS:
        libraries = [entry(lib, platform) for lib in listed if platform in lib.get("on", ["ios"])]
        used = {k for lib in libraries for k in lib["texts"]}
        body = {"libraries": libraries, "texts": {k: v for k, v in texts.items() if k in used}}
        data[platform] = json.dumps(body, ensure_ascii=False, indent=1, sort_keys=True) + "\n"
    return listed, data, problems


def android(listed):
    """Every Android dependency the version catalog names has an entry, or is listed as not shipped."""
    shipped = tuple(p for lib in listed if "android" in lib.get("on", []) for p in lib.get("maven", []))
    skipped = tuple(json.loads((SRC / "licences.json").read_text())["androidNotShipped"])
    # Read by hand: the test build runs this with Xcode's Python 3.9, which has no tomllib.
    modules = re.findall(r'module = "([^"]+)"', TOML.read_text())
    return [f"Android dependency '{m}' has no entry in tools/ios/licences/licences.json"
            for m in modules if not m.startswith(shipped + skipped)]


def sources(listed):
    """What --check compares the list with: the Xcode packages and the vendor scripts, against the entries' 'from'."""
    problems = []
    pins = {p["identity"] for p in json.loads(RESOLVED.read_text())["pins"]}
    scripts = {p.name for p in (ROOT / "tools/ios").glob("*.sh") if p.name.startswith(("fetch-", "build-"))}
    froms = {lib["from"] for lib in listed}
    for pin in sorted(pins - {f.removeprefix("package:") for f in froms if f.startswith("package:")}):
        problems.append(f"Xcode package '{pin}' has no entry in tools/ios/licences/licences.json")
    for script in sorted(scripts - {f.removeprefix("vendor:") for f in froms if f.startswith("vendor:")}):
        problems.append(f"vendor script tools/ios/{script} brings a library with no entry in tools/ios/licences/licences.json")
    for f in sorted(froms):
        kind, _, name = f.partition(":")
        if kind == "package" and name not in pins:
            problems.append(f"licences.json lists package '{name}', which the project no longer has")
        elif kind == "vendor" and name not in scripts:
            problems.append(f"licences.json lists tools/ios/{name}, which is gone")
        elif kind not in ("package", "vendor", "app", "kotlin", "asset", "voices", "maven"):
            problems.append(f"licences.json: unknown 'from' {f!r}")
    return problems


def main():
    check = "--check" in sys.argv
    listed, data, problems = build()
    problems += sources(listed) + android(listed)
    if check:
        for platform, out in OUTS.items():
            if not out.is_file() or out.read_text() != data[platform]:
                problems.append(f"{out.relative_to(ROOT)} is out of date: run python3 tools/ios/make_licences.py")
        for p in problems:
            print(f"error: {p}")
        sys.exit(1 if problems else 0)
    if problems:
        sys.exit("\n".join(problems))
    for platform, out in OUTS.items():
        out.write_text(data[platform])
        count = sum(platform in lib.get("on", ["ios"]) for lib in listed)
        print(f"{out.relative_to(ROOT)}: {count} libraries")

if __name__ == "__main__":
    main()
