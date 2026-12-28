# Change the database

People's libraries are in these files. Never edit an old migration or an old schema file, and never use a
destructive fallback.

## Which database

| Database | Holds | Code | Migration test |
| --- | --- | --- | --- |
| `LibraryDatabase` | packs, books, history, music | `core/store/src/commonMain/kotlin/app/granger/core/library/` | `core/library/src/test/kotlin/app/granger/core/library/MigrationTest.kt` |
| `DownloadDatabase` | the download queue | `core/downloads-api/src/commonMain/kotlin/app/granger/core/downloads/DownloadDatabase.kt` | `core/downloads/src/test/kotlin/app/granger/core/downloads/DownloadMigrationTest.kt` |

## Steps (library database)

1. Change the entity (and its DAO).
2. In `LibraryDatabase.kt`, raise `version` by one (`N` to `N+1`).
3. In the same file add `MIGRATION_N_N+1`, copying `MIGRATION_17_18`, and add it at the end of `MIGRATIONS`.
   The SQL must give exactly the table Room expects (types, `NOT NULL`, defaults, indexes).
4. Add a test to `MigrationTest.kt`: create at `N`, insert a row, migrate, check the row is still there.
5. In `core/store/src/iosTest/kotlin/app/granger/core/library/StoreIosTest.kt`, raise the version number the
   first test expects.
6. Run the proving command. The build writes `core/store/schemas/app.granger.core.library.LibraryDatabase/N+1.json`.
   Commit it.

`book_text` is not managed by Room; `SeedCallback` and `MIGRATION_3_4` create it.

## Download database

Same idea. A change Room can work out goes in `autoMigrations`. A hand-written migration must also be added to
`addMigrations(...)` in **both** of these:
`core/downloads-api/src/androidMain/kotlin/app/granger/core/downloads/Platform.android.kt`
`core/downloads-api/src/iosMain/kotlin/app/granger/core/downloads/Platform.ios.kt` Schemas are in `core/downloads-api/schemas/`.

## Proving command

```sh
./gradlew :core:library:testDebugUnitTest --tests 'app.granger.core.library.MigrationTest' \
  :core:downloads:testDebugUnitTest --tests 'app.granger.core.downloads.DownloadMigrationTest' \
  && git status --short core/store/schemas core/downloads-api/schemas
```

Pass: `BUILD SUCCESSFUL`, and after a version change the new schema file is listed. The iPhone test runs on macOS
with Xcode: `./gradlew :core:store:iosSimulatorArm64Test`.
