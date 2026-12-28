# Release the iPhone core

The iPhone app uses the shared Kotlin core as a zipped XCFramework on a GitHub release, pinned by URL and checksum
in `ios/GrangerCore/Package.swift`. Needs macOS with Xcode.

To try core changes locally, release nothing: run `tools/ios/core-local.sh` and set `GRANGER_CORE_LOCAL=1`.

## Steps

1. Be on an up-to-date checkout of what should ship, with a clean `git status`.
2. Dry run (a long Gradle build; publishes nothing): `tools/ios/release-core.sh`
3. Show Neal the printed result and wait for his OK.
4. Only with that OK: `tools/ios/release-core.sh --publish`. It creates the release `ios-core-<date>[-N]` and edits
   `Package.swift`.
5. Commit the new pin on a branch and open a pull request. Neal merges.

## Proving command

```sh
tag=$(grep -o 'ios-core-[0-9][0-9-]*' ios/GrangerCore/Package.swift | head -1); echo "$tag"
gh release view "$tag" --json tagName,assets --jq '.tagName, .assets[].name'
```

Pass: the pinned tag exists and lists `GrangerCore.xcframework.zip`. After publishing, the tag is today's.
