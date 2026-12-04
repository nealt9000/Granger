# Plan GX: pointing to what isn't kept (G19–G23)

**Goal.** An online-first start, or any phone missing a pack, is pointed at what would help: the dictionary works online and offers Wiktionary, a Spanish start hears plainly about its voice, the region's map and WikiMed are each offered once, and Search names the packs that would answer it. Plan I8's G19–G23, before friends (Neal 2026-12-03). Built on `g19-g23` from `i8-friends` (Plan LB in), alongside Plan LB2; both phones, shared logic in commonMain.

## Where things stand

- **G19, the dictionary.** `Dictionary.choose(packs, hasProcessTextHandler)` (core/screens `ebook/Dictionary.kt`) returns a kept `wiktionary_*` pack, else the phone's dictionary (Android ACTION_PROCESS_TEXT, iPhone `UIReferenceLibraryViewController`), else None. Nothing reads Wiktionary online; Granger's online reading is Wikipedia only (`OnlineWikipediaArchive`, `WikimediaClient` on `*.wikipedia.org`). Callers: Android `GrangerNavHost` (`produceState<DictionaryChoice>`, then `EbookReaderScreen.define`), iPhone `BookReaderModel.define` through `IosLibrary.dictionaryChoice`. Search's Define card reads kept Wiktionary only.
- **G20, the voice.** `StartOffers` (core/screens `voice/StartOffers.kt`, Plan LB F4b) offers the Owl (`vits-piper-en_GB-granger_owl-medium`) on the first read aloud with a phone voice, whatever the language. The catalog's four voices are all English (en-US, en-GB); there is no Spanish voice.
- **G21, the map.** Onboarding's region step suggests the phone's country's map (`OnboardingModel.regions` + `suggestedRegion`, with `REGION_ALIASES`), but only the offline start reaches it. Nothing offers a map after an online start.
- **G22, WikiMed.** Nothing offers it. WikiMed is `wikipedia_en_medicine_nopic` (1.0 GB, featured) and `wikipedia_es_medicine_nopic` (171 MB). Medicine is shelf `medicine` (`LibraryShelves.MEDICINE`). The opened articles are in the shared `ReadingSessions.history` on both phones. `Medical.looksMedical` already reads a query as medical (Plan SQ).
- **G23, Search.** `SearchViewModel` (shared) shows kept titles, articles, books, Best matches and Wikipedia online. When little is kept it says nothing of the packs that would answer. The catalog gives a pack its shelf (`domain`, all 994 packs), Explore subjects (`subjects`, 56 packs, mostly books) and a set or subject (`setId`, `subjectOf`: WikiMed and Chemistry are subjects of `wikipedia_en`). Topic records (`records`, Plan O6) hold an article's subjects by QID; `WikimediaClient.summaries` gives a title's QID.

## Design

One shared engine, **`KeepOffers`** (core/screens `offers/KeepOffers.kt`), makes G19, G21 and G22's offers. Each offer is one pack with its title and size, made once: `KeepOfferPrefs` records each kind (Android SharedPreferences `keep_offers`, iPhone UserDefaults `gx.offered.<kind>`) the moment the offer is answered, Keep or Not now. An offer is never made for a pack that's kept or coming, nor while the catalog hasn't loaded. Keep enqueues the pack like any Keep (download volume, Wi-Fi only setting).

- **G19.** `Dictionary.choose` gains `online`: with no Wiktionary kept and Granger online (Reach: signal, Local only off), Define opens the word's page on the online Wiktionary (`DictionaryChoice.Online(url)`): the main knowledge language's Wiktionary (`en.m.wiktionary.org/wiki/<word>`, `es.m.wiktionary.org`), at the book language's section (Plan L3's anchor). Offline it falls back to the phone's dictionary as today. The page shows in a sheet in the app (Android a WebView dialog, iPhone a `WKWebView` sheet). The first time, the sheet carries the offer: "Keep Wiktionary to look words up without signal" with the pack's size, Keep and Not now (`KeepOffers.DICTIONARY`).
- **G20.** `StartOffers` takes the main knowledge language. For Spanish it offers a catalog voice in Spanish (a Granger voice first) when there is one. When there's none it says so once, plainly: "Granger has no Spanish voice yet, so the phone's own voice reads aloud", with OK, plus the search-by-meaning model where that runs. English keeps the Owl offer.
- **G21.** The phone's country's map (`OnboardingModel.suggestedRegion`) is offered once, the first time the Maps & places shelf or Outfitting opens. Those are the moments someone thinks about places and what's kept. The size is said (the US map is 16.6 GB). No map for an unknown country.
- **G22.** WikiMed in the main knowledge language (the featured `nopic`, else the smallest medicine slice) is offered once: on the first Medicine shelf visit, or on the first article opened whose title reads as medical (`Medical.looksMedical`) or whose pack is on the Medicine shelf.
- **G23.** A shared **`PackPointers`** names up to three packs that would answer a search when little was found in what's kept: fewer than three kept results across titles, articles, books and Best matches, counting none from Wikipedia online. The packs are matched from what's not kept or coming, in the main language (or many). In order:
  1. a medical query → the Medicine shelf's WikiMed;
  2. the subjects that the top online hit's topic record names, through the record read online (title → QID → record): `health` → WikiMed, `places` → Wikivoyage, `languages` → Wiktionary, `food` → the Food shelf's smallest featured pack;
  3. a query word naming a subject, a shelf or a pack (subjects' and shelves' names in English and Spanish, pack titles and the subject packs' names: "chemistry" → Wikipedia Chemistry);
  4. the main language's Wikipedia (its default slice) when no Wikipedia in that language is kept.

  Each pointer shows its title and size, with **Read online** (Kiwix's online library, as the shelf's Look online does) and **Keep**, plus an ✕. ✕ is remembered per pack and never pointed at again; Keep queues it. Pointers sit under the results on both phones.

## Builder's calls (decided; Neal can overrule any)

1. **G19's online dictionary opens Wiktionary's mobile page in a sheet in the app,** not a Granger-rendered page: the plain option, with no new online source to build. *Alternative:* an `OnlineWiktionaryArchive` like Wikipedia's, in the reader (a day's work).
2. **Online Wiktionary comes before the phone's own dictionary;** the phone's is the offline fallback. That follows online-by-default (Plan O).
3. **The Wiktionary offered is the main language's featured one:** English 9.2 GB, Spanish 655 MB, with the size said. *Alternative:* Simple English Wiktionary (31 MB) for English.
4. **Search's Define card stays kept-only.** Wikipedia online already answers in Search.
5. **G20 uses the main knowledge language** as "a Spanish start". With no Spanish voice it says so once, and offers search by meaning if that applies.
6. **G21's moment** is the first visit to the Maps & places shelf or Outfitting, whichever comes first. *Alternative:* a Home card.
7. **G22's WikiMed is `nopic`** (1.0 GB English, 171 MB Spanish), the featured default.
8. **G23's "little" is fewer than three kept results.** It names at most three packs; Read online is Kiwix's online library; ✕ is remembered per pack.
9. **G23's topic-record step** costs one summaries call and one record read for the top online hit, only when the threshold is met and Granger is online. Without signal, steps 1, 3 and 4 still answer. Only subjects with a clear lead pack point anywhere (health, places, languages, food). Broad ones (science, history…) don't name an arbitrary pack; the word step catches "chemistry" and the like.
10. **Offers show as a dialog** over the screen that raised them (as F4b's voice offer does), except G19's, which sits in the dictionary sheet.
11. **LB2's files.** The shelf hook is one line where each phone's shelf route opens (Android `GrangerNavHost`, iPhone the shelf destination in `GrangerApp.swift`), not in `Shelves.kt` or `ShelfScreen.swift`. New Swift goes into existing files (`GrangerApp.swift`, `SearchScreen.swift`, `BookReaderScreen.swift`, `SearchExtrasUITests.swift`), so the Xcode project file doesn't change. New Android words are in their own `strings_offers.xml`.
12. **Offers stay out of other tests.** `CleanData.args` marks the three offers answered, as F4b's voice offer is; Plan GX's own UITests use `CleanData.argsWithOffers`.
13. **The iPhone's region** comes from Swift (`Locale.current.region`) into `IosLibrary.gxCountryCode`.

## Tasks

1. [x] Shared: `KeepOffers`, `PackPointers`, `Dictionary` online, `StartOffers` language; commonTest.
2. [x] Android: Define sheet + offer, offer dialog, shelf/Outfitting/history hooks, Search pointers, strings (en + es); Robolectric.
3. [x] iPhone: the same; XCUITests.
4. [x] Suites, make_text_ids, I8 ticks.

Done 2026-12-04 on `g19-g23`: JVM 4045 tests, 0 failures (143 skipped); `:app:assembleDebug` OK; iPhone full run 152 tests, 147 passed, 5 skipped, 0 failed (3 new in `PointingUITests`); `make_text_ids.py --check` clean.
