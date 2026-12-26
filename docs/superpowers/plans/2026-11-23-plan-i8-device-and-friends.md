# Plan I8: a friends' build, real iPhones, then friends

Spec: `docs/superpowers/specs/2026-11-20-iphone-design.md` (§6, I8 Friends). Parity list: `docs/superpowers/ios-parity.md`. Hand-off: `ios/HANDOFF.md`. Follows I7 (merged and pushed main fbc68437, release ios-core-2026-11-23).

**Goal.** The iPhone app goes from Neal's Simulator test to friends' and family's phones:
- Neal's Simulator findings are fixed;
- **a friends' build** (a debug build with the testers' extras, call 7) that anyone can install with TestFlight, with no Mac, cable or device registration;
- everything the Simulator couldn't show is checked on **a remote friend's iPhone**:
  - the mic (built once the check passes);
  - the Music library;
  - remote buttons and calls;
  - CarPlay;
  - live LibriVox and archive.org;
  - the widget and the Control Center control;
  - MetricKit;
  - the speed of search by meaning;
- an in-app **Device check** that measures what it can on its own and sends the results by Send feedback, so the friend doesn't need a Mac;
- a version number shared by both phones, the export-compliance key, an archive and upload script, and AETHERBOUND LLC's GPLv3 §7 App Store permission for Granger's own code;
- app-developer friends build from the repo with a short note. Less technical friends and the family install the friends' build from a TestFlight link with a step-by-step guide.

When I8 merges, no parity row says "I8". Each row is ticked, or marked ≈ or — with its reason.

**Shape.** One branch, three parts, merged as each is green.
- **I8a: desk work.** Neal's findings, the builds and the script, the licence text, the Device check and the testers' checklist. Everything in I8a is checked in the Simulator. It starts now; Neal's findings join as they arrive.
- **I8b: TestFlight and the remote friend.**
  - App Store Connect, the first upload, and the remote friend as an internal tester.
  - Then rounds: the friend installs a build, runs the Device check and the checklist, and sends the reports; fixes follow and the next build goes up.
  - The mic is built only when the first round's speech check passes.
- **I8c: friends.** The friend note for developers. Then the external TestFlight group with a public link, the install guide, and Beta App Review. Then Neal shares the link.

The App Store listing and review are not part of I8; they come after the family has used the app.

**Where things stand** (survey of main 882a4ee1):
- **Device.** There's no iPhone on site (Neal, 2026-11-23): every device check is done by a friend remotely, so I can't run anything on the phone myself. Neal is enrolled in the Apple Developer Program under AETHERBOUND LLC. No signed build has been made yet.
- **Mic.** `SpeechSpikeTests` (2) wait for a device. `VoiceInput`, `Dictation`, `SpokenTitles` and `SpokenTitleMatcher` are shared. The Swift `RecognizerBackend`, the Search mic and Voice input in Settings aren't built.
- **CarPlay.** The scene and `CarPlayTests` are built. The entitlement `com.apple.developer.carplay-audio` was requested by Neal; until Apple grants it, only Simulator builds carry the key (`Granger-Simulator.entitlements`), and a TestFlight build won't show in a car. Nobody has looked at it in the CarPlay window yet. There's no CarPlay search or Siri.
- **Builds.**
  - `MARKETING_VERSION` "0.1", `CURRENT_PROJECT_VERSION` "1".
  - 26 `-debug…` launch hooks, plus `-resetData` (`DebugReset.swift`, debug builds only). 13 source files have some `#if DEBUG`, but not every hook is behind one.
  - No `ITSAppUsesNonExemptEncryption` key, and no archive or upload script.
- **Licences.** `tools/ios/licences/licences.json` lists 36 entries; Granger's §7 permission is a placeholder on the licences screen. The GPL code that isn't Granger's: libkiwix, libzim, Xapian and eSpeak NG. **Neal accepts that risk for now and the letter to Kiwix is skipped** (2026-11-23).
- **Privacy.** `PrivacyInfo.xcprivacy` is in the app and the widget. The App Privacy answers are in I7's Task 4 note ("Data Not Collected"). The privacy page is live at opengranger.org.

## Builder's calls in this plan (all OK, Neal 2026-11-23, with his changes)

Neal's changes on 2026-11-23:
- The letter to Kiwix is skipped and the licence risk is accepted for now.
- There's no test iPhone on site; a friend does all iPhone testing remotely.
- A debug build is wanted for less technical friends to install. The calls below are rewritten for these.

1. **The order: the remote friend, developer friends, then less technical friends and the family.**
   - **The remote friend** is an internal TestFlight tester: added to App Store Connect's team with the most limited role. Every build reaches them minutes after upload, with no Beta App Review.
   - **App-developer friends** build from the public repo as soon as I8a merges.
   - **Less technical friends and the family** use the external group's public link. That starts once:
     - the §7 permission is in the repo;
     - the first round on the remote friend's phone has no blocker;
     - Apple's Beta App Review has passed the build.
   - No letter to Kiwix: Neal accepts the risk for libkiwix, libzim, Xapian and eSpeak NG at this stage. It's looked at again before the App Store.
2. **AETHERBOUND LLC grants a GPLv3 §7 additional permission for Granger's own code.**
   - It goes in `LICENSE-APPSTORE.md` beside `LICENSE`, in the README, and on the licences screen in place of the placeholder.
   - The draft wording, for Neal to change or have a lawyer read. It isn't legal advice: *"Additional permission under GNU GPL version 3 section 7: AETHERBOUND LLC, as copyright holder of Granger, gives you permission to convey this program, or a work based on it, through an app store whose terms add restrictions or usage rules (for example Apple's App Store and TestFlight), provided the Corresponding Source is also available under the GPL's terms. This permission covers only code whose copyright AETHERBOUND LLC holds; other components keep their own licences."*
   - First, the commit history is checked to confirm every author is Neal or the coding agent working for him.
3. **The friends' build goes out by TestFlight, not ad hoc.**
   - TestFlight needs only the TestFlight app and a link. Ad hoc needs each phone's identifier, which is hard for a less technical friend to find, a new build for every new phone, and a page to install from.
   - TestFlight builds last 90 days, and each new upload replaces the old one on the testers' phones.
4. **The mic is built only if the remote friend's speech check passes.**
   - The Device check (call 5) runs SpeechAnalyzer (SpeechTranscriber, or DictationTranscriber when that's what the phone has) on device, with the shared `SpokenTitleMatcher`, in two ways:
     - on a phrase the app speaks into a file with the system voice;
     - on the friend saying "Pride and Prejudice" (and "Orgullo y prejuicio" in Spanish).
   - If it passes, the plan builds Android's pieces over the shared code: the Swift `RecognizerBackend`; the mic in Search; Voice input in Settings, shown only when the phone can listen, as on Android; and the spoken "Did you mean". The friend checks them in the next round.
   - On device only, never a server (I6 call 8). If it fails, the row becomes "≈ later" with what failed.
5. **Remote device checks: an in-app Device check plus a short checklist.**
   - **The Device check** is in the friends' build only, under Settings › About › Device check. It runs what can be measured without a person and builds a report:
     - the speech check (call 4);
     - search by meaning (model load, first and later query, memory with the model loaded);
     - the memory tier as read on the phone;
     - whether the first few Music library songs open (`ipod-library://` with `AVAudioFile`);
     - the app group round trip with the widget's snapshot;
     - MetricKit payloads received so far;
     - iOS version, model and free space.
     - Send report puts it into Send feedback's email beside the usual facts and the crash log.
   - **The checklist** (`ios/DEVICE-CHECKS.md`, English and Spanish) covers what needs hands, numbered so findings can name a step. A step that needs something the friend doesn't have (a car, headphones with buttons) is marked "skipped" and stays open:
     - remote buttons on headphones, AirPods and the lock screen;
     - headphones unplugged;
     - a call during playback;
     - placing the widget and the Control Center control;
     - a pack download with the screen locked, and after swiping the app away;
     - LibriVox and archive.org audio, live;
     - CarPlay if they have a car and the entitlement is in.
   - **If the friend has a Mac with Xcode,** they can also run the `Device` test plan on their phone with their own team. That's welcome, but nothing depends on it.
6. **One version number on both phones, Android's scheme.**
   - `MARKETING_VERSION` is `0.1.<commits on main>` and `CURRENT_PROJECT_VERSION` is the commit count, the same as Android's `versionName` and `versionCode`.
   - It's set by `tools/ios/archive.sh` at archive time. The committed project keeps the plain defaults.
7. **The friends' build is the debug build Neal asked for, made for phones rather than tests.**
   - It's a third build configuration, **Friends**:
     - the compiler's optimisation as in Release, so reading, search and playback feel as they will;
     - the testers' extras that Android's debug build has: the Device check, the Report sheet, a fuller log in Send feedback, and a "Friends build 0.1.N" line in About;
     - the UI tests' launch hooks (`-debug…`, `-resetData`) left out. Nobody can pass launch arguments to a TestFlight app anyway, but leaving the hooks out means none of them can wipe data or fake a source.
   - **Release**, for the App Store later, has none of the extras.
   - **Debug** stays the Simulator's and the UI tests'.
   - A unit test checks which extras each configuration has.
   - `ITSAppUsesNonExemptEncryption` is false (HTTPS only, which is exempt).
   - `tools/ios/archive.sh --config Friends|Release`:
     - checks the released core is pinned;
     - archives and exports for App Store Connect;
     - with `--upload`, sends the build with an App Store Connect API key that Neal makes, kept in `~/.config/granger/` and never in git, or prints Xcode Organizer's steps.
8. **App Store Connect's answers are written down, and Neal enters them.**
   - **App Privacy:** "Data Not Collected", from I7's Task 4 note.
   - **Export compliance:** exempt.
   - **Age rating:** answered honestly. Granger opens Wikipedia and archive.org, adult flags are off by default, and medical and anatomy articles are possible. Expect the highest rating; it's looked at again before the App Store.
   - **Beta App Review notes:** what Granger is, that there's no account, and where to try search and a pack.
   - **What to Test,** in English and Spanish.
9. **CarPlay shows on a car only once Apple grants the entitlement. Search and Siri come with it.**
   - In I8, Neal or I look at it in Xcode's CarPlay window on the Mac. A friend with a CarPlay car tries it once the entitlement is in.
   - If the entitlement arrives during I8, the key moves into `Granger.entitlements`, and "play … in Granger" is built with `INPlayMediaIntent` over the shared `MediaBrowse.search`.
   - If it doesn't, the row stays ≈ with that reason.
10. **Two notes for two kinds of friend.**
    - `ios/HANDOFF.md` is rewritten for **developer friends**: building from a fresh clone with their own Apple team, what to try, and how to send findings. Whether a free Apple ID works, including the widget's app group, is asked of the first developer friend and written in.
    - `ios/TESTFLIGHT.md` is a step-by-step **install guide** for less technical friends, in English and Spanish, short enough to paste into a message: install TestFlight, open the link, Install, then what to try and how to send feedback. Neal sends it with the link.
11. **Findings come by Send feedback first; TestFlight's own feedback is read too.**
    - Send feedback, carrying the Device check report, stays the main way, by email to feedback@opengranger.org.
    - Testers can also send TestFlight screenshots, which go to App Store Connect. They're read there and logged with the rest. That's Apple's service, used only when a tester chooses it, and it doesn't change App Privacy.

## Global constraints

- **Android stays as it is.**
  - The JVM suite passes: `./gradlew test testAndroidHostTest jvmTest --continue`, 3940 at the start.
  - If a fix moves shared code, `:app:bundleRelease` builds and the change is checked on the Pixel 6 under the shared-phone rules: `lastUpdateTime` and the DB version first, `adb -s` with the Pixel's serial, `app.granger/.MainActivity` started explicitly, Neal unlocks. Never the Pixel 7.
- **No migration.** The database version stays where it is.
- **Friends' phones are their own.**
  - The friends' build never reads anything outside Granger.
  - The Device check reads only its own measurements and the first few songs' playability. It never lists the song titles in its report.
  - Nothing is sent unless the friend taps Send.
- **Never send email or post** for Neal. TestFlight invitations, the public link and the install guide are his to send.
- **Secrets stay out of git:** the App Store Connect API key, the team in `Local.xcconfig`, and any profile.
- **Never name Claude** in anything user-facing: the notes, the guide, What to Test, review notes. Write "coding agent" where it matters.
- **Builds and pushes:**
  - The repo is on the X10, which must be mounted.
  - One Gradle, Kotlin/Native or xcodebuild run at a time.
  - Pushing and GrangerCore releases have standing OK, after the noreply author check (`git log --format=%ae origin/main..HEAD`).
- **Branch and tests:**
  - Branch `i8-friends` off main fc5ce05d, in worktree `.claude/worktrees/i0`.
  - UI tests start from clean data, and the full Simulator suite runs from an uninstalled app. Fixtures come from the scratchpad.

## I8a: desk work

### Task 1: Neal's Simulator findings
- [ ] Each finding from Neal's test becomes a line here: what he saw, Android's behaviour, the fix, and the test that holds it.
- [ ] Items carried from I7, fixed if Neal says so:
  - Listen's controls shift at the largest text size as each sentence changes height.
  - Get more › Books by kind shows Granger Classics as Get-only. Check it against Android's.
  - A Wikipedia pack article's mark is worked out from the pack.
  - The 115 iPhone-only Spanish phrases (I7 Task 3 note).
- [ ] Android's Search on the Pixel 6, now that it runs on shared code, when the Pixel is connected.

**Neal's Simulator findings, round 1 (2026-11-29).** Each one is compared with Android first. Where Android has the same fault, the fix goes in shared code or on both phones.

*iPhone fixes (Task 1 now):*
- [x] **F1. Explore's article marks.** An article shows no circle until Keep (filled circle) and then Remove (empty circle). It should show its mark from the start, as Android does.
  - Done 2026-11-29 (079d82ea). Cause: Explore's article plates drew no mark at all; the only marks Neal saw were the topic page's, which showed a dot after Keep and a ring after Remove. Android's `PlateView` draws `AvailabilityMark` on every article plate: a room's mosaic and a broad topic's kinds and people (not the story plates). Fix: `PlateItem.article`; `PlateTile` asks the shared `hitMark` (re-asked when the library's version moves) and draws `MarkDot` top-trailing on the same plates, saying it as the plate's accessibility value. Test: `I8FindingsUITests.testExplorePlatesShowTheirMark` (a room's plate has no mark; read, it says Saved for now). Android unchanged.
- [x] **F4a. The system voice.** The first read aloud used "Albert", a novelty voice. Pick the person's default system voice for the language, never a novelty voice (`AVSpeechSynthesisVoice` traits).
  - Done 2026-11-29 (079d82ea). Cause: `IosSystemSpeech` (shared `iosMain`) filtered `voiceTraits and 2`, which is the Personal Voice bit, not novelty (bit 0), so Albert and the other novelty voices were listed; with no Granger voice the first listed reads. Android lists its engine's offline English voices by quality, then name; its engines have no novelty voices, so it's unchanged. Fix: novelty and personal voices both left out; the phone's default English voice (`AVSpeechSynthesisVoice(language:)` for the phone's language when English, else en-US) first, then quality, then name, in Reads with and Settings › Voice alike. `IosSystemSpeech.order` is pure. Tests: `VoiceTests.testSystemVoiceOrder` and `testSystemVoicesLeaveOutNoveltyAndLeadWithTheDefault` (the Simulator's own voices).
- [x] **F5. archive.org music downloads** fail with "stopped: can't check this file's checksum". archive.org lists md5 and sha1, not sha256. Check against Android's queue and fix in the shared queue if both are affected.
  - Done 2026-11-29 (079d82ea). Cause: iPhone only. The shared queue passes archive.org's sha1 (else md5) with its algorithm, as on Android (`ArchiveDownloads`, `MediaDownloads`), and Android's `FileDownloader` checks any `HashAlgorithm` with `MessageDigest`. But the iPhone's `UrlSessionTransfer.verify` (`core/downloads-api` `iosMain`) refused anything but sha256. Fix: `fileHash(path, algorithm)` with CommonCrypto's SHA-256, SHA-1 and MD5, read in 1 MB pieces. Test: `I8FindingsTests.testDownloadsCheckSha1AndMd5` (a 3 MB file against CryptoKit). Android unchanged. The fix is Kotlin, so **it needs a GrangerCore release**.
- [x] **F6. Explore's breadcrumbs** (Explore › Film & TV ›) don't go back when tapped.
  - Done 2026-11-29 (079d82ea). Cause: the iPhone's trail was one run of text, with no taps. On Android every step is a button: a subject's or room's Explore and subject steps pop back to them (`popBackStack`, else navigate); a topic's or broad topic's steps open Explore, the subject or the room. Fix: `TrailLine` takes `(name, TrailPlace)` steps, each a button in a wrapping layout (it still wraps at the largest text). It goes through the environment's `openTrail`: back to that route on the tab's stack when it's there, else pushed. Explore's step empties the Explore tab's stack, and from another tab switches to Explore. Used on the subject, the room, the topic page and the broad topic. "Here" reads "You are here: …" (Android's `explore_trail_here`). Tests: `I8FindingsTests.testTrailSteps`; `I8FindingsUITests.testTrailStepsGoBack` (Film & TV › a room: the subject step, then Explore).
- [x] **F7. A Gutenberg pack's book and the pack browser.**
  - A book from a pack opened as a vertically scrolling PDF. In Night it had a dark green page with black text, so it couldn't be read. PDF pages keep their own colours (or follow Android's reader).
  - The pack's own browser is full screen with no way back to Library.
  - Done 2026-11-29 (079d82ea).
    - **Reproduced** with a real Project Gutenberg pack (gutenberg_en_lcc-pf, now a test fixture). Its 20 books are EPUBs and HTML pages; it has no PDFs. The Library's collection lists the EPUBs (shared `PackBookList.gutenberg` lists only books with an EPUB), so the iPhone never picked a PDF over an EPUB.
    - **The "scrolling PDF"** is the book's own HTML page, which the pack's pages open in place in the article reader. That page sets black text and no background, and the reader's web view is clear over the app's Night green.
    - **Android** darkens such pages in Night (the WebView's algorithmic darkening). WebKit has nothing like it, so the iPhone gives any page with dark text and no ground of its own a paper ground in Night (`PageBridge.paperGround`). The page keeps its own colours, as a PDF page does. Pages with their own background or light text, such as Granger's online pages in Night, are left alone.
    - **Script-opened documents.** Android also catches every main-frame load of a pack's PDF or EPUB (`ZimResolver.linkAction` → OpenDocument). The iPhone caught only link taps, so a document a page's script opened would have loaded as bytes. Now any load of a pack's .pdf/.epub other than the page's own opens in Granger's reader.
    - **The full screen with no way back** was F11: a tap on a book in the pack's script-drawn list opens the book's page and hides the bars together.
    - **Tests.** `I8FindingsTests.testNightPaperGround` (dark text, no ground: white in Night, nothing by day; its own ground or light text left alone). `I8FindingsUITests.testGutenbergPackOwnPagesOpenTheBook`, in Night: Library › the pack's collection › Open the pack's own pages, then a book from the list. That page opens with the bars hidden and the Back button shown. Its EPUB button opens the book in Granger's reader.
    - New fixture: `gutenberg-pf.zim` in `tools/ios/test-fixtures.sh` (13 MB, catalog sha256) as `GRANGER_TEST_GUTENBERG` in `tools/ios/test.sh`.
- [x] **F8. Tab bar taps.** Tapping a tab returns to where you last were in it, so Library's main page was hard to get back to. Match Android's rail: a tab opens at its own home page. Tapping the tab you're already on goes to its home too, as iOS does.
  - Done 2026-11-29 (079d82ea). Android's rail: Home, Explore, Library and Listen `popBackStack` to their landing (else navigate), and Search opens a new Search. So a rail tool always shows its start. Cause: the `TabView`'s selection was bound straight to `tab`, so each stack was kept. Fix: the tab bar's binding empties the tapped tab's stack, whether it's another tab or the one you're on. Tabs switched in code (the mini player opening Listen at a player, a trail's Explore) set `tab` themselves. Tests: `I8FindingsTests.testTabTapClearsOnlyThatTab`; `I8FindingsUITests.testTabTapsOpenAtTheStart` (a subject in Explore: Home then Explore shows the landing; again, tapping Explore while on it).
- [x] **F11. The tab bar goes away** (the pack browser, readers) and the only way back was through the mini player. Every full-screen view gets a visible way out, and the tab bar comes back when it closes.
  - Done 2026-11-29 (079d82ea). The audit: the only views that hide the bars are the article reader (`ReaderScreen`, which also shows packs' own pages) and the e-book/PDF reader. Both hide the navigation bar and the tab bar together, on a tap in the page or a page turn. The only `fullScreenCover` is onboarding, which has its own Skip and Done. Every other screen is pushed with its Back button, or is a sheet that drags away. Reproduced with the Gutenberg pack: its book list is drawn by script, so a tap on a book opens the book's page in place *and* hides the bars; then there was no Back button and no tab bar. Android has the system Back. Fix: `chromeBack(hidden:)`, a round Back button in the top corner while a reader's bars are hidden. It closes the reader, and the screen under it comes back with its bars and the tab bar. A tap in the page still brings the bars back. Tests: `I8FindingsUITests.testHiddenBarsKeepAWayOut` (Moon in the reader: bars hidden, Back, the topic page and the tab bar again), `testBookReaderHiddenBarsKeepAWayOut` (an EPUB), and the Gutenberg walk in F7. Left as it is: Back closes the reader rather than going back a page inside a pack's own pages (Android's Back steps back through the WebView's pages first). That's for a later round if Neal wants it.

- [x] **F12. Switching the app to Spanish.** Explore's content went Spanish, but the buttons and the rest of the app stayed English. Back in Settings, the Language row said English while iOS's page said Español.
  - Cause found by the lead: the row reads `Bundle.main.preferredLocalizations`, which is fixed at launch, and the app's words change only when iOS relaunches the app.
  - Fix:
    - The row reads the choice iOS stored (`AppleLanguages` in the app's defaults).
    - When that differs from the running language, it says so with a "Restart Granger to switch" line, in both languages.
    - Check whether iOS 27 relaunches the app after the change, in the Simulator and later on the friend's phone.
    - Find out why Explore switched: did the app language move the knowledge language, which Android doesn't do?
  - Done 2026-11-29 (079d82ea).
    - **Relaunch.** In the Simulator (iOS 27.0), choosing Español under Settings › Apps › Granger › Language kills Granger. It is not running afterwards, and opened again it's wholly Spanish: words, tab bar, banner. The Language row exists only when the phone lists more than one language (General › Language & Region). The friend's phone is still to check (DEVICE-CHECKS). So the mixed state Neal saw means the app kept running, likely launched from Xcode, where the debugger holds it.
    - **Why Explore switched.** Yes, the app language drives the knowledge languages, but only while none has been chosen. The shared `KnowledgeLanguagesModel` resolves an unset choice to the app language when the catalog has it (`LanguageOffers.resolve`). Android does the same: its `KnowledgeLanguages` takes `AppLanguages.code`. The iPhone passes `phoneLanguage()` (`NSLocale.currentLocale`), and Explore's landing reads the main knowledge language. A phone where Language was never set in Settings or onboarding follows the app language until it is. Nothing changed there: it's the shared rule on both phones.
    - **Fix.** `AppLanguage.chosen` reads `AppleLanguages` from the app's defaults, fresh each time, mapped to en/es with `Bundle.preferredLocalizations(from:forPreferences:)`. Settings' Language row and the App language row name it. When it differs from the running language (`AppLanguage.code`), "Restart Granger to switch" / "Reinicia Granger para cambiar" shows under them. Both rows read it again when the app comes back to the front.
    - **Test.** `I8FindingsTests.testAppLanguageChoice`. The relaunch walk was a temporary UI test with the Simulator's languages set to en and es, run once and not kept: it needs the phone's language list changed.

*Round 1 suites (2026-11-29):*
- **Simulator.** The full suite from an uninstalled app, core-local, on the builder's own Simulator (iPhone 17, iOS 27.0), with every fixture plus the Gutenberg pack: 131 tests. 125 passed, 5 skipped (the long M4B, the two speech spikes, and two LibraryUITests that need the Alice EPUB beside the fixtures, which `test-fixtures.sh` doesn't fetch), 1 failed.
  - The failure was `AccessibilityTests.testEveryMainScreenIsDescribed`. Today's spread is Soldier, and its infobox photo has no alt text, so the audit flagged it. A reader picture with no label and no identifier is now listed rather than failed, as image links already were, and the audit waits for Contents to enable. It then passed alone (46b9401c).
- **JVM.** `./gradlew test testAndroidHostTest jvmTest --continue`: 3950 tests from TEST-*.xml, 0 failures, 143 skipped. `:app:assembleDebug` builds.
- **Kotlin changed only in `iosMain`** (`shared` IosVoice, `core/downloads-api` UrlSessionTransfer), so Android's code is unchanged: no Pixel check is needed for these fixes. **A GrangerCore release is needed** before the next archive (F4a, F5).

- [x] **Lead's check 2026-11-29** (main dac8ee19, release ios-core-2026-11-29): full suite against the released core from an uninstalled app, on the builder's Simulator: 131 tests, 125 passed, 5 skipped, 1 failed.
  - The failure was `I8FindingsUITests.testTrailStepsGoBack`. It passed alone.
  - In the failed run's recording, after the trail's Film & TV step the subject page sat scrolled past its end (blank space under the subject bar), and the test's upward drags didn't move it, so the Explore step never came into view.
  - Possibly a real scroll-position glitch when a trail step pops back to the subject page. To look into before friends.
  - Done 2026-11-30 (40d56791). **A test problem, not the app.** The failed run's recording shows the first upward drag taking the subject page almost to its top; the next drag then flung it to the end. `reveal` drags at 96% of the width, and XCUITest reports the page's vertical scroll bar as a 30-point strip at the right edge (x 369–399 of 402). iOS lets a press there grab the scroll bar and scrub, so a drag that started on it while the bar sat level with the press sent the page to its far end; the next ordinary drag brought it back. The page alternated, and the Explore step never came into view. Whether it happened depended on where the bar was when a drag began, so it flaked. Fix: `Scrolling.drag` starts 44 points in from the edge, clear of the strip. The app's scrolling is unchanged. Test: `I8FindingsUITests` passes as a class, the trail test included, and the full suite (below).

**Neal's Simulator findings, round 2 (2026-11-30).** Round 1's rechecks all clear (Neal).

*Fixes now:*
- [x] **G1. The reader's Back button** (F11's fix) stays on screen in full-screen reading and covers text.
  - Fix: it shows with the bars and hides with them.
  - Tapping the page brings the bars and Back, as Android's tap does.
  - The way out must still always be one tap away (F11).
  - Done 2026-11-30 (40d56791). **Cause:** F11's round Back button sat over the page for as long as the bars were hidden, so it covered the words. It was there because a reader with hidden bars had no other way out. **Android** has three ways to bring the bars back: the middle tap, a scroll up, and the left-edge swipe. A Gutenberg book tapped in the pack's script-drawn list opens with the bars hidden on Android too, and those ways bring them back. **Fix (iPhone):** the round button is gone (`ChromeBack.swift` removed). The Back that shows and hides with the bars is the navigation bar's own. A tap on plain words still brings the bars back, as Android's tap does. A new page now brings the bars back too, so the one hidden by a tap that also opened a page (F11's case) comes with its Back: any other address, or a script's route in the fragment (`#/book/…`), but not a jump within the page (`#cite_note-1`). This goes through `ArticleWebView.onPageChanged`, which watches the web view's URL. The e-book reader's tap already toggles reliably, so it just loses the button. **Tests:** `I8FindingsTests.testNewPageBringsTheBars`. `I8FindingsUITests.testHiddenBarsKeepAWayOut` and `testBookReaderHiddenBarsKeepAWayOut` now check: bars hidden with nothing over the page, one tap brings back the bars and their Back, and Back closes the reader. `testGutenbergPackOwnPagesOpenTheBook` checks that the book's page comes with the bars. Android unchanged.
- [x] **G2. A Gutenberg pack opened from Project Gutenberg's list** (Eastern Asia, Africa, Oceania) opens the pack's own pages, not its Granger collection.
  - Fix: always open the collection.
  - "Open the pack's own pages" goes in its … menu.
  - Check Android does the same; fix both if not.
  - Done 2026-11-30 (40d56791). **Cause:** iPhone only. Get more's Open on a pack on the phone always opened the pack's main page. **Android's** source screens, Books and Downloads open through `openPackOrCollection`, which opens a book pack's Library collection. Only Explore's Your sources opens the pack itself, and the iPhone does the same there. **Fix:** Get more's Open, and a pack row tapped in a Library collection, ask `bookPackCollection` and open the collection, else the reader. The remote collection and Books by kind already did this. "Open the pack's own pages" was already in the collection's … menu. **Test:** `I8FindingsUITests.testGutenbergListOpensTheCollection`: Project Gutenberg's list, with the Gutenberg fixture on the phone. Open shows the collection, not a web view, and its … menu has the pack's own pages. Android unchanged.
- [x] **G3. Article layout.** In Renaissance, a very narrow column of text is squeezed to the left of the Vitruvian Man picture.
  - Fix: on a phone-width page, a floated figure or infobox goes full width, or text isn't wrapped into a sliver. Compare Android's reader styles.
  - Done 2026-11-30 (40d56791). **Cause:** shared, so both phones. The sliver sits beside Renaissance's sidebar (`table.sidebar`, which holds the Vitruvian Man), not a figure. The sidebar's own template style floats it right at 22em. Wikipedia's narrow-screen rule (`@media (max-width:640px) body.mediawiki .mw-parser-output .sidebar {width:100%; float:none}`) never matches Parsoid's page, because its `<body>` is itself `.mw-parser-output`, with no wrapper inside it. **Android** reads the same page with the same `ReaderPage.ONLINE_CSS`, so at the Pixel's 412 dp it shows the same sliver. **Fix (shared CSS):** under 640 px, sidebars, quote and portal boxes, thumbs, `mw-halign-left`/`right` figures and inline-floated blocks in a section stop floating and take the whole width (sidebars and boxes at 100%). This changes Android's online pages too. **Test:** `I8FindingsTests.testPhoneWidthFloatsTakeTheWidth` renders Renaissance's sidebar style, a right figure, a quote box and an inline-floated box at 393 pt, and the words after each run over 80% of the page's width. **Needs a GrangerCore release and a Pixel 6 look at Renaissance online.**
- [x] **G4. The app froze after search by meaning was installed.** Searching left the cursor blinking and nothing answering taps.
  - Cause found by the lead (sample of the stuck app, 100% CPU, 1.5 GB): `BestMatches.stream` runs `Ranking.preselect` → `LexicalScore`'s scorer on the main dispatcher. Kotlin/Native's `Regex` (look-behind, Unicode classes) was grinding through the passages there.
  - Fix in shared code:
    - The ranking runs off the main thread (`Dispatchers.Default`), on both phones.
    - `LexicalScore`'s matching stops depending on slow regexes on Kotlin/Native, with scores unchanged (`LexicalScoreTest`, `RankingTest`, the language-layer tests).
    - A UI test searches with the embedder in and taps during the search.
  - Done 2026-11-30 (40d56791).
    - **Cause, confirmed.** `LexicalScore`'s whole-word regex (`(?<![\p{L}\p{N}])word(?![\p{L}\p{N}])`, ignoring case) is fast on the JVM but grinds on Kotlin/Native. A new common test, `LexicalScoreSpeedTest` (40 passages, 318k characters, an English and a Spanish scorer), took **267,381 ms on the iPhone Simulator before** the fix and **58 ms after** (the JVM: 19 ms). `BestMatches.stream` ran the ranking in the collector's context: Search's `viewModelScope`, on the main thread on both phones. The embedder adds dense passages to the ranking.
    - **Fix (shared).** `WholeWord` does the match by hand. A word's character matches a text character or its fold (upper, then lower). A caseless one-character word matches only itself. The boundaries are `CharCategory` letters and numbers. A surrogate pair in the word, or right after a match, falls back to the regex. `LexicalScore` folds each passage once for all its words. `PackPassageFinder`'s cards (`mentions`) use it too, as they ran the same regex over every book and pack. `BestMatches` runs the ranking, the weights and the sentence picking on a `cpu` dispatcher (`Dispatchers.Default`), so neither phone's main thread does it.
    - **Scores unchanged.** `WholeWordTest` checks it against the JVM regex for every BMP character as a boundary and as a one-letter word with its case relatives, plus odd characters (Turkish i, the Kelvin sign, ſ, ß/ẞ, sigmas, ligatures, supplementary letters, lone surrogates) and 30,000 random words and texts. `LexicalScoreTest`, `LexicalScoreEsTest`, `RankingTest`, `KeywordsEsTest`, `LanguageLayerTest`, `BestMatchesTest` and the whole JVM suite pass unchanged, so Android's Search ranks as before.
    - **The rest of the path.** `Ranking.textKey` (one plain whitespace class) and `BestMatches.sentence` (`CitedQuote.sentences`, `Keywords.words`) are linear: 604 ms over the same 318k characters on Kotlin/Native, about 2 ms per real passage, now off the main thread. `MediaCardPassages` scores through `LexicalScore`, so it's fixed with it. `Rewrite`'s regexes run once per model reply (Ask, off), not per passage. Nothing else on the path uses look-behind.
    - **Tests.** `BestMatchesTest.theRankingRunsOffTheCallersThread` (the weight is asked on the `cpu` dispatcher's thread). `I8FindingsUITests.testMeaningSearchKeepsTheAppAnswering`: the test embedder (`-debugEmbedder`) and a vector file made at launch (`-debugVectorWords`). A meaning search is submitted, Home is tapped at once and answers, and Best matches come. The time from submit to Home selected was 3.2 s, nearly all XCTest's own typing and tap; Best matches finished at 8.6 s, the embedder's first load included.
    - **Needs a GrangerCore release; Android's code changed (the ranking dispatcher), so a Pixel 6 Search check.**
- [x] **G5. Search by meaning isn't fetched by itself.**
  - On Android the embedder follows the first search vectors (`EmbedderDownloads`). After an online-first start there are no vectors, so neither phone fetches it.
  - Check the iPhone matches Android. If so it's not a bug, and whether online-first should offer it joins the F4b question.
  - Checked 2026-11-30 (40d56791). **The rule matches, so it's not a bug as reported.** Both phones use the shared `EmbedderDownloads`, gated on search by meaning (`meaning.on`, Android's `meaningSearch`), and its marker keeps a removal in Models. An online-first start has no vectors, so neither phone fetches the embedder. Whether online-first should offer it joins F4b. **One wiring gap fixed:** Android re-runs the sidecars and the embedder when the catalog *or* the records change (`followVectors`). The iPhone re-ran them only on the records, against the raw catalog, so a catalog verified after the records waited for the next download to change something. `IosLibrary.startDownloads` now combines `catalogSource.state` (the catalog as built, Android's `forBuild` one) with the records. **Test:** the rule is held by `EmbedderDownloadsTest` (shared). The iPhone's wiring has no test of its own: it needs a live queue and the catalog, so it was checked by reading against Android's. Needs the GrangerCore release.

*Round 2 suites (2026-11-30, 40d56791):*
- **Simulator.** The full suite from an uninstalled app, core-local, on the builder's own Simulator, with every fixture: 135 tests. 130 passed, 5 skipped (the long M4B, the two speech spikes, and the two LibraryUITests that need the Alice EPUB), 0 failed. The trail test passed in the full run.
- **JVM.** `./gradlew test testAndroidHostTest jvmTest --continue`: 3957 tests from TEST-*.xml (3950 + 7 new), 0 failures, 143 skipped. `PlayerEngineTest.chapterChangeUpdatesTheTitleWithoutRepreparing` timed out once in the full run under load, and passed when `:core:player` ran again. It's a Robolectric looper wait, untouched here. `:app:assembleDebug` builds. `make_text_ids.py --check` and `make_licences.py --check` pass. No new words.
- **Shared Kotlin changed** (LexicalScore/WholeWord, BestMatches' dispatcher, PackPassageFinder's cards, online.css), so **a GrangerCore release is needed** before the next archive, and **Android's Search and an online Renaissance need a Pixel 6 check**.

*To the Library plan (F2):*
- [ ] **G6.** Granger reading editions are confusing as presented. Say what they are, or fold them in where they belong.
- [ ] **G7.** Keep on a 220 GB pack (Survivor Library) makes little sense. Most people would keep a few items, not the whole pack. Very large packs lead with browsing and keeping items, and the whole pack's Keep moves out of the way with its size.

*Found after round 2 (2026-12-01):*
- [x] **G8. Books "not found" after an update.** After Neal's Simulator update, most books in a Gutenberg collection showed "not found" until he downloaded the pack again.
  - Done 2026-12-01. **Cause (iPhone only):** both databases store absolute paths, and those include the app's container (`…/Containers/Data/Application/<UUID>/`). iOS gives the app a new container path on reinstalls and on App Store and TestFlight updates. The files move with it, but the stored paths still name the old one. Neal's Simulator (container 5E88FA73), read-only: `downloads.filePath` 8 of 12 rows under two older containers (voices, the knots pack, its sidecar, archive.org audio, the embedder); `books.filePath` 13 stale (Granger Classics under `Library/Application Support/granger/saved`, the knots pack's Nautilus PDFs, a reading edition). `packs`, `tracks` and covers had been rewritten already by their own rescans. No prefs or JSON file held a container path. The only guard was Plan I5 Task 6's `MovedContainer`, which found a book again only when its file was under today's Documents/Books, and only for `books`. `PackLibrary.archive` opens `packs.filePath` as stored, and the download records named files that, by their paths, weren't there.
  - **Fix (iPhone Kotlin, `shared/iosMain`):** `ContainerPaths` rewrites stored paths at launch, from `IosLibrary`'s first property, before Room opens either database. Every ordinary table's text columns in `library.db` and `downloads.db` are looked through, whatever the schema version (full-text tables and their shadow tables are skipped). Any path into the app's own folders under another container is pointed at today's. That covers plain paths, `file://` URIs and paths inside JSON, on a phone's or a Simulator's container. "Own folders" means anything under `Library/` and Documents' `Packs`, `Books`, `Music`, `models` and `.granger`. A path into another app's Documents (a folder picked in Files) is left alone. A marker (`.container-home` in the library folder) names the container last made right, so a launch in the same container costs one small file read. A database that fails is tried again next launch. Resolve on read too: `MovedContainer.rebase` (a book's open) tries the same rule first, so a stale row still opens if the launch rewrite missed it. **Why rewrite rather than store relative paths:** every reader of `filePath` (shared code on both phones) expects an absolute path, and Android's must not change. A rewrite at the one place both databases open fixes existing installs and future moves with no schema change and nothing on Android.
  - **Tests:** `I8FindingsTests.testContainerPathRule` covers the rule: an older UUID goes to today's for Library and Documents paths; today's (with or without `/private`), non-container paths and another app's Documents are untouched; also Simulator form, `file://` and JSON. `testContainerPathsAtLaunch` uses seeded databases: stale rows across tables and both databases are rewritten, an FTS table and another app's path are left, the marker stops the next launch, a further move rewrites again, and a fresh install creates nothing. `testBookAndPackOpenAfterTheContainerMoves` runs in the app: a pack and a book whose rows name an older container. The pack doesn't open, then opens after the rewrite without a refresh. The book opens at today's path, and from a stale row through resolve on read. Suites: the full iPhone suite from an uninstalled app, core-local, on the builder's Simulator: 138 tests, 133 passed, 5 skipped (round 2's five), 0 failed. `./gradlew test testAndroidHostTest jvmTest --continue` passed: 3957 tests, 0 failures, 143 skipped (JVM tasks up to date, as only `iosMain` changed). **Needs a GrangerCore release. Android unchanged** (iOS-only source set; commonMain untouched).
- [x] **G9.** Neal 2026-12-01: quantify how much search by meaning (EmbeddingGemma) improves Search over keywords alone, with a small query set run both ways.
  - Done 2026-12-03 on the Pixel 6 (`docs/search/sq-results-2026-11.md`, "Plan I8 G9"): Best @5 with meaning on vs off: everyday 65% vs 5%, phone questions 43% vs 17%; quotes and titles unchanged (98%, 41%). New set `tools/eval/sets/phone-everyday-20.json`; `search_score.py run --meaning-off`.

*Round 3 (Neal 2026-12-01). Pixel 6 debug 1829 (main 9e36d359); the phone had 1760 (32e4ea0d, 2026-11-22) before. G3 and G4 pass on the Pixel; audiobooks work on the iPhone.*
- [x] **G10. Online articles in plain white or black** on the Pixel 6, not Field's or Night's paper and ink.
  - Done 2026-12-01 (Android and shared; see the cause, which is not settled).
  - **What the range holds.** From 1760 to 1829 (69 commits) nothing on Android's online-page path changed except G3's phone-width `@media` block in `ONLINE_CSS` (40d56791). `OnlineWikipediaArchive.transform`, `ZimWebViewClient`, `ZimResolver`, `ReaderWebView` and `ReaderScreen` are untouched; the last reader change is I3's. So no commit in the range explains it.
  - **What was measured.** Six real Parsoid pages (Moon, Paris, Renaissance, Einstein, WWII, Python) were put through the real Kotlin `transform` (a throwaway jvm test) and rendered in headless Chrome with mobile emulation at 412 px, with and without the reader's padding (top 120, left 80 for the rail). With `online.css` they have Field's paper `rgb(243, 238, 228)` and ink `rgb(31, 24, 19)`, and Night's `rgb(18, 33, 30)` / `rgb(239, 228, 208)`. Without it they are transparent over the default canvas: white with black ink by day, black at night (the page declares `color-scheme: light dark`). That is exactly G10.
  - **Conclusion.** On the phone the stylesheet isn't in effect. The page links it as a second request (`https://zim.granger.invalid/_granger/online.css`, answered by `ZimWebViewClient.appAsset`). Why that stopped applying between the two builds isn't in the code: a System WebView update on the phone is the likeliest outside change. G3's "pass" on the Pixel doesn't show the stylesheet loaded. With the rail's padding the column is narrower than the sidebar's 22em, so Renaissance has no sliver even without it.
  - **Fix (both phones).** `ReaderPage.inlineStylesheet` puts the stylesheet inside an online page as it's served, in place of the link: Android in `ZimWebViewClient.patched`, the iPhone in `ZimSchemeHandler` (`GrangerCoreEntryAccess.inlineStylesheet`, only for pages whose bytes name it). Kept and saved pages, whose bytes hold the link, get today's stylesheet too. The `_granger/online.css` address still answers.
  - **If G10 persists on the Pixel after this,** the page shown isn't the prepared online page. Check over CDP (debug build): `document.getElementById('granger-online-css')` and `getComputedStyle(document.body).backgroundColor`.
  - **Tests:** `OnlineCommonTest.anOnlinePageCarriesItsStylesheet` (shared); `ZimWebViewClientTest.anOnlinePageIsServedWithItsStylesheetInside` (Robolectric); `I8FindingsTests.testOnlineArticleHasTheReadersColoursAndThePhonesWidth` (iPhone: a transformed page through the real scheme handler in a WKWebView 393 wide, Field's and Night's paper and ink, nothing wider than the page).
  - **The iPhone** hasn't shown G10 (Neal reported nothing there). Its test passes with the link too: WebKit loads it through the scheme handler.
- [x] **G11. Online articles scroll sideways** into blank space.
  - Done 2026-12-01, with G10: the same cause, and the same fix.
  - **Measured at 412 px.** With `online.css` (G3's block included), all six pages have `scrollWidth` 412, padded or not, so G3's block adds no overflow. Without it Moon is 1,009 px wide. What runs past the edge: the `timeline-wrapper` picture (1,000 px), `mw-halign-center` figures with `--mw-file-upright: 3.2` (800 px) and `3` (750 px), and the navbox table (774 px). `online.css` hides navboxes, caps pictures at 100 % and makes tables scroll in their own box.
  - **Tests:** as G10. The iPhone test includes a 1,000 px picture, a nowrap table and a 774 px navbox.
- [x] **G12. Full-screen reading left a blank band** at the top, behind where the mini-player and top bar had been.
  - Done 2026-12-01 (Android).
  - **Cause:** by design since U3c Decision 5 (2270771d, "Reading chrome slides away over the page"), not a regression. The page was padded for the top bar, which counts the mini-player (`ReaderTopBarInsets` holds `LocalShellOverlay`'s top), whether the chrome showed or not, so a toggle never re-laid out the page. With audio playing, the mini-player makes that band tall. Nothing in 1760..1829 touched it.
  - **Fix:** the top now follows the chrome: `pageTopPx` gives the bars' height while they show, and only the camera cutout's (`WindowInsets.displayCutout`) while they're away. On a page scrolled down, `chromePaddingScript` scrolls by the change, so the words in view stay still; at the page's top they move up into the space. That scroll is marked (`window.__grangerShift`), and the read-aloud scroll listener (`ReadAloudPage`, shared) subtracts it, so it neither moves the chrome nor counts as the hand's. The bottom is still kept while the bars are away.
  - **Tests:** `ReaderPageScriptTest.aChangedTopKeepsTheWordsInViewStill`, `fullScreenReadingTakesTheBarsSpace`; `ReaderScreenChromeTest.thePageTakesTheBarsSpaceInFullScreen` (was `thePageIsPaddedForTheBarsOnceNotPerToggle`); `theLinesStartClearOfTheRailWithTheChromeUpOrAway` now expects top 0 with the chrome away.
  - **The iPhone** has no band: its reader page `ignoresSafeArea` while the bars are hidden, so it re-lays out to the whole screen.
  - **Pixel check:** a toggle mid-article must not make the text jump. A scroll that hides the bars must not bring them straight back.
- [x] **G13. General jitter** on the Pixel 6 with 1829.
  - Looked into 2026-12-01: **nothing conclusive at the desk**, and no change made. The range's Android changes, read for work on the main thread, flows collected on Main, ticking state and work in composition:
    - Search moved to shared code (`SearchViewModel`, `SearchLines`; the field kept in Compose state through `ComposeSearchFieldText`).
    - `BestMatches` moved its ranking off the main thread (G4), which should help.
    - `rememberOpenable` on the topic page's Related, More in and time-card items (O7, 3b5de6b3). Each item subscribes to `reach.state`, and offline it starts a `produceState` read on IO per item. That is only offline.
    - Timeline's `canFetch` combine (O7).
    - The rail and History now read `namedPacks` (`OnlineSources.named`: names rebuilt per emission, cheap).
    - `OnlineLibrary.archive` now falls through to `other()` for an unknown id (cheap).
    - Home's downloads card filters the online index set (on IO).
    - `markInstall` at app start (one prefs read).
    - None ticks or runs heavy work on Main.
  - **Candidates for the lead to profile:** the system WebView version (also suspected in G10); scrolling an online article (G11's 1,000 px pictures and navboxes laid out with no stylesheet are costly, so G10/G11's fix may help); Search typing; the topic page offline.
  - **How:** `adb shell dumpsys gfxinfo app.granger framestats` on the same screens with 1760 and the new build, and a Perfetto trace of any one that stutters.
  - **New in this round:** G12's padding now changes once per toggle (a page re-layout plus one scroll), where it never changed before. Watch for it in the same check.
- [x] **G14. iPhone Outfitting:** the Get sizes looked wrong (85 KB, others tiny), and taps on Get, a domain or a source did nothing.
  - Done 2026-12-01 (iPhone).
  - **Cause:** the iPhone's Outfitting (I4 Task 8, `OutfittingScreen` in `ReadyOffline.swift`) didn't match Android's:
    - It added a Get button that Android doesn't have. The button showed the smallest single missing essential (`missingEssential.first`, sorted smallest first). For Literature that is a Granger Classics book, Ash Wednesday, at 84,612 bytes ("85 KB"). Other domains showed their smallest pack, not the essentials.
    - Its result was dropped and the report never reloaded, so nothing seemed to happen.
    - Domain and source rows had no actions, and gaps weren't shown.
    - The bridge also passed no books to the report (`readinessReport`, "books join in I5"), so a Classics book never counted as held.
  - **Android's behaviour,** now matched:
    - A domain row opens that domain's Kiwix packs (`SourceRoute(KIWIX, domain)`).
    - Gaps show under the domains, 3 then Show all. A domain with nothing yet and an older pack have See, which opens the same.
    - A source opens to its files: each file with its date and size (its search vectors included), its check, and Check and Download again.
    - There is no Get on this screen.
  - **Fix:**
    - The Get button is gone. The whole domain row opens `Route.source(kiwix, domain)`. Gaps are shown with See.
    - By source lists the sources Android lists (bytes, referenced only, or files), with Android's line, including "need attention".
    - A tap opens a source to its files. Check hashes a row's files in full (`fileHash`) and records the result in the ledger. Download again re-fetches the whole file of a one-file row, else only the damaged files.
    - The report reloads whenever the download ledger changes.
    - The shared `OutfittingFiles` builds the rows, as Android's `ReadinessViewModel.build` does (Android keeps its own for now). `IosLibrary` gains `outfittingFiles`, `checkOutfittingFile` and `repairOutfittingFile`, and its report counts the shelf's books.
    - The new words are Android's (Spanish from `values-es`), plus "Checking…" ("Comprobando…") in `ios-only-strings.json`.
  - **Tests:** `OutfittingFilesTest` (shared: a pack with its vectors is one row, a media item one row, a pack added by hand has no Check; the worst file decides; Download again takes only what's wrong; a full check's result counts). `I8FindingsUITests.testOutfittingTapsOpenWhatAndroidsDo` (no Get; a domain opens its packs; Kiwix opens to the pack added by hand).

*Round 3 suites (2026-12-01):* JVM `./gradlew test testAndroidHostTest jvmTest --continue`: 3963 tests, 0 failures, 143 skipped; `:app:assembleDebug` builds; `make_text_ids.py --check` passes. iPhone: I8FindingsTests (11) and the new Outfitting UI test pass core-local; the full suite from an uninstalled app was still running at hand-back (log in the builder's scratchpad, ios-full.log). First full iPhone run (uninstalled, core-local, 99BD10EF): 140 tests, 4 failures. (1) `LanguageTests.testAPluralBesideAnotherArgumentVariesTheWholeSentence`: G14's source line interpolated `Int(row.items)`, so the generator keyed it `%@ · %lld items` and dropped the `%@ · %d items` entry the test (and the old line) used; fixed by interpolating the Int32 as before. (2) `FeedbackUITests.testKnowledgeLanguageMovesSearchAndExploreToSpanish`, (3) `I8FindingsUITests.testHiddenBarsKeepAWayOut`, (4) `testTrailStepsGoBack`: all three pass alone with this round's code; each waited a fixed time on something fetched online (the article read before Home, the article's tap script, the subject's rooms from the index) and ran out late in the full run. The tests now wait for the content itself (the reader's words; rooms up to 120 s before revealing). Second full run started; see its log. Second full run (lead, 2026-12-01): 140 tests, 135 passed, 5 skipped, 0 failed. Merged + pushed 73437c37 with core ios-core-2026-12-01-2; Neal's Simulator updated.

*Lead's Pixel 6 check (2026-12-02, debug 1834, DB 18; System WebView 158.0.8127.51, updated 2026-11-24, after 1760):* Neal: G10/G11 pass in Night (Moon: Granger colours, no sideways scroll); G12 passes; G13's jitter (scrolling wiki articles) is gone. Frame stats for the session: 6,923 frames, 3.5% janky, p50 6 ms, p90 12 ms, p99 77 ms. G4 search passed on 1829.

**Found in the Pixel check:**
- [x] **G15. Kept Wikipedia pack pages don't follow Field.** Over CDP, Best 50,000 (`wikipedia_en_top_maxi`, a Vector-skin ZIM) shows Wikipedia's own stylesheets only, with no Granger CSS: body rgb(248,249,250), ink rgb(32,33,34). So Field shows Wikipedia's white, while Night looks right (probably the WebView's own darkening). Neal: everything in the app should follow the theme where it makes sense. Some people may want Wikipedia's own look, which could be offered as a reader setting. Night PDFs still never show reversed-colour images. Both phones; check iPhone pack pages too.
  - Done 2026-12-02 (both phones and shared). Neal's calls: the theme applies through real styling; pictures keep their colours; a reader setting, "Wikipedia's own look", off by default.
  - **Cause, Android:** nothing styled a pack's page. `ZimWebViewClient.patched` only put a stylesheet into online pages (G10). A kept pack page arrived with its own stylesheets, Wikipedia's Vector 2022 skin, whose ground is `--background-color-neutral-subtle` #F8F9FA. Night "looked right" for another reason than suspected: these pages carry `skin-theme-clientpref-os`, so in Night the skin switches to Wikipedia's own night (#101418 / #202122) and says `color-scheme: light dark`, which keeps algorithmic darkening away. That night is Wikipedia's, not Granger's, and it reverses pictures: on Best 50,000's Moon, 10 pictures inverted (its `.skin-invert` drawings and symbols).
  - **Cause, iPhone:** the same gap. `ZimSchemeHandler` styled only online pages, so a kept wiki page showed Wikipedia's white by day and Wikipedia's night (with the same reversed pictures) in Night. F7's paper ground never applied: the page has a ground of its own.
  - **The rule (shared `ReaderPage.isWikiPage`):** a page is themed when it is a MediaWiki article in mwoffliner's Vector 2022 page: `skin-vector-2022` on its `<body>` and `mw-parser-output` after it. Every Wikimedia pack in the catalog is built that way today (checked: Wikipedia en/es top, all, mini, nopic, 100, mathematics, climate; Wiktionary, Wikiquote, Wikivoyage), and so are the other wikis Kiwix scrapes with mwoffliner (Appropedia, WikEM, game wikis). Their colours come from the skin's design tokens, so setting the tokens themes the whole page safely, infoboxes, tables and templates included. Left alone: a pack's main page drawn by Kiwix (a gallery of its own); older wiki packs in mwoffliner's earlier page (westeros 2018 … zdoom 2023: not tested, so they keep today's behaviour); and every site with its own designed look (Stack Exchange, iFixit, LibreTexts, Gutenberg, DevDocs, WordPress sites, knots). Those keep today's Night: Android's algorithmic darkening, the iPhone's paper ground (F7).
  - **The styling:** `ReaderPage.prepare` (both phones; Android `ZimWebViewClient.patched`, iPhone `ZimSchemeHandler` through `GrangerCoreEntryAccess.prepare`, which decodes only pages whose bytes carry a marker) puts `<style id="granger-wiki-css">` at the end of a wiki page's head. `WIKI_CSS` sets the Vector tokens (`--background-color-base`, `-neutral-subtle`, `--color-base`, `--color-progressive`, `--border-color-base`…) to Field's or Night's paper, ink, lines, links and rail, `!important` so they hold over the skin's own night ones; says `color-scheme: light dark`; and puts pictures on Field's paper where the skin puts a white plate. `WIKI_FIT_CSS` (in both looks): pictures and videos no wider than the page (Renaissance has a 922 px picture inline: 947 px wide at 412 px without it); a sidebar or infobox table scrolls in its own box under 640 px (Pythagorean theorem's sidebar ran 3 px past the edge beside the rail); and in Night nothing is reversed (`.skin-invert`, `.skin-invert-image img` and formula images get `filter: none` on a Field-paper plate, and drawings stand on paper, as in `ONLINE_CSS`). The Vector chrome (header, menus, sticky header, TOC) isn't in mwoffliner's pages; the title bar and the ZIM footer (the licence line) stay.
  - **The setting:** "Wikipedia's own look" / "Aspecto propio de Wikipedia", off by default, with a line under it, in the wiki reader's Aa on both phones (Android `WikiTextSheet`, below the theme; iPhone `TextSizeSheet`, below the text size). Android keeps it in the shared `ReadingPrefs.wikiOwnLook` (`wiki_own_look`, beside the wiki text zoom); the iPhone in `AppSettings.wikiOwnLook` (beside its text scale). It is read as each page is served, and a change shows the page again (Android `reload()` on the same WebView; iPhone `reload()` after the handler's flag changes). With it on, a kept wiki page gets only `WIKI_FIT_CSS` (Wikipedia's white by day, its own night at night, pictures still never reversed), and an online page gets `ONLINE_CSS` in Wikipedia's palette (`ReaderPage.onlineCss(ownLook = true)`: #FFFFFF/#202122 by day, #101418/#EAECF0 at night; same layout and widths), since online pages carry no Wikipedia stylesheet of their own.
  - **Measured** (the real `ReaderPage.prepare` through a throwaway jvm test, rendered in headless Chrome with mobile emulation at 412 px, plain and with the reader's padding: top 120, left 80): Best 50,000's Moon, Renaissance and Paris, mathematics' Pythagorean theorem and Euler's identity, Spanish Wiktionary's casa, Spanish Best's Luna, a Stack Exchange question and a Gutenberg book, each in Field and Night, setting off and on (72 renders). Themed: body and text `rgb(243, 238, 228)` / `rgb(31, 24, 19)` in Field, `rgb(18, 33, 30)` / `rgb(239, 228, 208)` in Night; links #2E4A45 / #F0A35E. Own look: `rgb(248, 249, 250)` / `rgb(32, 33, 34)` by day, `rgb(32, 33, 34)` / `rgb(234, 236, 240)` at night. Every wiki page 412 px wide, padded or not; no picture reversed in any render (the unstyled Moon in Night: 10). The Stack Exchange and Gutenberg pages are byte for byte as before.
  - **Tests:** shared `WikiPackPageTest` (core/online: a Vector page gets `WIKI_CSS` after the skin's stylesheets, once; own look gets only the fit; the CSS's tokens, Field and Night, no `invert(`, the no-reversal and width rules; nine non-wiki pages untouched either way; an online page in Wikipedia's palette with the same layout) and `WikiOwnLookTest` (core/screens: off by default, stored as a boolean, read back, string form). Robolectric: `ZimWebViewClientTest.aKeptWikiPageIsServedInTheReadersColoursUnlessItsOwnLookIsOn` (the setting read per page; a Stack Exchange page untouched); `WikiTextSizeTest.aaTurnsWikipediasOwnLookOnAndShowsThePageAgain` (Aa's switch, saved, same WebView reloaded once). iPhone: `I8FindingsTests.testKeptWikiPageFollowsTheReadersTheme` (a real Vector page, Ray Charles from Kiwix's sample pack, through CoreKiwix and the real scheme handler in a 393-wide WKWebView: paper and ink in all four cases, its `.skin-invert` pictures not reversed, nothing wider than the phone; the pack's Kiwix main page served as it was); `I8FindingsUITests.testAaOffersWikipediasOwnLook` (off by default, on, page shown again, still on). New fixture: `wikipedia-ray-charles.zim` (26 MB, `wikipedia_en_ray-charles_mini_2026-10`, sha256 checked) in `test-fixtures.sh`, passed as `GRANGER_TEST_WIKIPEDIA` by `test.sh`.
  - **Not covered:** wiki packs in mwoffliner's earlier page (2018–2023: westeros, installgentoo, artofproblemsolving, evageeks, termux, mediawiki, zdoom, neos-wiki) keep their old look. If one reads badly, `isWikiPage` can widen once a pack is checked.
  - **Pixel check:** Best 50,000's Moon in Field (paper, not white; over CDP `document.getElementById('granger-wiki-css')` and `getComputedStyle(document.body).backgroundColor` = rgb(243, 238, 228)) and in Night (Granger's green, not #101418; the infobox's symbols and any drawing not inverted); Aa › Wikipedia's own look on: white by day, Wikipedia's night at night, and the page reloads at its place; a Stack Exchange or Gutenberg pack page unchanged in both themes; no sideways scroll on Renaissance.
  - **Suites (2026-12-02):** JVM `./gradlew test testAndroidHostTest jvmTest --continue`: 3971 tests (3963 + 8 new), 0 failures, 143 skipped; `:app:assembleDebug` builds; `make_text_ids.py --check` passes (the two new lines take their Spanish from `values-es`). iPhone, the full suite from an uninstalled app, core-local, on the builder's Simulator: 142 tests, 136 passed, 5 skipped (round 2's five), 1 failed: `AccessibilityTests.testEveryMainScreenIsDescribed`, on the day's spread article (Airplane), whose infobox photo the audit labelled with the words iOS reads off it ("UNITED....." on the fuselage). Not this change (`ONLINE_CSS` is byte for byte as before; the article is online). The audit now lists, not fails, any picture in the reader's page without an identifier (it already let bare ones pass); it passes alone. **Shared Kotlin changed** (`ReaderPage`, `ReadingPrefs`, `GrangerCoreEntry`), so **a GrangerCore release is needed** before the next archive.

**Neal's daily use, the system media control (Pixel 6, debug 1829, logged 2026-12-01 in another session):** the notification shade, lock screen and Quick Settings player for audiobooks, not Granger's own MiniPlayer.
- [x] **G16. The seek bar spans the whole book,** not the chapter (the session reported about 5.1 h in). While a book with chapters plays, the forwarding player in `core/player/.../PlaybackService.kt` (getCurrentPosition, getDuration, seekTo) should report and seek within the chapter. The engine already knows the chapters (`chapterSteps`).
  - Done 2026-12-02 (Android). **Cause:** `SessionPlayer` forwarded ExoPlayer's position and duration, which are the file's; a one-file book (an m4b) is one file, so the bar was the whole book. **Fix:** with a book of more than one chapter loaded, `SessionPlayer` reports position, content position, buffered position and percentage, and duration of the chapter playing (`PlayerEngine.chapterSpan`: the chapter's own length, else to the file's end, the in-app bar's rule), and `seekTo` from the system control goes through `engine.seekTo`, so it lands in that chapter. ExoPlayer's discontinuities reach the session with positions in their chapters, and each new chapter (or a book's load) is announced with a metadata event and an internal discontinuity: the platform session re-reads the duration only on a metadata, item or timeline change, and ExoPlayer says nothing when playback crosses a mark inside a file. The chapter title was already the session's title. One-chapter books and music keep the file's bar. Tests: `SystemControlTest` (position, duration, seeks from the player and a controller, uneven chapters, no-chapter book, music, a mark crossed while playing, a seek into another chapter).
- [x] **G17. No "back" button on the system control** (the session's custom actions are empty). Add one that calls `engine.skipBack()` with the Skip back setting (`PlayerSettingsKeys.SKIP_BACK_S`, default 30 s), so Neal's 30 s is the default and the setting still rules.
  - Done 2026-12-02 (Android). **Cause:** the session had no media button preferences, and its back slot showed previous chapter. **Fix:** `SkipBackButton` offers one button while a book is loaded: "Back 30 seconds" / "Retroceder 30 segundos" with the setting's seconds, and Media3's numbered back icon for 5, 10, 15 or 30 (a plain back arrow otherwise). It's a custom session command (`app.granger.player.SKIP_BACK`) given to trusted controllers in `LibraryCallback.onConnectAsync`; `onCustomCommand` calls `engine.skipBack()`. A change to Skip back relabels it at once. It sits in the overflow slot, so previous and next chapter keep their places (setting `SLOT_BACK` instead would put it where previous chapter is). Not offered for music or the voice. Tests: `SystemControlTest.backIsOfferedWhileABookIsLoadedAndFollowsTheSetting`, `theBackCommandSkipsBackBySetting`.
- [x] **G18. Tapping the control opens a white screen,** not Granger. Unconfirmed guess: `PlaybackService.sessionActivity()` uses `getLaunchIntentForPackage` with only NEW_TASK, which may stack a second MainActivity. Confirm on the phone first (`dumpsys activity activities` after a tap).
  - Fix in place 2026-12-02, **cause to confirm on the phone.** Reasoned cause: the session's tap was `getLaunchIntentForPackage` with only NEW_TASK. That intent carries the package as well as the component, so it doesn't match the launcher's intent that started the task; for a standard-mode root activity with a different intent, Android adds a new instance on top of the task rather than bringing it forward. The second MainActivity starts from scratch (no saved state: its launch decision, its own NavHost), which is the likely blank screen. **Fix (its own commit, to keep or revert):** `PlaybackService.Dependencies.openApp`, which the app sets to `MainActivity.openPlayerIntent` (the widget's: NEW_TASK, CLEAR_TOP, SINGLE_TOP, open the Player), so the running activity gets `onNewIntent` and shows the Player. launchMode unchanged. Check: `adb shell dumpsys activity activities | grep -E "Hist|app.granger"` after a tap shows one `app.granger/.MainActivity` in the task (before the fix: two).
- The same batch checks the iPhone's lock screen and Control Center player for each: a chapter-relative scrubber, a skip-back command using the setting, and a tap that opens Granger where it was.
  - Checked 2026-12-02: already right, no change. Scrubber: a book's elapsed time and duration are the chapter's (`IosPlayer.refresh`, shared/src/iosMain/.../IosPlayer.kt:999, `m.inChapter`; `VoiceCenter.updateNowPlaying`, ios/Granger/Sources/Voice/VoiceCenter.swift:258–259), and the scrubber's seek is within the chapter (`IosPlayer.seekTo`, :372). Back: `skipBackwardCommand` calls `hub.skipBack()` (VoiceCenter.swift:182), is on for books (:202) with `preferredIntervals` from Skip back (:204). A tap on the lock screen or Control Center player opens the app as it was (iOS's own).


*Both phones, needing a design round or a plan (Neal's calls). Neal 2026-11-29: the plan for F2 (with F4b, F9 and F10) lands **before** friends get the TestFlight build.*
- [ ] **F2. Library's nine shelves.**
  - Library lays out the nine shelves as the website describes. Explore stays one way to view all the Wikipedia and Kiwix packs; every pack can also be found on its shelf. Today many Kiwix packs on those shelves are hard to find in Explore.
  - Library and its shelves follow browse-before-keep, as the rest of the app now does: everything can be browsed before it's kept.
  - Wherever Keep is offered for an article, Keep the whole pack is offered beside it (Top 50,000, Mathematics, Physics…).
  - This changes the first design, which put books behind Library and Kiwix content behind Explore. Becomes its own plan, on both phones.
- [ ] **F4b. Online first run and the voice.** Skipping offline onboarding leaves no Granger voice. The first read aloud offers the Owl voice download. Check the rest of the online-first path for gaps of the same kind.
- [ ] **F9. Connections' cards without pictures** are all the same green. Give them colour, perhaps from the Granger collection colours.
*G19–G23 (the app pointing to what isn't kept yet): one small plan after Plan LB, **before friends** (Neal 2026-12-03).*
- [x] **G19. Online first run: no dictionary.** `Dictionary.choose` uses only an installed Wiktionary, so an online-only start has no in-app look-up. Use the online Wiktionary when none is kept, or offer to keep it. (Found by Plan LB's F4b walk; Neal 2026-12-02: on the list.)
  - Done 2026-12-04 (Plan GX, both phones, shared): with no Wiktionary kept and Granger online, Define opens the word's page on the online Wiktionary (main language's, at the book language's section) in a sheet over the book; offline it falls back to the phone's own dictionary. The first time, the sheet offers to keep the main language's Wiktionary with its size (`KeepOffers`, once). Search's Define card stays kept-only (call 4).
- [x] **G20. Online first run in Spanish: no voice offer.** The Owl is English only, so a Spanish online start is offered nothing. Offer a Spanish voice, or say plainly that the phone's voice is used. (Plan LB F4b walk; Neal 2026-12-02.)
  - Done 2026-12-04 (Plan GX): `StartOffers` takes the main knowledge language. A Spanish start is offered a catalog voice in Spanish when there is one; the catalog has none today, so the first read aloud says once, plainly, that the phone's own voice reads (with search by meaning offered where it runs).
- [x] **G21. Online first run: no offline map offered.** Nothing offers the region's map. Offer it, with its size, at a sensible moment (first Maps open, or Outfitting). (Plan LB F4b walk; Neal 2026-12-02.)
  - Done 2026-12-04 (Plan GX): the phone's country's map (onboarding's suggestion) is offered once, with its size, on the first visit to the Maps & places shelf or Outfitting; Keep or Not now, never again.
- [x] **G22. Online first run: medical reading needs signal.** Nothing suggests keeping WikiMed. Offer it once, with its size, e.g. on the first Medicine shelf or medical article. (Plan LB F4b walk; Neal 2026-12-02.)
  - Done 2026-12-04 (Plan GX): WikiMed in the main language (no pictures) is offered once, with its size, on the first Medicine shelf visit or the first article opened whose title reads as medical or whose pack is on the Medicine shelf.
- [x] **G23. Search doesn't point to the packs that would answer it.** When a search finds little in what's kept (G9's runs on the Pixel 6, 2026-12-03: most misses were in packs not on the phone: Spanish Wikipedia, WikEM, Wikivoyage, geography, chemistry), Search should say which packs would answer it, with their size, and offer to read them online or keep them. The catalog's subjects, topic records and shelves (Plan LB) can match a query to packs. (Neal 2026-12-03.)
  - Done 2026-12-04 (Plan GX): under fewer than three kept results, Search names up to three packs that would answer (`PackPointers`): WikiMed for a medical query; the lead pack for the top online hit's topic-record subjects (health, places, languages, food); packs whose names or shelves the query's words name; the language's Wikipedia when none of it is kept (Spanish for a clearly Spanish query). Each with its size, Read online (Kiwix's online library), Keep, and ✕ (remembered per pack). Suites: JVM 4045/0 failures, iPhone 152 (147 passed, 5 skipped), make_text_ids clean.
- [ ] **F10. Wander** feels less interesting than before and overlaps Connections. Android's isn't much better. Noted for a design look; nothing changes yet.

*Content (its own session):*
- [ ] **F3. Missing major works.** Plato's Critias and Timaeus at least. An audit of significant works missing across the Classics collections.

### Task 2: The builds and the script
- [x] The Friends configuration and its extras flag; every UI-test hook behind `#if DEBUG` (call 7); a unit test of each configuration's extras.
- [x] `ITSAppUsesNonExemptEncryption` false for the app and the widget.
- [x] Versioning (call 6); `tools/ios/archive.sh --config … [--upload]`.
- [x] A Friends build and a Release build each run in the Simulator: walk the main screens by hand, and check that a launch hook does nothing. Note the size and launch time beside the Debug build's.

  - Done 2026-11-23 (e242e6ed, with Task 4). What it is:
    - **Configurations.** project.yml: Debug (`DEBUG FRIENDS`, -Onone), Friends (`FRIENDS`, Release's -O whole-module), Release (neither). `BuildExtras.swift` names them. The 25 hook reads (`forKey: "debug…"` / `"resetData"`) were all behind `#if DEBUG` but one: `-debugReportSheet`'s read in `RootView`, now guarded. `BuildExtrasTests` (4): this run is Debug with both; the committed project's conditions and optimisation per configuration; `ITSAppUsesNonExemptEncryption` NO for app and widget in all three and the mic's reason only in Debug and Friends; a source scan that every hook read is inside `#if DEBUG` and every testers' extra (`DeviceCheckRun`, `DeviceCheckScreen`, `SpeechCheck`, `SpokenPhrase`, `MetricKitCounts`) inside `#if FRIENDS`. The Report sheet stays a Debug hook only: Ask is off, so a friends' build has nothing to open it from.
    - **Version.** `MARKETING_VERSION`/`CURRENT_PROJECT_VERSION` moved out of the targets into `Config.xcconfig` (0.1 / 1), and both Info.plists read them. `tools/ios/archive.sh --config Friends|Release [--upload]` writes `build/ios-archive/Version.xcconfig` (0.1.<`git rev-list --count HEAD`>, as Android's build.gradle.kts) and passes it with `-xcconfig`; the committed files never change. It fails clearly with no `ios/Local.xcconfig`, no team, the example team, `GRANGER_CORE_LOCAL=1`, no pinned release, or Kotlin under `core/`/`shared/` changed since the pin commit; notes a dirty tree or a HEAD off origin/main. Upload: `~/.config/granger/appstoreconnect.properties` (`keyId=`, `issuerId=`) and `AuthKey_<keyId>.p8`, through `xcodebuild -exportArchive` with `destination upload` and `-authenticationKey…`; without them it exports and prints Organizer's steps. Each failure path was run; a real signed archive and upload couldn't be (no team here).
    - **Found by the script:** main's pinned core (ios-core-2026-11-23, pinned at 36e3bb22) predates O7's Kotlin (31c660a9, d6de028d, ff3cdb6e), so **a GrangerCore release is needed before the first archive** (Task 5 / Task 6).
    - **Simulator walk** (a temporary XCUITest, not committed, over each build installed as its own bundle id): Home, Explore, Library, Listen, Home again, Settings › About, Search, and the Device check. `-debugOpen en:Moon` opens Moon in Debug and does nothing in Friends and Release; the About shows "Friends build 0.1" and the Device check row in Friends, neither in Release. `strings` on the binaries: no `debugOpen`/`resetData` in Friends or Release; the Device check's text in Friends only. An unsigned device archive of Friends (`generic/platform=iOS`, `CODE_SIGNING_ALLOWED=NO`) builds: its app is 140 MB, the device size before App Store thinning.
    - **Size and launch** (Simulator .app, iPhone 17, iOS 27.0): Debug 224 MB (executable split into a debug dylib), Friends 200.6 MB, Release 200.3 MB (Friends +0.3 MB for the extras). `XCTApplicationLaunchMetric`, 5 launches each: Debug 2.94 s, Friends 2.94 s, Release 2.94 s (±1 %). The Simulator's figure is dominated by XCTest's launch handling, not the build; the phone's launch time comes from the friend's round.

### Task 3: The licence text
- [x] The commit authors check (call 2).
- [x] `LICENSE-APPSTORE.md` with the §7 wording Neal approves. The README and the licences screen point to it, and `make_licences.py --check` still passes.

  - Done 2026-11-23 (5038b994). Authors on main (1,810 commits): all Neal, as nealt900@gmail.com up to 2026-11-16 (1,375) and the noreply address since (435); every co-author trailer is the coding agent (noreply@anthropic.com); nobody else. `LICENSE-APPSTORE.md` holds call 2's wording as written; the root README's licence line, `ios/README.md` (new Licence section) and the licences screen's Granger note (in place of the placeholder) point to it. `make_licences.py --check` passes (36 entries).

### Task 4: The Device check and the checklist
- [x] Settings › About › Device check in the Friends build (call 5): each measurement, Send report into Send feedback, and words in English and Spanish through `ios-only-strings.json`.
- [x] The speech check runs on a spoken file and on a live phrase (call 4). In the Simulator it says "no recognizer on this phone", which is the result the Simulator gives today.
- [x] `ios/DEVICE-CHECKS.md`, English and Spanish, with numbered steps.
- [x] UI tests: the Device check runs in the Simulator, its report reaches the feedback text, and it doesn't exist in a Release build.

  - Done 2026-11-23 (e242e6ed). What it is:
    - **The screen** (`Sources/DeviceCheck/`, wholly `#if FRIENDS`, so Debug and Friends): Run check, Say a title, the report, Send report. Settings' About gets the row and the "Friends build 0.1.N" line ("Debug build" in Debug).
    - **The report**, English for the developers (like the crash files; `SpeechCheck.swift` and `DeviceCheckRun.swift` are skipped by the words lint for that reason): Phone (build and configuration, model, iOS, free space, thermal state, low power); Memory (physical memory, whether search by meaning is allowed, footprint, `os_proc_available_memory`); Speech (SpeechTranscriber available, permission, then for English and Spanish a phrase the system voice speaks to a file, en-US / es-MX voice, heard by SpeechAnalyzer with the locale `RecognizerTags` picks from the phone's installed and supported locales, matched by `SpokenTitleMatcher`, with the score, a PASS/FAIL and each step's time; the live phrase in the app's language after Say a title, asking for the mic only once a recognizer prepared); Search by meaning (model load via `warmBest`, a first and a later `bestResult` with embed/dense/keyword times, footprint at each step, then the model released; a hint when nothing went by meaning); Music library (access, song count, of the first 8: opened by `AVAudioFile`, failed with error domain and code, protected, cloud-only, no file; never a title); App group (folder there, a probe snapshot written and read back, the widget's snapshot state, the group defaults shared, Local only); MetricKit (past payloads now, and diagnostics and metrics delivered since install, counted in friends' builds by `MetricKitCounts`).
    - **Send feedback.** Send report opens Send feedback with the report appended to the email's text and the line "The Device check report (no titles or searches)" in what it includes; Settings' Send feedback carries the last report run.
    - **Words** in English and Spanish through `ios-only-strings.json` (14 strings, and the mic and speech-recognition reasons in `infoPlist`, only in the Debug and Friends Info.plists). `make_text_ids.py --check` passes.
    - **Simulator result:** "no recognizer on this phone (Model not available)" for both languages, in well under a second after the first run; the spoken file itself is made (`testTheSystemVoiceSpeaksIntoAFile`). `SpokenPhrase` moved from the tests into the app and became async (the old one blocked on a semaphore the synthesizer's callbacks might need).
    - **`ios/DEVICE-CHECKS.md`:** 12 numbered steps in English and Spanish (the Device check, remote buttons, headphones out, a call, the widget, the Control Center control, downloads locked and swiped away, LibriVox and archive.org, the Music library, CarPlay, anything else), "skipped"/"omitido" for steps a tester can't do; paths checked against the app's labels.
    - **Tests:** `DeviceCheckUITests` (Settings › About shows the build line, Run check gives every part with the Simulator's speech result, the app group round trip ok and the live phrase untried, Send report → Write email holds the usual facts and the report); `SpeechSpikeTests.testDeviceCheckSpeechOnASpokenFile` (passes on a phone, says no recognizer here) and `testTheSystemVoiceSpeaksIntoAFile`; absence from Release is `BuildExtrasTests` plus the Release walk.
    - **Suites (Tasks 2–4):** the full Simulator suite from an uninstalled app, core-local, every fixture: 118 tests, 114 passed, 3 skipped (long M4B, the two speech spikes), 1 failed: `SmokeTests.testGetMoreDownloadPauseResume`, where the live download finished between the pause button showing and the tap; it passed alone on a rerun. No Kotlin changed, so no JVM run and no core release for these tasks (but see Task 2: main already needs one for O7).
    - **Not verifiable here:** everything on a real phone (the recognizer, the live phrase and the mic prompt, Music URLs, MetricKit deliveries, the group container on a signed build, meaning-search speed); that's round 1. Whether SpeechAnalyzer also wants the speech-recognition permission isn't known; the check asks for it only after a recognizer prepares, so the first round answers it.

### Task 5: I8a check and merge
- [x] The Simulator suite from an uninstalled app, and the JVM suite.
- [ ] Merge, push, and a GrangerCore release if the core changed.

    **Suites (2026-12-23, main cfeacff1, core-local, every fixture):** JVM 4414 tests, 0 failures, 145 skipped.
    Simulator 168 tests, 3 skipped (long M4B, the two speech spikes), 1 failed:
    `AccessibilityTests.testEveryMainScreenIsDescribed`, where Home went from the index card to the timeline during
    the audit. It passed alone, and the test now waits for the timeline. I8a's code is on main. The core has moved
    since `ios-core-2026-12-15`, so a release is still needed before an archive.

## I8b: TestFlight and the remote friend

### Task 6: App Store Connect and the first upload
- [ ] Neal:
  - the app record under AETHERBOUND LLC;
  - the API key;
  - the answers from call 8;
  - the remote friend added as an internal tester.
- [ ] `archive.sh --config Friends --upload`. The upload's privacy report (ITMS-91053) is read and anything it lists is fixed.
- [ ] The friend installs from TestFlight and walks the first run with a Wikipedia download.

### Task 7: Round 1 on the friend's phone
- [ ] The Device check report and the checklist come back. Each result is logged here, and each failure is fixed or becomes an open row with its reason:
  - the speech check;
  - meaning-search speed and memory;
  - Music library playability;
  - the app group;
  - remote buttons and calls;
  - the widget and the control;
  - downloads with the screen locked;
  - live LibriVox and archive.org.
- [ ] If Music library songs don't open, export them to a file before playing.
- [ ] MetricKit: the friend sends the Device check again a day or more later, to see whether a real payload arrived and reached the crash log.
- [ ] CarPlay in Xcode's CarPlay window on the Mac (call 9).

### Task 8: The mic, and round 2
- [ ] If round 1's speech check passed, build the mic (call 4) with UI tests on the Simulator up to the mic button.
- [ ] The next Friends build goes up with round 1's fixes. The friend checks the mic in English and Spanish, and anything round 1 left.

### Task 9: I8b check and merge
- [ ] The Simulator and JVM suites.
- [ ] The parity rows that said I8 are ticked, ≈ or — with reasons, naming the round and the phone (model, iOS version) that showed each.
- [ ] Merge and push.

## I8c: friends

### Task 10: The notes and the external group
- [ ] `ios/HANDOFF.md` for developer friends, and `ios/TESTFLIGHT.md` with the install guide (call 10).
- [ ] The external group with a public link. The build goes to Beta App Review with call 8's notes.
- [ ] When call 1's conditions are met, Neal shares the link and the guide.
- [ ] Findings from friends and family are logged here as they come. Each one is fixed here, with a new Friends build, or starts a fix plan.

## Order and size

- **Starts now, without Neal:** Tasks 2, 3 and 4.
- **Task 1** follows Neal's findings.
- **Task 6** needs about an hour of Neal's time in App Store Connect.
- **Each remote round** takes about a day: upload, the friend's time, the report.
- **The biggest unknowns:**
  - whether SpeechAnalyzer works with the matcher;
  - whether the Music library's URLs open;
  - how quickly the remote friend can do a round;
  - how long Beta App Review takes.

**Not in I8:** the App Store listing, its screenshots and review; the licence question for the App Store (call 1); Ogg Vorbis (libvorbis waits on Neal); skip silence for audiobooks (later, I6 call 10).
