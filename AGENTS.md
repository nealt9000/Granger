# AGENTS.md

Granger is an offline library app for Android (Kotlin, Compose) and iPhone (SwiftUI over a shared Kotlin core).
Do one task at a time. If a playbook fits the task, follow it step by step. If something doesn't match what a
document says, stop and say so; don't guess.

## Playbooks (docs/playbooks/)

| Task | File |
| --- | --- |
| Add a string (English, Spanish, iPhone) | [add-a-string.md](docs/playbooks/add-a-string.md) |
| Add a setting | [add-a-setting.md](docs/playbooks/add-a-setting.md) |
| Change the database | [change-the-database.md](docs/playbooks/change-the-database.md) |
| Add a sidecar kind | [add-a-sidecar-kind.md](docs/playbooks/add-a-sidecar-kind.md) |
| Release to Google Play | [release-play.md](docs/playbooks/release-play.md) |
| Release to Granger's F-Droid repo | [release-fdroid.md](docs/playbooks/release-fdroid.md) |
| Release the iPhone core | [release-iphone-core.md](docs/playbooks/release-iphone-core.md) |
| Triage tester feedback | [triage-feedback.md](docs/playbooks/triage-feedback.md) |

## Module map

| Path | What is in it |
| --- | --- |
| `app/` | Android app: screens, ViewModels, settings, strings, `GrangerApp.kt` (wiring), `Features.kt` (switches) |
| `ios/Granger/` | iPhone app (SwiftUI) and its tests |
| `ios/GrangerCore/` | Swift package that pins the shared core's XCFramework |
| `shared/` | The Kotlin framework the iPhone app links (`GrangerCore`) |
| `core/screens` | Screen models shared by both phones; names strings by key |
| `core/store` | Room library database (both phones) |
| `core/downloads-api`, `core/downloads` | Download database, queue and sidecars (`-api` shared, the other Android) |
| `core/catalog-api`, `core/catalog` | Reading, checking and fetching the signed catalog |
| `core/zim-api`, `core/zim`, `core/archive`, `core/online` | Kiwix files and online sources |
| `core/library`, `core/records`, `core/books`, `core/books-fixtures` | Library data, topic records, books |
| `core/text`, `core/vectors`, `core/research`, `core/ai` | Text, search by meaning, research and models |
| `core/media`, `core/taglib`, `core/player`, `core/playback`, `core/speech` | Music, audiobooks, voice |
| `catalog/` | `catalog.json`, its signature and the public key |
| `tools/` | Python and shell tools (catalog, sidecars, packs, vectors, voices, iPhone, upkeep, dev) |
| `tools/chunker`, `baselineprofile/` | Two more Gradle modules |
| `docs/` | Plans, specs, the iPhone parity list, playbooks |
| `testdata/` | Small files the tests read |

## Setup

- JDK 17 and the Android SDK. In a new shell set `JAVA_HOME` and `ANDROID_HOME`
  ([tools/dev/MAC-SETUP.md](tools/dev/MAC-SETUP.md)).
- Work in your own worktree and branch: `tools/dev/new-worktree.sh <name> <branch> origin/main`
  (run `git fetch` first). It copies `local.properties` and checks out the submodule.
- Python tools run in their own venvs under `~/.venvs/`; each tool's README or docstring names it.

## Verify

```sh
tools/dev/verify.sh fast   # tests of what this branch changed, and lint
tools/dev/verify.sh list   # what `fast` would run
tools/dev/verify.sh full   # everything; CI runs this on every PR
```

The last line is `PASS`, or `FAIL:` and each failing command. Run that command to see why. One module:
`./gradlew :core:store:verifyTests`. Long output goes to a file (`> /tmp/verify.log 2>&1`), never through `| tail`.

`fast` does not test a change to documentation or to `ios/` Swift code. iPhone tests: `tools/ios/test.sh`.

## Hard rules

1. Pull requests only. Never push to or merge `main`. Never force-push. The owner (Neal) merges.
2. Commit with the GitHub noreply address. Before every push this must print only addresses ending in
   `@users.noreply.github.com`: `git log --format=%ae origin/main..HEAD | sort -u`
3. No secrets, keys, passwords or testers' names and addresses in code, commits, docs or logs. This repo may be
   public. Signing and service credentials live outside the repo; don't open or print them.
4. Never wipe a phone's data: `connectedDebugAndroidTest` uninstalls the app and deletes downloaded packs and
   models. It needs Neal's go-ahead. Never `adb reboot`. Never get round a locked phone.
5. Never run `./gradlew --stop` (other work shares the Gradle daemon). Run one heavy build at a time.
6. Releases, catalog signing and uploads to GitHub releases are Neal's. Don't run a command that publishes
   unless he asked for that release.
7. Google Play and F-Droid ship together: same version code, same pass.
8. Release an app that reads a new catalog or pack format before the catalog uses it.
9. Don't hand-edit generated files (below).
10. When Android gains a feature, add a row to [docs/superpowers/ios-parity.md](docs/superpowers/ios-parity.md).
11. Every string has Spanish. No English literals in screens.
12. Public text (site, README) doesn't name an AI model, criticise others or claim others' work.
13. Don't delete or overwrite files, branches or worktrees you didn't create.

## Generated files

| File | Made by |
| --- | --- |
| `app/src/main/kotlin/app/granger/ScreenTextIds.kt` | `tools/ios/make_text_ids.py` |
| `ios/Granger/Sources/App/ScreenText.swift`, `ios/Granger/Resources/InfoPlist.xcstrings` | the same |
| `ios/Granger/Resources/Localizable.xcstrings` | the same, only from a current iPhone build (see add-a-string) |
| `ios/Granger/Sources/App/Palette.swift` | `tools/ios/make_palette.py` |
| `ios/Granger/Resources/Licences.json`, `app/src/main/assets/licences.json` | `tools/ios/make_licences.py` |
| `core/*/schemas/**.json` | Room, when the module compiles |
| `catalog/catalog.json`, `catalog/catalog.json.sig` | `tools/catalog-gen/catalog_gen.py`; Neal signs |

## Known flaky tests

`PlayerEngineTest` (chapter change; music under a paused voice), `SubjectViewModelTest` (eras), and
catalog-gen's `test_check_links_lists_the_dead_and_asks_a_busy_server_again`. Rerun once; a second failure is real.

## Before you say it is done

Run the playbook's proving command and `tools/dev/verify.sh fast`. Report what you ran, what passed and what you
did not run.
