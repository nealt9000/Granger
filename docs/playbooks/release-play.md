# Release to Google Play

Only when Neal asked for this release. Play and F-Droid ship together: do [release-fdroid.md](release-fdroid.md)
with the same version code in the same pass.

The version code is the number of commits (`git rev-list --count HEAD`); `-PversionCode=N` overrides it. Never
reuse a code Play has already seen.

## Steps

1. Clean checkout of up-to-date `main`: `git fetch && git status && git log --oneline -1 origin/main`.
2. `tools/dev/verify.sh full` ends with `PASS`.
3. `./gradlew :app:bundleRelease`. Signing comes from a file outside the repo; if the AAB is unsigned, stop and
   tell Neal. Don't open or create signing files.
4. Copy the two outputs, with the code in their names:
   - `app/build/outputs/bundle/release/app-release.aab` to `~/Desktop/granger-play/granger-<code>.aab`
   - `app/build/outputs/mapping/release/mapping.txt` to `~/Desktop/granger-play/mapping-<code>.txt`
5. Smoke-test the minified (release) build on a device or emulator. Ask Neal which; see hard rule 4 in AGENTS.md.
6. Write release notes in en-US and es-419.
7. Hand over: Neal uploads in Play Console (internal testing first, then closed).

## Proving command

```sh
code=$(git rev-list --count HEAD); ls -l ~/Desktop/granger-play/granger-$code.aab ~/Desktop/granger-play/mapping-$code.txt
```

Pass: both files are listed with today's date.
