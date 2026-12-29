#!/usr/bin/env python3
"""Download the sale-phone set to this computer and write manifest.json for prep.py.

Resumable: run it again after any interruption. A file is renamed into place only once its sha256 matches.
--reuse folders are searched for files already downloaded; they are copied, never moved or changed.
Needs `cryptography` (for the catalog signature) and curl.

    python3 tools/phone-prep/fetch.py --dest ~/phone-prep-packs --reuse ~/granger-packs
"""

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import catalogset

LOCK = threading.Lock()
PIECE = 1 << 30  # bigger files come in pieces, several at once: the mirrors limit each connection
PIECE_JOBS = 8
CURL = ["curl", "-fsSL", "--retry", "5", "--retry-delay", "10", "--connect-timeout", "30",
        "--speed-limit", "10000", "--speed-time", "120"]


def say(text):
    with LOCK:
        print(f"{time.strftime('%H:%M:%S')} {text}", flush=True)


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while block := f.read(8 << 20):
            h.update(block)
    return h.hexdigest()


def index_by_size(folders, skip):
    found = {}
    for folder in folders:
        for root, dirs, names in os.walk(folder):
            dirs[:] = [d for d in dirs if os.path.realpath(os.path.join(root, d)) != os.path.realpath(skip)]
            for name in names:
                path = os.path.join(root, name)
                if not name.startswith("._") and os.path.isfile(path):
                    found.setdefault(os.path.getsize(path), []).append(path)
    return found


def fetch_piece(urls, path, start, length, first_url):
    """Bytes start..start+length of the file into `path`, resuming what's there."""
    error = "no url"
    for attempt in range(8):
        have = path.stat().st_size if path.exists() else 0
        if have == length:
            return
        if have > length:  # a mirror that ignored the range
            path.unlink()
            continue
        url = urls[(first_url + attempt) % len(urls)]
        with open(path, "ab") as out:
            done = subprocess.run([*CURL, "-r", f"{start + have}-{start + length - 1}", url],
                                  stdout=out, stderr=subprocess.PIPE, text=True)
        if done.returncode:
            error = done.stderr.strip()
            say(f"retrying {path.name}: {error}")
            time.sleep(min(60, 5 * (attempt + 1)))
    if not path.exists() or path.stat().st_size != length:
        raise RuntimeError(f"{path.name}: {error}")


def fetch_pieces(f, final):
    """Downloads a big file in pieces, joins them and renames the result into place once its sha256 matches."""
    count = (f.size + PIECE - 1) // PIECE
    pieces = [final.with_name(f"{final.name}.piece{i:03}") for i in range(count)]
    part = final.with_name(final.name + ".partial")
    if part.exists() and not pieces[0].exists() and part.stat().st_size <= PIECE:
        os.replace(part, pieces[0])  # an earlier single-connection start is the first piece
    with ThreadPoolExecutor(PIECE_JOBS) as pool:
        list(pool.map(lambda i: fetch_piece(f.urls, pieces[i], i * PIECE, min(PIECE, f.size - i * PIECE), i),
                      range(count)))
    say(f"joining {f.path}")
    h = hashlib.sha256()
    with open(part, "wb") as out:
        for piece in pieces:
            with open(piece, "rb") as src:
                while block := src.read(8 << 20):
                    h.update(block)
                    out.write(block)
    if h.hexdigest() != f.sha256:
        for path in [part, *pieces]:
            path.unlink()
        raise RuntimeError(f"{f.path}: checksum mismatch, pieces removed; run again")
    os.replace(part, final)
    for piece in pieces:
        piece.unlink()
    return "downloaded"


def fetch_one(f, dest, local):
    """Returns how the file got here: 'present', 'copied' or 'downloaded'. Raises if it couldn't."""
    final = dest / f.path
    if final.exists() and final.stat().st_size == f.size and sha256_of(final) == f.sha256:
        return "present"
    final.parent.mkdir(parents=True, exist_ok=True)
    part = final.with_name(final.name + ".partial")
    for candidate in local.get(f.size, []):
        if sha256_of(candidate) == f.sha256:
            shutil.copyfile(candidate, part)
            if sha256_of(part) == f.sha256:
                os.replace(part, final)
                return "copied"
            part.unlink()
    if f.size > PIECE:
        return fetch_pieces(f, final)
    error = "no url"
    for attempt in range(6):
        url = f.urls[attempt % len(f.urls)]
        have = part.stat().st_size if part.exists() else 0
        if have > f.size:
            part.unlink()
            have = 0
        if have < f.size:
            done = subprocess.run([*CURL, "-C", "-", "-o", str(part), url], capture_output=True, text=True)
            if done.returncode:
                error = done.stderr.strip()
                say(f"retrying {f.path}: {error}")
                time.sleep(min(60, 5 * (attempt + 1)))
                continue
        if part.stat().st_size == f.size and sha256_of(part) == f.sha256:
            os.replace(part, final)
            return "downloaded"
        error = "size or checksum mismatch"
        say(f"{error}, starting over: {f.path}")
        part.unlink()
    raise RuntimeError(f"{f.path}: {error}")


def write_manifest(dest, files, generated_at):
    data = {"catalogGeneratedAt": generated_at,
            "files": [{"item": f.item, "path": f.path, "size": f.size, "sha256": f.sha256} for f in files]}
    tmp = dest / "manifest.json.tmp"
    tmp.write_text(json.dumps(data, indent=1))
    os.replace(tmp, dest / "manifest.json")


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--dest", required=True, type=Path)
    p.add_argument("--repo", type=Path, default=Path(__file__).resolve().parents[2])
    p.add_argument("--reuse", action="append", default=[], type=Path)
    p.add_argument("--jobs", type=int, default=4)
    p.add_argument("--min-free-gb", type=float, default=100, help="stop if the drive would end up with less")
    p.add_argument("--list", action="store_true", help="print the count and size, download nothing")
    args = p.parse_args(argv)

    catalog = catalogset.load_verified_catalog(args.repo)
    files = catalogset.set_files(catalog)
    total = sum(f.size for f in files)
    say(f"catalog {catalog['generatedAt']}: {len(files)} files, {total} bytes ({total / 1e9:.2f} GB)")
    if args.list:
        return 0
    args.dest.mkdir(parents=True, exist_ok=True)
    need = sum(f.size for f in files if not (args.dest / f.path).exists())
    free = shutil.disk_usage(args.dest).free
    if free - need < args.min_free_gb * 1e9:
        say(f"not enough space: {free / 1e9:.1f} GB free, {need / 1e9:.1f} GB to add, floor {args.min_free_gb} GB")
        return 2
    say(f"{free / 1e9:.1f} GB free, {need / 1e9:.1f} GB to add")
    write_manifest(args.dest, files, catalog["generatedAt"])
    local = index_by_size([r for r in args.reuse if r.is_dir()], args.dest)

    counts, failed, done_bytes = {}, [], [0]

    def run(f):
        try:
            how = fetch_one(f, args.dest, local)
        except Exception as e:  # keep going; the run reports every failure at the end
            with LOCK:
                failed.append(f"{f.path}: {e}")
            say(f"FAILED {f.path}: {e}")
            return
        with LOCK:
            counts[how] = counts.get(how, 0) + 1
            done_bytes[0] += f.size
            n = sum(counts.values())
        if f.size > 200_000_000 or n % 100 == 0:
            say(f"{how} {f.path} ({n}/{len(files)}, {done_bytes[0] / 1e9:.1f} GB verified)")

    with ThreadPoolExecutor(args.jobs) as pool:
        list(pool.map(run, sorted(files, key=lambda f: -f.size)))
    say(f"verified {sum(counts.values())}/{len(files)} files: {counts}; failed {len(failed)}")
    for line in failed:
        say(f"FAILED {line}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
