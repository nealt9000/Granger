# Plan FD: Granger in the main F-Droid repository

**PARKED 2026-11-29 (Neal).** Checking Task 1 showed the job is four native stacks built from source, not one:

| Library | How it comes in | F-Droid problem |
| --- | --- | --- |
| libkiwix / libzim (+ Xapian, ICU) | `org.kiwix:libkiwix` 2.6.0, Maven Central | prebuilt `.so`; Kiwix Android itself left f-droid.org (page 404, recipe last built 2.4) and ships from its own repo |
| sherpa-onnx + onnxruntime | vendored AAR in `core/speech/libs` | prebuilt `.so` |
| PdfiumAndroid | `com.github.marain87`, JitPack (via readium-adapter-pdfium) | prebuilt `libpdfium.cr.so` |
| litertlm | Google Maven, `core:ai` | prebuilt `.so`; easy to drop in an fdroid flavor while Ask is off |

JitPack is not a way round it: sherpa-onnx's `jitpack.yml` only downloads the release AAR (no source build), and
the JitPack builds of v1.13.8 and v1.13.0 failed with no AAR published. The JitPack decision below is withdrawn;
the vendored AAR stays. Revisit if Kiwix gets libkiwix building inside fdroidserver. IzzyOnDroid, checked the same day, is
also out: its AI policy (https://izzyondroid.org/docs/general/AppInclusionPolicy/) says "Vibe-coded apps will be
rejected" and opposes apps "fully or in part created by generative AI tools", and LLM-integrated apps are
rejected; and its new-app checklist says "We cannot currently accept APK files over 30 MB" (our arm64 APK is
152 MB, 127 MB of it native libs). Our own repo at opengranger.org/fdroid stays the F-Droid route.

Original plan follows.

2026-11-29. Goal: Granger listed on f-droid.org, built by F-Droid from source. Why: f-droid.org is a strong
inbound link for opengranger.org, and the F-Droid audience is Granger's audience. Our own repo
(opengranger.org/fdroid/repo) keeps running alongside; it serves the Play-signed-key builds to testers today.

## What blocks it now

F-Droid builds every app on its own servers and scans the source and dependencies. Two things fail that scan:

1. **Vendored sherpa-onnx AAR**: `core/speech/libs/sherpa-onnx-1.13.8-static-arm64-x86_64.aar`, wired in
   `core/speech/build.gradle.kts:51`. F-Droid rejects checked-in binaries.
2. **litertlm-android** (`core/ai`, version 0.18.0 from Google Maven): prebuilt native code, and the Gemma model
   download it serves would carry the NonFreeNet/NonFreeAssets anti-features. Ask is off in release builds.

Also seen: `fdroid lint` rejects the categories `Reading` and `Science & Education` (pick from F-Droid's current category list on the day).

## Precedent

SherpaTTS (`org.woheller69.ttsengine`) is on F-Droid with sherpa-onnx. It takes it from JitPack:
`implementation("com.github.k2-fsa:sherpa-onnx:v1.13.0")`, `maven { setUrl("https://jitpack.io") }`, and its
recipe needs only `gradle: yes` plus a `scanignore` for its assets. JitPack serves v1.13.8 (pom returns 200,
checked 2026-11-29), the version we vendor.

## Tasks

1. **sherpa-onnx from JitPack.** Replace the vendored AAR with `com.github.k2-fsa:sherpa-onnx:v1.13.8` in
   `core/speech` (androidMain), add jitpack.io to the repositories, restricted with `content { includeGroup("com.github.k2-fsa") }`.
   Check: the JitPack AAR is the plain build (four libs per ABI, ~7 MB more per ABI than our static-link one, see
   `core/speech/NOTICE.md`); keep only arm64-v8a and x86_64 via `ndk.abiFilters`; re-run the `NEEDED` and
   16 KB alignment checks with `llvm-readelf`; voices play on the Pixel. Decide whether Play builds also switch
   (simpler: yes, one dependency for all builds) or keep the trimmed AAR behind a flavor.
2. **`fdroid` product flavor without `core:ai`.** Add a `distribution` flavor dimension (`play`, `fdroid`).
   The fdroid flavor does not depend on `core:ai` / litertlm and binds a no-op Ask engine; find where Ask is gated
   in release and make that gate a flavor constant so no Ask UI or model download appears. The Play flavor is
   unchanged. Run the full JVM suite (`test testAndroidHostTest jvmTest`) for both flavors.
3. **Scanner pass locally.** Install fdroidserver's `fdroid scanner` and run it on a clean checkout; fix or
   `scanignore` what it flags (likely the taglib submodule's test data, bundled fonts, model/voice assets).
   Confirm no Google Play Services, Firebase or proprietary Maven artifacts in `fdroidRelease` dependencies
   (`./gradlew :app:dependencies --configuration fdroidReleaseRuntimeClasspath`).
4. **Version tags + changelogs.** F-Droid builds from tags: tag releases `v<versionName>` and keep
   `fastlane/metadata/android/en-US/` (and `es-419`) with title, short/full description, changelogs per
   versionCode, screenshots. F-Droid reads these instead of our `granger-fdroid/metadata` YAML text.
   Reuse the new listing text from `granger-fdroid/metadata/app.granger.yml` (2026-11-29).
5. **Recipe and merge request.** Fork fdroiddata on GitLab (Neal's account), add `metadata/app.granger.yml`
   (RepoType git, Repo, Builds with `subdir: app`, `gradle: [fdroid]`, `submodules: true` for taglib,
   `AutoUpdateMode: Version`, `UpdateCheckMode: Tags ^v.*`), run `fdroid build -v -l app.granger` in their
   docker buildserver image to prove it builds, then open the MR. Expect review rounds over weeks.
6. **Anti-features to declare honestly.** Likely none once Ask is out. Reading Wikipedia online and downloading
   Kiwix packs are free services, so no NonFreeNet. Re-check if the fdroid flavor gains any download from a
   non-free source.
7. **After acceptance.** Link the f-droid.org page from opengranger.org (hero install row, /test, structured data
   `installUrl`/`sameAs`), the README, and the AlternativeTo listing. Decide whether our own repo stays (it ships
   builds faster than F-Droid's queue) and say on /test which to use, since the two are signed with different keys.

## Decisions (Neal, 2026-11-29)

- ~~sherpa-onnx comes from JitPack for every build~~ Withdrawn 2026-11-29: JitPack serves the same prebuilt AAR
  and its v1.13.8 build failed. The vendored AAR stays.
- F-Droid signs with its own key (the default; no reproducible-build upkeep). Users moving between Play,
  our repo and f-droid.org uninstall first, as they already must between Play and our repo.
