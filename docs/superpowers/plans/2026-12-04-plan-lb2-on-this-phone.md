# Plan LB2: On this phone, and Get more (both phones)

**Goal.** The Library has two sides: **On this phone**, which shows only what's kept, shelf by shelf; and **Get more**, the ten Plan LB shelves where you browse online and keep things. Lands with Plan LB, before friends get the TestFlight build. LB isn't pushed until LB2 passes, so friends never see the in-between Library.

**From:** Neal's Simulator check of LB, 2026-12-03:
- Every collection is confusing next to the shelves.
- You can't easily tell what's on the phone and what's only on the shelves.
- LibreTexts K-12 opens as a site and doesn't feed Continue or Collections.
- Explore's Keep doesn't show the whole pack.

**Design:** Neal picked B on the canvas (https://claude.ai/artifact/8juyMvGLQUUYFbumGhkrwj, row "Plan LB2"), 2026-12-04. Boards:
- B, the two sides;
- D, a shelf on this phone;
- E, Keep with the whole pack in view.

## Where things stand (code survey 2026-12-03)

**Library today, both phones, over the shared `LibraryModel`.** Top to bottom:
- header: Search, Downloads, + Get more, More;
- Reading now (books only, from `book_positions` via `ReadingShelf`);
- the ten shelf tiles (LB);
- Collections: the books kind as stacks; other kinds as rows;
- Finished;
- Every collection (online only);
- Outfitting footer.

**Every collection** is `SourceViewModel(CatalogScope.BOOKS)` grouped by the catalog's `shelf` field (literature, children, manuals, learning, other). Nothing is reachable only from it, because Get more › Books by kind is the same view. The ten shelves miss three things it has:
- **book sets**, i.e. `catalog.setBooks` that aren't reading editions (African Storybook, for example);
- **Granger books with no `domain`**;
- **the folded Gutenberg entry.** The shelves list the Gutenberg packs one by one instead.

**Pack pages (website-style ZIMs such as LibreTexts):**
- **Android** records them in `reading_tabs`, `history` and `reading_positions`, and Home Continue shows them (`HomeViewModel.continueCards`, which skips a pack's main page and index pages). Library's Reading now doesn't show them.
- **iPhone** records them nowhere. `ReaderScreen.swift` records only when `pack == nil`. `RecentStore` has no pack field. Home Continue assumes Wikipedia. `IosLibrary` exposes no reading sessions and no pack positions. This is a parity gap.

**What's local:**
- installed packs (`Library.packs`);
- books (`Bookshelf.books`; `sourceRef` is a catalog id, a sha, an archive.org id or `<zimId>/<path>`);
- kept articles (`kept_articles`);
- audiobooks and music (Shelves media types, shown in Listen).

Matching an installed pack to its catalog entry by zimUuid, then zimName, already exists in several places:
- `installedEntry` (BrowseViewModel);
- `FeedScope.familyOf`;
- `ReadinessModel`;
- `IosLibrary` `yourSources.domainOf`.

`LibraryShelves.shelfOf(PackEntry)` then gives the shelf. Nothing yet files a local item to a shelf.

**Keep:**
- **Android:** `KeepButton` (online/Marks.kt) is a bare `OutlinedButton` in a FlowRow.
- **iPhone:** `KeepButton` (Library/Marks.swift) is already a VStack. The whole pack shows only in the choices after a tap.

## Design

1. **Two sides** under the Library title: a segmented switch, **On this phone | Get more**. The header keeps Search and Downloads, and More keeps Outfitting and Import. The + Get more button goes, because Get more is now a side.
2. **On this phone:**
   - **Continue:** books and pack pages together, most recent first. A large card, then smaller ones, as Reading now does today.
   - **By shelf:** a tile for each of the ten shelves where something is kept, in the shelves' order. Each tile shows what's there in words ("2 packs · 2 articles") and its size. Total size beside the heading.
   - **Your files:** imports and My books, after the shelves.
   - **Finished.**
   - Collections that aren't books (Video, a kind the user made) stay as rows here.
   - Outfitting footer.
3. **A shelf, on this phone** (board D). The shelf's name and tint, its counts and size, then:
   - Packs (with Continue's line where one is being read);
   - Books and collections (Classics, Gutenberg, book packs, sets);
   - Kept articles.
   - Last, "More on this shelf": that shelf's Get more screen.
4. **Get more:** the ten shelf tiles as LB has them, with "1 here" on a tile where something is kept. At the bottom, a line to **Everything by kind**, which is today's Get more screen (Books by kind, the full Kiwix list, voices and the rest).
5. **Every collection goes.** Book sets join their subject's shelf. Granger books with no domain fall back the way packs do (call 5).
6. **Keep, with the whole pack in view** (board E). On the topic page and the broad topic spread, a line under Keep: "or keep all of ⟨pack⟩ · ⟨size⟩". Tapping the line keeps the pack, asking first over 20 GB as now. Tapping Keep keeps the article. The reader's Keep menu already lists both.
7. **Pack pages count:**
   - **Android:** Library's Continue reads the same tabs and history that Home Continue uses, with the same skips.
   - **iPhone:** records pack pages through the shared `RoomReadingSessions` and pack positions, exposed through `IosLibrary`. A pack page then reopens where you left it, shows in History, and appears in Home Continue and Library Continue as on Android.

## Builder's calls (defaults; Neal can overrule any)

1. **Which side opens.** The side you were last on. On the first open, On this phone if anything is kept, else Get more.
2. **What counts as on this phone:**
   - installed packs, books and kept articles do;
   - audiobooks and music stay in Listen;
   - voices, models and the search index stay in Outfitting.
   - Saved-for-now articles (○) don't count, because they're a cache, not kept.
3. **Which shelf an item goes on:**
   - **A pack:** its catalog entry's shelf. A pack not in the catalog (sideloaded) goes to Your files.
   - **A book:** its catalog domain, or its edition's shelf. Classics go to Literature. Imports and archive.org texts go to Your files.
   - **A kept article:** the shelf of its pack. Wikipedia articles go to General reference.
4. **Continue** holds up to 8. A book drops out once finished. A pack page drops out when it's the pack's main page or an index page (Home's rule).
5. **Granger books with no domain, and book sets with none:** Literature when the catalog's `shelf` is literature or children; Science & math for learning; Making for manuals; otherwise Games & hobbies, as untagged packs do.
6. **Home Continue on the iPhone** shows pack pages with the pack's name instead of "Wikipedia".
7. **LibreTexts as bookshelves** (one book per textbook, with chapters and progress) is not in LB2. It's catalog work across 13 packs and goes on the list as LB3. In LB2, LibreTexts pages count toward Continue, and the pack shows on Science & math under On this phone.
8. **Spanish:** every new line in English and Spanish. Both sides work at large text sizes and with TalkBack/VoiceOver.

## Tasks

1. [x] **Design round:** boards A–E on the canvas. Neal picked B (2026-12-04).
2. [ ] **Shared model:**
   - `OnThisPhone`: local packs, books and kept articles filed to shelves (call 3), with counts and sizes;
   - the Continue list, books and pack pages (call 4);
   - book sets and undomained books on the shelves (call 5);
   - remove Every collection;
   - the last side opened (call 1).
   - commonTest.
3. [ ] **Android:**
   - the two sides;
   - On this phone and its shelf screen;
   - Get more's "here" counts and the Everything by kind line;
   - the Keep line;
   - Continue from tabs and history.
   - Robolectric and Compose tests.
4. [ ] **iPhone:**
   - the same screens;
   - pack pages recorded (positions, history, Home Continue);
   - the Keep line.
   - XCUITests on the builder's Simulator only.
5. [ ] **Check and merge:**
   - the full JVM and iPhone suites;
   - `make_text_ids.py --check`;
   - a Pixel 6 debug walkthrough;
   - Neal's Simulator and Pixel round.
   - Then push LB and LB2 together, release the GrangerCore, and publish the signed catalog.
