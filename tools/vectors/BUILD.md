# Building the vector set (Plan R1)

Everything large lives outside the repo:

- **Python:** `~/.venvs/granger-vectors` (Python 3.14; libzim, numpy, sentence-transformers, torch with MPS, pillow, torchvision, pytest).
  Recreate it with `python3 -m venv ~/.venvs/granger-vectors && ~/.venvs/granger-vectors/bin/pip install libzim numpy sentence-transformers pillow torchvision pytest`.
- **Sources:** `~/Developer/Granger/vectors-work/sources/` (ZIMs and EPUBs, pulled from the phone or downloaded from the catalog).
- **Embedding caches:** `~/Developer/Granger/vectors-work/<build>/`, one WORK_DIR per build (see below).
- **Chunker:** `./gradlew :tools:chunker:installDist` (JDK 17), then `tools/chunker/build/install/chunker/bin/chunker`.
- **Tests:** `~/.venvs/granger-vectors/bin/python -m pytest tools/vectors/tests`.

`~/Developer/Granger` is a link to `/Volumes/X10 Pro/Developer/Granger` on the Mac Studio, so the drive must be mounted.
Plan R1 put the sources in a git-ignored `tools/vectors/sources/`; that folder is no longer used.

## Embedding caches

`build.py SOURCES_DIR BOOKS_DIR WORK_DIR` keeps, for each source, in `WORK_DIR/<pack id>/` or `WORK_DIR/books/<book id>/`:

- `chunks.jsonl`: the passages, as the app's chunker cut them.
- `shard-NNNN.npy`: their full 768-number vectors (float16), 20,000 passages a shard.

The finished `.gvec` files go to `WORK_DIR/out/`. A run that stops picks up at the first missing shard, and the files can be
made again at another size (`--dims`) without embedding again.

**The cache doesn't know which snapshot it came from.** If `chunks.jsonl` or a shard exists, `build.py` uses it, even when the
ZIM or EPUB is newer. Give a new snapshot, a new chunker version or a new embedder a new WORK_DIR.

| WORK_DIR under `vectors-work/` | Holds |
|---|---|
| `build/` | the first English set (Plan R1), 12 GB |
| `build-es/` | the Spanish set (Plan L4), 3.4 GB |
| `gc-2026-10-30/`, `gc2-2026-11-09/`, `gc2-es-2026-11-09/` | the Classics releases of those dates, 2 GB in all |
| `td-2026-12-19/` | the five packs the 2026-12-16 refresh held, 3.6 GB |
| `retired/` | caches for snapshots no longer in the catalog |

`v2-2026-11-12/` has no embeddings: it holds the released files converted to version 2.

The eval tools keep their own, smaller caches in the git-ignored `tools/eval/runs/<run>/` of the main checkout: `emb-*.npy`
(`rerank.py`), `chunks.npy` (`dense.py`) and `qindex-emb.npz` (`qindex.py`). `recall.py`'s is `vectors-work/r0books/f768.npy`.

All of these can be made again from the sources, but it takes the Mac's GPU for hours, so don't
delete them just to free space.

## Parity (Task 1)

`parity.py RUN --books DIR --zim PACK=FILE ...` checks every passage the phone recorded in an eval run against the Mac's
chunks of the same files. 2026-10-21, `r0-combined`: books 6,369/6,369, IEP 2,898/2,898, Wikipedia chemistry 1,871/1,871.
