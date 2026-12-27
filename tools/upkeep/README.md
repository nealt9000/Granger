# Upkeep

The upkeep loop keeps Granger's catalog current with as little of Neal's time as possible
(design: `docs/superpowers/specs/2026-11-09-upkeep-loop.md`). Step 1 is `upkeep.py check`, which changes nothing:

```sh
~/.venvs/granger-catalog/bin/python tools/upkeep/upkeep.py check          # ~15 min: a catalog build + every link
```

## On GitHub

It runs every Monday on GitHub (`.github/workflows/upkeep.yml`), against the catalog on main:
- The issue **Upkeep** (label `upkeep`) is rewritten with the report. If a run breaks, a line on top says so and the last
  good report stays.
- The run's files (the ones below, plus `proposal.json`) are kept with it for 60 days. The run's summary page shows the
  report and the candidate-against-published comparison.
- Packs that are ready are tried out: the candidate is put in place, its packs are read, and the catalog tools' tests run.
  With the pull request turned on, the first run of a month that passes puts it on the branch `upkeep/<year-month>` as a
  **draft**, unsigned, with the comparison and the signing commands in its text. That is the apply-candidate playbook up
  to its step 4; Neal signs and merges (step 5). The signing key stays on his Mac and never goes to GitHub.

To run it now: `gh workflow run upkeep.yml`. Two things are off until Neal sets them up in the repository's settings:
- **Heartbeat.** GitHub stops a scheduled workflow after 60 days without activity in the repository, and says nothing
  on the issue. So each run that worked pings an outside monitor, which emails when a week is missed. Make a check there
  with a period of 7 days and 1 day of grace, and save its ping address as the Actions secret `UPKEEP_HEARTBEAT_URL`.
- **Monthly pull request.** Settings > Actions > General > "Allow GitHub Actions to create and approve pull requests",
  then the Actions variable `UPKEEP_PROPOSE_PRS` = `true`.

This replaces the Mac's launchd agent, dead since 2026-11-20. To remove it from a Mac that still has it:
`launchctl bootout gui/$(id -u)/org.opengranger.upkeep; rm ~/Library/LaunchAgents/org.opengranger.upkeep.plist`.

## What a run writes

`upkeep.py check` writes `~/granger-upkeep/<date>/` (or `--out`):
- `report.md`: what to read.
- `findings.json`: the same findings, for an agent.
- `candidate.json`: the candidate catalog. It is unsigned and keeps the published pins of packs that aren't ready to move.
- `compare.md`: the candidate beside the published catalog (bookSets, presets, titles, sizes, search vectors left out).
  For any other two catalogs: `compare.py published.json candidate.json --report kiwix-report.txt`.

## Rules for an agent running the loop

1. Read `findings.json`. Work on **one finding at a time**, following its kind's playbook below and nothing else.
2. Never sign, upload a release, push, use the Mac GPU, touch a phone, or reply to a tester. Those are Neal's. When a
   playbook reaches one of them, stop and write what is ready and what Neal needs to do.
3. Every change goes on a new branch (`tools/dev/new-worktree.sh upkeep-<date> upkeep-<date>`), never on main.
4. A playbook is done only when its check passes. If the check fails, stop and report the output; don't improvise a fix.
5. Finish with a short summary: what you did, what each check said, and what is left for Neal.

## Finding kinds

| Kind | Group | Playbook |
|---|---|---|
| `snapshot-ready` | ready | apply-candidate |
| `pack-added` | ready | apply-candidate |
| `copy-changed` | review | review-copy |
| `snapshot-held-mirror` | waiting | none (a later run takes it once every mirror has the file) |
| `snapshot-held-vectors` | needs Neal | rebuild-vectors |
| `snapshot-held-timeindex` | needs Neal | rebuild-timeindex |
| `snapshot-held-sidecar` | needs Neal | rebuild-sidecar |
| `snapshot-held-format` | needs Neal | new-format |
| `snapshot-forced` | needs Neal | rebuild-vectors / rebuild-timeindex (the old file is gone, so the pack moved anyway) |
| `derived-dropped` | needs Neal | rebuild-vectors / rebuild-timeindex / rebuild-sidecar |
| `pack-withdrawn` | review | replace-or-drop (Kiwix took it off its catalog; it stays listed while its file answers) |
| `pack-removed` | needs Neal | replace-or-drop |
| `dead-link` | needs Neal | replace-or-drop |
| `candidate-dead-link` | needs Neal | replace-or-drop |
| `budget-over` | needs Neal | budget-call |
| `repo-change` | review | review-repo-change |
| `build-failed` | needs Neal | fix-build |
| `bookpack-drift` | needs Neal | bookpack-drift |
| `bookpack-candidate` | needs Neal | bookpack-candidate |
| `deadline` | needs Neal | deadline |
| `vendor-behind` | review | bump-vendor |
| `vendor-unchecked` | review | bump-vendor |

## Playbooks

### apply-candidate

For all `snapshot-ready` and `pack-added` findings together, and only when the report has no `build-failed`,
`budget-over` or `candidate-dead-link` findings.
1. On a new branch, copy `candidate.json` over `catalog/catalog.json`, and copy `candidate-report.txt` over
   `catalog/kiwix-report.txt`.
2. Record which tool made each new file (the next check's format gate reads it):
   `git show HEAD:catalog/catalog.json > /tmp/published.json`, then `~/.venvs/granger-catalog/bin/python
   tools/catalog-gen/zim_probe.py probe --catalog catalog/catalog.json --published /tmp/published.json --out
   tools/catalog-gen/pack_contents.json --cache /tmp/refresh.probe.jsonl`. It ends with "0 failed"; run it again if not.
3. Check: `~/.venvs/granger-catalog/bin/python tools/catalog-gen/catalog_gen.py check-links $PWD/catalog/catalog.json`
   ends with "all N links answer", and `cd tools/catalog-gen && ~/.venvs/granger-catalog/bin/python -m pytest -q`
   passes. (`:core:catalog` tests read the signature, so they run after Neal signs.)
4. Commit with the message `Catalog: Kiwix refresh <date> (unsigned)`, listing the moved and added packs from the
   report.
5. Stop: a **draft** PR at most. Phones read the catalog from main, so it must be signed before it's merged. Neal runs
   `check-links` again (`sign` refuses a file it hasn't checked on that machine) and signs on the branch, then `./gradlew :core:catalog:testDebugUnitTest :core:catalog-api:jvmTest` (the second pins the published
   catalog's pack counts: a pack added or removed changes them, so update its numbers in the same commit), push and merge.

### review-copy

Kiwix changed a pack's title or description. Copy the old and new text into the summary. If the new text reads worse
(wrong language, lower case, machine-sounding), propose a `kiwix.copy` entry in `tools/catalog-gen/curated.json`,
keyed by the pack's ZIM name, that restores the old text. Neal decides; apply the entry only when he says to.

### rebuild-vectors

Needs Neal's yes, because it uses the Mac GPU. With his yes: download the new ZIM into
`~/Developer/Granger/vectors-work/sources` (its URL is in `candidate.json`), then run `tools/vectors/build.py` with
`--only <pack id>` and `--catalog <candidate.json>` (BUILD.md in `tools/vectors`; Wikivoyage/Wikipedia `_es` packs
take `--set tools/vectors/set-es.json`). Then convert the new files to the clustered format the app reads:
`~/.venvs/granger-vectors/bin/python -I tools/vectors/ivf.py convert-dir WORK/out WORK/v2` and `ivf.py check` each, and
set each descriptor's `sizeBytes`, `sha256` and `url` (release `vectors-<date>`) from the converted file. The check is a
descriptor in `tools/vectors/releases/` whose `sourceSha256` equals the candidate's `sha256` and whose `sha256` is the
converted file's. Neal uploads the converted `.gvec` files; the next `check` then moves the pack.

### rebuild-timeindex

Run `tools/timeindex/build.py` for the new ZIM (its docstring has the arguments; it uses `~/.venvs/granger-pack`). The
check is a descriptor in `tools/timeindex/releases/` whose `sourceSha256` equals the candidate's `sha256`. Neal
uploads it.

### rebuild-sidecar

A pack's new snapshot waits for a sidecar (the finding names the kind: `gqid`, `glink`…), or a pack lost one. Every
kind is listed in `tools/sidecar/kinds.json` with its inputs, its build command and its check command; nothing GPU-bound
so far (`"gpu": false`). Download the new ZIM into `~/Developer/Granger/vectors-work/sources` (its URL is in
`candidate.json`), run the kind's `build` with `{zim}` set to it and `{out}` to a scratch folder, then its `check`. The
playbook is done when the check exits 0 and `tools/sidecar/releases/` has a descriptor whose `sourceSha256` equals the
candidate's `sha256`. A failing check is reported as it is (rule 4). Neal uploads the file; the next `check` moves the
pack.

**For `gbooks`** (Plan KB2, a book pack's manifest): don't download the ZIM. The builder reads it by range requests:
1. Run the kind's `build` with `{zim}` set to the hold's new URL (`toUrl` in candidate-report.txt's hold line, or
   `candidate.json`), adding `--source-sha256 <toSha256>`.
2. Run its `check`. Exit 2 is drift: stop and report it as `bookpack-drift`.
3. Write the descriptor:
   `~/.venvs/granger-catalog/bin/python tools/sidecar/meta.py release {out}/{stem}.gbooks --id <pack id> --url
   https://github.com/nealt9000/Granger/releases/download/bookpacks-<date>/{stem}.gbooks`.
4. Neal makes the `bookpacks-<date>` release and uploads the file.

### bookpack-drift

A book pack's new snapshot was rebuilt in memory, and its manifest drifted from the published one: books lost (their
readers' places would be orphaned), the count moved by more than 10%, more titles fell back to file names, or the
builder failed (the site changed its pages). The pack stays held at its published snapshot, which is safe.
1. Copy the finding into the summary.
2. Run `tools/bookpacks/build.py <pack> <toUrl> --out /tmp/<pack>.json --catalog catalog/catalog.json --sample 30`,
   and add its stats and sample.
3. Stop. Neal decides whether to fix the pack's settings in `tools/bookpacks/book_packs.json`, accept the change, or
   keep holding.

### bookpack-candidate

A new pack, or a new snapshot, looks like a bundle of books by its file counts (Plan KB2's audit rule) and isn't in
`tools/bookpacks/book_packs.json`.
1. Run `tools/bookpacks/build.py` with a trial row (`"extractor": "zimit-index"`, or `"kolibri"` for a Kolibri pack)
   in a copy of the config, with `--out /tmp/<pack>.json --sample 30`. Add the stats and the sample to the summary.
2. Stop. Neal says yes (add the row: shelf, noun, provider, overrides) or no (add the pack to `notBooks` with a
   reason, so it isn't raised again).

### new-format

Kiwix made the new file with another tool, or another major version of it, than any the app was tried with
(candidate-report.txt names both). The pack stays at its published snapshot, which is safe until Kiwix deletes that file.
1. Put the report's lines and the packs' ids in the summary, grouped by the new tool.
2. Stop. The app has to open such a file first: its pages, its search, and for a book pack its list of books. Then the
   format goes into `kiwix.acceptedFormats` in `curated.json` (`{"<old tool>": ["<new tool> <major>"]}`), and the next
   run moves the packs. App versions already on phones must read it too, or the packs must wait for an update.

### replace-or-drop

A link is dead or a pack has left Kiwix. List the pack, which presets and readiness lists name it
(`grep -n <id> tools/catalog-gen/curated.json tools/catalog-gen/pack_sets.json`), and any newer pack of the same
family in Kiwix. Propose a replacement or a removal. Neal decides. To let a withdrawn pack go, add its id to
`kiwix.dropped` in `curated.json` and take its curated row out, if it has one.

### budget-call

A readiness tier is over its budget (`TIER_BUDGETS` in `catalog_gen.py`). Report the tier's size and the packs that grew
since the published catalog. Neal either accepts it (raise `TIER_BUDGETS`, with his words and the date in the comment)
or trims the tier in `curated.json`.

### review-repo-change

Parts of the catalog other than the packs differ from the published catalog, so something in the repo changed after
the last signing (books, presets, models, readiness). List the changed keys and the commits since the last
`Catalog:` commit (`git log --oneline -- catalog tools/catalog-gen tools/pack-builder/releases tools/vectors/releases`).
It is usually intended. Say so in the summary rather than undoing anything.

### fix-build

The candidate build stopped with a message (an unknown preset item, an unsafe id, a family missing a license). Quote
the message and the curated row it names. Don't edit anything until Neal agrees on the fix.

### deadline

A date in `docs/deadlines.json` is 90 days away or less, or has passed. It is raised every week until its entry changes.
1. Copy the finding into the summary with the entry's `source`. If it is `estimated`, look up the real date there first.
2. Stop. Neal does what the entry says, or asks for it.
3. When it's done, change the entry in a pull request: the next date if it comes back (a renewal, the yearly target
   API), or take the entry out. The file is public: dates and descriptions only, nothing about keys or accounts.

### bump-vendor

`tools/vendor.json` pins the libraries Dependabot can't see; the `tools/ios/fetch-*.sh` scripts read it. Upstream has a
newer release than a pin (`vendor-behind`), or could not be asked (`vendor-unchecked`: check the entry's `upstream`
address). Being behind is not an instruction to update.
1. Put the pin, the new version and the release notes' address in the summary.
2. Stop. Neal says whether to take it. A major version is a piece of work of its own.
3. To take it: change `version` and `sha256` in `tools/vendor.json` (`shasum -a 256` of the file the script downloads),
   and the version in `tools/ios/licences/licences.json`, then run `python3 tools/ios/make_licences.py`.
   - **sherpa-onnx**: both entries together, with `sherpaOnnx` in `gradle/libs.versions.toml` and the vendored AAR
     (`core/speech/NOTICE.md`).
   - **LiteRT-LM**: with `litertlm` in `gradle/libs.versions.toml`, or the two phones make different query vectors.
   - **CoreKiwix**: keep it on the libkiwix line Android's `java-libkiwix` uses.
4. Check: `cd tools/upkeep && ~/.venvs/granger-verify/bin/python -m pytest -q`, then run the changed fetch script.
