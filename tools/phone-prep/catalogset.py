"""The sale-phone set: which catalog files go on a phone, and where each one lives in Granger's storage.

Paths mirror the app's own download layout (core/downloads-api: Downloads.kt `downloadSpecOf`, Sidecars.kt,
VoiceDownloads.kt), relative to /sdcard/Android/data/app.granger/files/.
"""

import json
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

PACKS = """wikipedia_en_medicine_maxi wwwnc.cdc.gov_en_all nhs.uk_en_medicines zimgit-medicine_en ifixit_en_all
diy.stackexchange.com_en_all mechanics.stackexchange.com_en_all bicycles.stackexchange.com_en_all
woodworking.stackexchange.com_en_all ready.gov_en_all zimgit-post-disaster_en zimgit-water_en
zimgit-food-preparation_en appropedia_en_all_maxi outdoors.stackexchange.com_en_all wikipedia_en_knots_maxi
gardening.stackexchange.com_en_all cooking.stackexchange.com_en_all based.cooking_en_all foss.cooking_en_all
publicdomainrecipes.com_en_all wikipedia_en_top1m_maxi maps_en_united-states-of-america
wikivoyage_en_all_maxi""".split()
MODELS = ["embeddinggemma-2-text-270m"]
VOICES = ["vits-piper-en_US-ljspeech-medium", "vits-piper-en_GB-granger_owl-medium",
          "vits-piper-en_GB-granger_nanny-medium", "vits-piper-en_GB-granger_professor-medium"]
BOOK_PRESET = "granger-classics"
SIDECAR_EXTENSIONS = ("gqid", "glink", "gbooks")


@dataclass(frozen=True)
class SetFile:
    item: str
    path: str  # relative to the app's files folder, and to the Mac's set folder
    size: int
    sha256: str
    urls: tuple


def _companions(entry):
    """The pack's or book's search vectors, time index and sidecars."""
    short = lambda f: f"{entry['id']}_{f['sha256'][:12]}"
    for key, folder, ext in (("vectors", "vectors", "gvec"), ("timeIndex", "timeindex", "gtime")):
        f = entry.get(key)
        if f:
            yield SetFile(entry["id"], f"{folder}/{short(f)}.{ext}", int(f["sizeBytes"]), f["sha256"], (f["url"],))
    for f in entry.get("sidecars") or []:
        if f["kind"] not in SIDECAR_EXTENSIONS:
            raise ValueError(f"{entry['id']}: unknown sidecar kind {f['kind']}; check Sidecars.kt")
        yield SetFile(entry["id"], f"sidecars/{short(f)}.{f['kind']}", int(f["sizeBytes"]), f["sha256"], (f["url"],))


def set_files(catalog, packs=PACKS, models=MODELS, voices=VOICES, preset=BOOK_PRESET):
    """Every file of the set, largest content first left to the caller. Raises on an id the catalog lacks."""
    by_id = {key: {x["id"]: x for x in catalog[key]} for key in ("packs", "models", "voices", "books", "presets")}

    def entry(key, ident):
        if ident not in by_id[key]:
            raise ValueError(f"{ident} is not in the catalog's {key}")
        return by_id[key][ident]

    files = []
    for ident in packs:
        e = entry("packs", ident)
        files.append(SetFile(ident, f"packs/{ident}_{e['snapshotDate']}.zim", int(e["sizeBytes"]), e["sha256"], tuple(e["urls"])))
        files.extend(_companions(e))
    for ident in entry("presets", preset)["items"]:
        e = entry("books", ident)
        files.append(SetFile(ident, f"books/granger/{ident}_{e['releaseDate']}.epub", int(e["sizeBytes"]), e["sha256"], tuple(e["urls"])))
        files.extend(_companions(e))
    for ident in models:
        e = entry("models", ident)
        files.append(SetFile(ident, f"models/{e['fileName']}", int(e["sizeBytes"]), e["sha256"], (e["url"],)))
    for ident in voices:
        e = entry("voices", ident)
        files.append(SetFile(ident, f"voices/{ident}.zip", int(e["sizeBytes"]), e["sha256"], (e["url"],)))
    paths = [f.path for f in files]
    if len(set(paths)) != len(paths):
        raise ValueError("two files of the set share a path")
    return files


def load_verified_catalog(repo_root):
    """The repo's catalog.json, only after catalog_gen.py accepts its signature."""
    repo = Path(repo_root)
    subprocess.run([sys.executable, str(repo / "tools/catalog-gen/catalog_gen.py"), "verify", "--public-key",
                    str(repo / "catalog/public-key.txt"), str(repo / "catalog/catalog.json")], check=True)
    return json.loads((repo / "catalog/catalog.json").read_text())
