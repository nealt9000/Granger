# The monthly Wikipedia batch

Kiwix remakes its Wikipedia files about once a month. A pack with search vectors, a time index or a gqid file stays at
its old snapshot until those are rebuilt from the new file. Run this on the Mac Studio, from a new worktree, with the
X10 Pro mounted:

```sh
~/.venvs/granger-catalog/bin/python tools/upkeep/monthly.py --plan   # a minute: what is new, size, GPU hours
~/.venvs/granger-catalog/bin/python tools/upkeep/monthly.py          # the batch: hours; safe to start again
```

The first time in a worktree, build the chunker: `vault lock heavy-build <ticket> -- ./gradlew :tools:chunker:installDist`.

What it does: finds the Wikipedia release descriptors (`tools/{vectors,timeindex,sidecar}/releases`) whose source is no
longer Kiwix's newest file; downloads those files to `vectors-work/sources` and checks their sha256; rebuilds gqid
(`tools/sidecar/kinds.json`), time index and search vectors (under `vault lock gpu`), checking each; gives every new
descriptor its upload address; and runs `upkeep.py check` for the candidate catalog. It exits 1 when search vectors are
left out or a published pack lost a search file. If a flavour Kiwix hasn't updated loses its time index or qid file, keep
the old descriptor as `<id>.<date>.json` (`<id>.gqid.<date>.json`) with that file's `sourceSha256`; `monthly.py` never
rebuilds those. It stops before starting if the batch needs more than 24 GPU hours or the disk is short.

It doesn't upload, sign, commit or delete. Then:
1. Commit the descriptors, and apply the candidate (README's apply-candidate playbook) on a draft pull request. The
   candidate is `<run>/check/candidate.json`; `<run>` is `~/granger-upkeep/<date>-monthly` unless `--run` says otherwise.
2. Neal runs the commands in `<run>/uploads.md` (the files are under `vectors-work/monthly/release/`).
3. Check the links, sign, merge.

Old snapshots' files and embedding caches (`vectors-work/monthly/vectors/`) are kept; clearing them is Neal's call.

## Room coverage

"Keep this room" shows how much of a room each Wikipedia pack holds. When a batch moves any `.gqid` in the catalog,
run `python3 tools/rooms/coverage.py` again (its docstring has the arguments; about 4 minutes and 10 GB of memory) with
folders holding the candidate's indexes, then `catalog_gen.py rooms catalog/catalog.json` before signing. A new
subject's Q&A packs go in `tools/rooms/also.json` by hand.
