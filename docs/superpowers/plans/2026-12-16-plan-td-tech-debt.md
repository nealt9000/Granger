# Plan TD: tech debt and upkeep (review of 2026-12-16)

Status: **approved 2026-12-16, Phase 0 in progress** (PRs #5 and #6). Reviewed at origin/main `a84b9da8`.

Goals (Neal, 2026-12-16): the lowest possible friction for continued development without losing quality or stability; an
app that smaller coding models can maintain; automated upkeep, for anything that ages or depends on a third party, that
doesn't need upkeep itself.

## What was measured

| Area | Result |
|---|---|
| JVM tests | 4,120, 0 failures, 143 skipped; 2 min 43 s on the Mac with `--rerun-tasks` |
| Android lint | Fails: 39 errors, 304 warnings. Never wired into anything. The 16 NewApi errors are all in debug-only code |
| CI | None. No workflows; branch protection requires a PR but no checks; Dependabot alerts off |
| Weekly upkeep agent | Dead since the move to the X10 drive (2026-11-20). Exit 127 ("can't open input file"), 4 runs lost, no notification |
| Catalog build | Broken. `wikipedia_en_100` left Kiwix's catalog (a `wikipedia_en_100_full_2026-11` file is there now); one missing pack stops the whole build |
| Published catalog links | All 4,376 answer today |
| Python tool tests | `tools/eval`: none can load; `tools/vectors`: 2 fail (both name `core/research/src/main`, moved to `commonMain` 2026-11-20). `tools/bookpacks`: 6 fail, 18 errors (test ZIMs are git-ignored and exist only in old worktrees; `libzim` is missing from its venv) |
| Python/Kotlin format check | `tools/vectors/tests/test_gvec.py` writes `tiny.gvec` to the old `src/test` folder; Kotlin reads `src/jvmTest`. The files are still identical, but a format change would no longer be caught |
| Dependencies | 19 of 40 versions behind, plus Gradle (9.8.1 → 9.9.4) and libarchive (3.8.1 → 3.8.11). Majors or pairs to take with care: Kotlin 2.5 + SKIE + KSP, AGP 9.5, junrar 8 |
| Code | 133k lines of Kotlin/Swift, 78k of tests. 34 non-test Kotlin files over 500 lines |
| Hot spots | `GrangerNavHost.kt` (128 KB, 214 commits), `GrangerApp.kt` (111 KB, 161 commits), `IosLibrary.kt` (134 KB, a hand-kept mirror of the Android wiring) |
| Agent guidance | No AGENTS.md or CLAUDE.md. 302 doc files, 572k words. Working knowledge sits in 79 private memory files on one Mac. README says JDK 21; the scripts and MAC-SETUP say 17 |
| Worktrees | 27, 67 GB. Only `o0` has a commit whose change isn't in main |
| Backup | The X10 drive is excluded from Time Machine |

## Rules for the work

- One task, one branch, one PR; Neal merges. No behaviour change in a refactor PR.
- Each task has a check that a script can run. No check, not done.
- Nothing here blocks a release or a tester fix.

## Phase 0: stop the silent failures

1. **Missing pack = held, not fatal.** `catalog_gen.build --previous` keeps the published row of a pack Kiwix no longer
   lists and reports `pack-missing`. Check: a test with a curated pack absent from the feed; `upkeep.py check` completes.
2. **Wikipedia 100's new file.** Map it to the `_full` file only after confirming it's the same set. Keep the pack id
   `wikipedia_en_100`, since bookmarks and installed packs are keyed by it. Check: upkeep check; install over the old pack.
3. **Repair the tool tests.** New paths in `language.py`, `rewrite.py`, `test_gvec.py`; commit the small bookpacks test
   ZIMs (or build them in the test); `libzim` in the catalog requirements. Check: every `tools/*` suite passes in a fresh clone.
4. **Back up what can't be rebuilt** from the X10 drive. List first: local git branches, phone backups, shipped voice
   checkpoints, graded eval data. Leave out downloads and caches.
5. **Catalog refresh** once 1–3 are in: a month of Kiwix snapshots. Neal signs.

### Phase 0 findings (2026-12-16)

- **"Links answer" is not "safe to take".** Kiwix rebuilt all its Gutenberg packs with `papers2zim`, without the
  `full_by_title.js` the app reads their books from; the check called 37 of them ready. The build now holds a pack whose tool
  or major version is new (`snapshot-held-format`).
- **A rebuild dropped things stamped on the published catalog by hand**: the reading-editions set had no source in
  `curated.json`. The build carries such sets over now.
- **The same for book lists:** 22 packs (13 LibreTexts among them) would have lost theirs and 5 gone back to older ones,
  because `attach.py` left no descriptor. It writes them now, the 27 are in the repo, and a test fails if one is missing.
- **Wikipedia 100:** the new file has the same 100 articles. It waits for its `gqid` sidecar like the other Wikipedia packs.

6. **The app learns `papers2zim`** (new, app work on both phones): read the new packs' list (`books.json`, shape to be checked)
   beside the old one, then accept the format. Until then the Gutenberg packs stay on their old files, and Kiwix has already
   dropped C, D and E from its catalog (merged into one C–F pack); once it deletes an old file, that download stops working.
   App versions already on phones can't read the new packs, so release the app first, then move the catalog.
7. **Rebuild the search data** for the waiting packs (iFixit, Wikivoyage en/es, based.cooking, the philosophy encyclopedia;
   gqid for Wikipedia 100, astronomy, Top 1M; gbooks for Milne). The vectors need the Mac GPU: ask Neal.

## Phase 1: one command and a gate

1. **`tools/dev/verify.sh`**: `fast` (changed modules' tests, changed tools' tests) and `full` (all JVM tests, lint, all
   Python tests, generated-file `--check`s). Sets JAVA_HOME itself. Last line is PASS or FAIL plus the failing command.
2. **GitHub Actions on every PR**: Linux runs `verify.sh full` and a release (R8) build without signing; macOS builds the
   core from the PR's Kotlin and then the iPhone app with its unit tests. Both become required checks once stable for a week.
   Free on public repos; runner times are to be measured.
3. **Lint as a ratchet**: a baseline for today's findings, new ones fail. First handle `onRenderProcessGone` in
   `ZimWebViewClient` and `OnlineDefineDialog` (today a dead web renderer closes the app).
4. **StrictMode in debug builds** for disk and network on the main thread, the cause of the Pixel 7 freeze.
5. **Look at the 143 skipped tests**: list each reason; delete or revive any without one.

## Phase 2: upkeep that looks after itself

Design: it runs on GitHub, not on the Mac; it fails soft (holds the last good state); silence raises an alarm; and it
only proposes PRs, so the worst a broken run can do is nothing.

1. **Catalog check moves to a weekly workflow.** One GitHub issue, "Upkeep", is rewritten each run. `snapshot-ready` packs
   become one PR a month. The launchd agent is removed.
2. **Signing stays on Neal's Mac**, as one script that checks links, signs, verifies and pushes to the PR. A key on GitHub
   would mean that whoever controls the repo could also sign. Kiwix appears to keep about two snapshots per pack, so
   monthly leaves slack.
3. **Dependabot** (built into GitHub, no extra service): monthly, grouped (Kotlin + KSP + SKIE + Compose plugin; AGP +
   Gradle; AndroidX; everything else), plus the TagLib submodule and the workflows. Security alerts on.
4. **Pins Dependabot can't see** (CoreKiwix, sherpa-onnx ×2, LiteRT-LM for iOS, libarchive): one `tools/vendor.json` that
   the fetch scripts read and the weekly check compares with upstream.
5. **Deadlines file** (`docs/deadlines.json`): Play memory rule 2027-02-15, yearly target API, F-Droid and upload key
   expiry, domain renewal. The weekly run raises each 90 days ahead.
6. **Dead-man's switch.** Every run pings an outside heartbeat monitor that emails Neal if a week is missed. Needed because
   GitHub turns scheduled workflows off after 60 days without repository activity.
7. **Aging libraries get a seam, not a rewrite.** PdfBox-Android (last release January 2023) and AndroidPdfViewer (one
   maintainer, JitPack only): keep their use behind one file each, and keep a copy of the JitPack artifact.

## Phase 3: a repo a small model can work in

1. **`AGENTS.md`** (under 150 lines; `CLAUDE.md` points to it): what the app is, the module map, the verify command, hard
   rules (PR only, never wipe the phone, never hand-edit generated files), where things go. Fix README's JDK line.
2. **Playbooks** in `docs/playbooks/`, one page each, ending in a command that proves it worked: add a string (en + es +
   iPhone), add a setting, change the database, add a sidecar kind, release to Play, release to F-Droid, release the
   iPhone core, triage feedback. Source: MAC-SETUP, HANDOFF and the private memory notes.
3. **Archive the history**: finished plans and spikes to `docs/archive/`; still-open "Carried forward" items to GitHub
   issues; the roadmap shrinks to one page.
4. **Split the three hot files, moves only, one area per PR:**
   - `GrangerNavHost.kt`: one nav-graph function per area (reading, library, listen, explore, sources, settings).
   - `AppContainer` (in `GrangerApp.kt`): one class per area, the container just composes them.
   - `IosLibrary.kt`: the same areas with the same names, so a change on one phone points to its twin on the other.
5. **Size ratchet** in `verify.sh`: new files up to 600 lines; files already over may only shrink.
6. **SDK levels in one place**: a convention plugin instead of `compileSdk`/`minSdk` repeated in 16 core modules.
7. **Retire dead weight**: spikes (`tools/spike`, `tools/online-spike`, `tools/lora`, the debug voice-input probe) go,
   findable through a git tag. Worktrees: list ignored and untracked files first (two test ZIMs live only there), then
   remove with Neal's OK; `new-worktree.sh` gets a matching `remove-worktree.sh`.

**Acceptance test for phase 3:** five real past changes (a string, a setting, a bug fix, a catalog copy fix, a dependency
bump), each given to a small model in a fresh clone with no private memory. Pass: four of five are green on `verify.sh`
and accepted in review without a rewrite. Each failure fixes a playbook, not just the change.

## Left alone on purpose

- **Ask** stays off and frozen. Much of `core/research` and `core/ai` also serves Search, so it isn't dead code. Decide
  by 2027-03-31: revive it, or remove the screens.
- **No shared Android/iPhone screens** and no DI framework: a large rewrite for little less friction.
- **The roughly 3,100 "Plan X" comments**: no sweep. New comments give the reason in place instead of a plan number.

## Decisions (Neal, 2026-12-16)

1. Phase 0: go.
2. Signing stays on the Mac for now.
3. The X10 drive is backed up to the Time Machine disk. The re-downloadable Granger folders are marked "don't back up"; taking
   the drive off Time Machine's exclusion list is Neal's step, after excluding the sample libraries (they wouldn't fit).
