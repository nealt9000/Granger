# Add a sidecar kind

A sidecar is a read-only SQLite file built for one pack or book and downloaded with it, named
`<source stem>.<kind>`. Rebuilding an existing kind is a different job: see `tools/upkeep/README.md`,
"rebuild-sidecar".

## Steps

1. Builder: a tool under `tools/` that writes the file and calls `write_meta` from `tools/sidecar/meta.py`
   (required keys are in that file's `REQUIRED`). Add a check script for it.
2. `tools/sidecar/kinds.json`: add one entry (`plan`, `for`, `inputs`, `build`, `check`, `gpu`).
3. `core/catalog-api/src/commonMain/kotlin/app/granger/core/catalog/Catalog.kt`: add `"<kind>" to 1` to
   `SidecarEntry.KNOWN`. Without this the app drops the entry.
4. `core/downloads-api/src/commonMain/kotlin/app/granger/core/downloads/Sidecars.kt`: add a `SidecarKind` entry,
   copying `BOOK_MANIFEST` (`ItemKind.SIDECAR`, folder `sidecars`).
5. Say when it downloads, in both places:
   - `app/src/main/kotlin/app/granger/GrangerApp.kt`, `sidecarWanted`.
   - `shared/src/iosMain/kotlin/app/granger/shared/IosLibrary.kt`, the `wanted = { kind -> ... }` block. It has an
     `else -> true`, so the compiler will not remind you.
   A kind that no switched-on feature reads must not download.
6. The code that reads the file.
7. Descriptor, after building one: `python3 tools/sidecar/meta.py release <file> --id <catalog id>`
   (add `--kind book` for a book, `--url` if the file is not in the release named in
   `tools/catalog-gen/curated.json` under `sidecars`). It lands in `tools/sidecar/releases/`.
8. Stop. Neal uploads the file and signs the catalog. Release the app that reads the kind **before** the catalog
   lists it.

## Proving command

```sh
(cd tools/sidecar && ~/.venvs/granger-verify/bin/python -m pytest -q -p no:cacheprovider) \
  && ./gradlew :core:catalog-api:jvmTest \
     :core:downloads:testDebugUnitTest --tests 'app.granger.core.downloads.Sidecars*'
```

Pass: pytest reports no failures and Gradle says `BUILD SUCCESSFUL`. `tools/dev/verify.sh fast` makes the venv if
it is missing. Then check your built file: `python3 tools/sidecar/meta.py check <file> --source <source file>`.
