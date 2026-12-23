"""tools/vendor.json: the pins agree with what the repo builds and says it ships, and the upstream comparison."""
import json
import re

import upkeep

ROOT = upkeep.REPO_ROOT
PINS = json.loads((ROOT / "tools/vendor.json").read_text(encoding="utf-8"))
SCRIPTS = {
    "corekiwix": "fetch-corekiwix.sh",
    "sherpa-onnx-ios": "fetch-sherpa-onnx.sh",
    "litert-lm-ios": "fetch-litertlm.sh",
    "libarchive": "fetch-libarchive.sh",
}


def catalog_version(name):
    text = (ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8")
    return re.search(rf'^{name} = "([^"]+)"', text, re.M)[1]


def test_the_fetch_scripts_read_their_pins():
    for key, script in SCRIPTS.items():
        text = (ROOT / "tools/ios" / script).read_text(encoding="utf-8")
        for field, variable in (("version", "VERSION"), ("sha256", "SHA256")):
            assert f'{variable}=$(plutil -extract {key}.{field} raw -o - "$ROOT/tools/vendor.json")' in text
        assert not re.search(r'^(VERSION|SHA256)="', text, re.M), script
        assert re.fullmatch(r"[0-9a-f]{64}", PINS[key]["sha256"]), key


def test_android_takes_the_same_releases():
    sherpa = PINS["sherpa-onnx-android"]
    assert sherpa["version"] == PINS["sherpa-onnx-ios"]["version"] == catalog_version("sherpaOnnx")
    aar = f"sherpa-onnx-{sherpa['version']}-static-arm64-x86_64.aar"
    assert (ROOT / "core/speech/libs" / aar).is_file()
    assert aar in (ROOT / "core/speech/build.gradle.kts").read_text(encoding="utf-8")
    assert sherpa["sha256"] in (ROOT / "core/speech/NOTICE.md").read_text(encoding="utf-8")
    assert PINS["litert-lm-ios"]["version"] == catalog_version("litertlm")


def test_the_licences_screen_names_the_pinned_versions():
    licences = (ROOT / "tools/ios/licences/licences.json").read_text(encoding="utf-8")
    entries = json.loads(licences)
    entries = entries if isinstance(entries, list) else next(v for v in entries.values() if isinstance(v, list))
    for key, script in SCRIPTS.items():
        versions = {e.get("version") for e in entries if e.get("from") == f"vendor:{script}"}
        # CoreKiwix's "14.2.1-2" is its second build of libkiwix 14.2.1.
        assert PINS[key]["version"].split("-")[0] in versions, key


def test_only_a_newer_upstream_is_reported():
    pins = {name: {"version": "1.9.0", "upstream": {"tags": name}} for name in ("behind", "current", "older")}
    newest = {"behind": "1.10.0", "current": "1.9.0", "older": "1.8.5"}
    found = upkeep.vendor_findings(pins, latest=lambda upstream: newest[upstream["tags"]])
    assert [(f["kind"], f["ids"]) for f in found] == [("vendor-behind", ["behind"])]


def test_an_upstream_that_cannot_be_asked_is_said():
    def down(upstream):
        raise OSError("no route")

    found = upkeep.vendor_findings({"a": {"version": "1", "upstream": {"tags": "x/y"}}}, latest=down)
    assert [f["kind"] for f in found] == ["vendor-unchecked"]
