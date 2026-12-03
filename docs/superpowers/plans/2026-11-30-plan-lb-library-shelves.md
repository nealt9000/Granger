# Plan LB: Library's shelves (both phones)

**Goal.** Library lays out the website's nine shelves. Every pack is found on its shelf, browsed before it's kept, and kept whole or item by item. Lands before friends get the TestFlight build (Neal 2026-11-29).

**Holds:** I8 findings F2, F4b, F9, F10, G6, G7. Both Android and iPhone, shared logic in commonMain.

## Where things stand

- **The website's nine shelves** come from `granger-site/build.py` `SHELVES`:
  1. Medicine & first aid
  2. Food, water & survival
  3. Making, repair & engineering
  4. Science & math
  5. Technology & computing
  6. Maps, places & travel
  7. General reference
  8. Literature, music & the arts
  9. Religion, philosophy & history
- **The catalog already tags 929 of its 994 packs** with a `domain` that matches those shelves: medicine, food, making, science, technology, maps, reference, literature, thought.
  - The 65 untagged packs are games and hobby wikis (Bulbapedia, D&D Wiki, Elder Scrolls…).
- **Library today** (Android `LibraryScreen.kt`, iPhone to match):
  - your sources;
  - reading now;
  - collections as stacks;
  - finished;
  - "everything the catalog has" (BK);
  - a footer to Outfitting.
- **Kiwix packs today** are reached mainly through Explore and Get more, so many shelf packs are hard to find (F2).

## Design (to confirm in a design round, Task 1)

- **Library's top.** Reading now stays first. Under it, nine shelf tiles in the website's order, each with its card line ("The clinic you carry.") and a count. The rest of today's Library follows: collections, finished, your own files.
- **A shelf screen.**
  - Granger's own first: collections, reading editions, Classics.
  - Then the shelf's packs, featured first, with their size and whether they're kept.
  - Each pack opens to browse online before anything is kept: the O1 online path, or the pack's Granger collection where one exists.
- **Keep, two ways.** Wherever Keep is offered for an article or book, "Keep the whole pack (size)" sits beside it in the same menu.
- **Very large packs (G7).**
  - Above a size line (call 3), the pack leads with browsing and keeping single items.
  - Keep the whole pack moves into the … menu, with its size and the phone's free space.
- **Granger reading editions (G6).** They move onto the shelf of their subject (rigging under Making; canning under Food), each with a line saying what a reading edition is. The separate "Reading editions" set heading goes.
- **Explore is unchanged.** It stays one way to see the Wikipedia and Kiwix packs; the shelves are the other.
- **F4b.** On an online-only first run, the first read aloud offers the Owl voice download (once, with its size). The builder walks the rest of the online-first path for gaps of the same kind and lists them.
- **F9.** Connections' cards without pictures take a colour from the card's subject or Granger collection (reusing Explore's plate colours if they exist), not one green.
- **F10 Wander.** A design note only, no change in this plan.

## Builder's calls (all OK, Neal 2026-12-02)

Neal OK'd the recommended options: (1) is (a), a tenth shelf "Games & hobbies". (4) also covers offering EmbeddingGemma on an online-only start (G5's question, with the voice).


1. **The games and hobby wikis (65 packs):**
   - (a) a tenth shelf, "Games & hobbies", after the nine (recommended: they're real packs people look for);
   - (b) left off the shelves, found only in Get more's full Kiwix list.
2. **Shelf order:** the website's order, the same on both phones and in Spanish.
3. **The "very large" line:** 20 GB. Survivor Library (220 GB), Wikipedia Everything, Stack Overflow and the big maps cross it; WikiMed and Top 50,000 don't.
4. **Reading editions** go onto their subject's shelf, and the separate set heading goes (G6).
5. **Keep the whole pack beside Keep article** shows the pack's size and asks before downloading anything over the line in call 3.
6. **The Owl voice offer** comes once on the first read aloud of an online-only start. Declining keeps the system voice, and Settings › Voices still offers it later.
7. **A design round first** (Task 1): mockups of Library's top, a shelf, and a very large pack on the canvas for Neal's OK before any build.
8. **Shared code:**
   - shelf grouping, the size line and the Keep choices live in commonMain with jvm tests;
   - each phone draws its own screens;
   - a GrangerCore release follows;
   - a Pixel 6 walkthrough and an iPhone Simulator round for Neal.
9. **No catalog change is needed for (b).** For (a), the 65 packs get `domain: games` and the catalog is re-signed.

10. **Keep a whole section of a very large pack** (Neal 2026-12-02, on the design round): besides single items and the whole pack, a section (Survivor Library's Medicine or Blacksmithing) has "Keep all" with its book count and total size. The builder first confirms where the per-item sizes come from (the pack's book manifest, KB2, or its listing). If a pack has no sizes, it shows the count and asks before downloading. Kept as items, the same as keeping one book, so removing works per book or per section.

**Design round (Task 1) done 2026-12-02:** canvas https://claude.ai/artifact/8juyMvGLQUUYFbumGhkrwj (Library's top, a shelf, a very large pack, Keep two ways). Neal: the structure and information are right; Library's top needs "a bit of UI styling love" in a later pass to feel more Granger (not in this plan); the shelf, the very large pack (with section keep) and the Keep sheet are OK to build.

## Tasks

1. [x] **Design round:** four mockups, Neal's OK (2026-12-02).
2. [x] **Shared model:** shelves from the catalog, the size line, the Keep choices, reading editions by subject; tests.
   - Done 2026-12-02: `LibraryShelves` (ten shelves in the website's order, an untagged pack falls back to Games, cards with counts, 20 GB line, editions on the shelf of the pack they replace, the Wikipedia slice Keep two ways offers); SourceViewModel's shelf mode (tier, featured, A–Z, families folded); the editions set leaves Books by kind (G6); RemoteCollectionViewModel's very large facts and section Keep all (call 10: sizes from the `.gbooks` `items.bytes`; a 0 size gives count and ask); StartOffers (F4b) and PlateTints (F9). commonTest + SourceViewModel tests.
3. [x] **Android:** Library's top, shelf screen, Keep menus, very large packs; Robolectric and Compose tests.
   - Done 2026-12-02: shelf tiles under Reading now; ShelfScreen (editions, Granger's books, packs with Kept/Open/Browse, pack sheet with Look online and Keep the whole pack, the size check over 10 GB); very large collection with banner, … menu (own pages, Keep the whole pack with free space, About), folding sections with Keep all and Kept from this pack; Keep two ways on the topic page's Keep, the reader's ⋯ and a pack book's menu.
4. [x] **iPhone:** the same screens; XCUITests on the builder's Simulator only.
   - Done 2026-12-02: the same screens over the same models (`ShelfScreen.swift`, RemoteCollectionScreen, Marks); `LibraryShelvesUITests` on a `-debugCatalog`.
5. [x] **F4b:** the voice offer on both phones, and the online-first gap list.
   - Done 2026-12-02: the first read aloud with a phone voice (no Granger voice here or coming) offers the Owl once with its size, and EmbeddingGemma with it where search by meaning runs (call 4); answered either way, once. Gap list in the builder's report.
6. [x] **F9:** Connections card colours on both phones.
   - Done 2026-12-02: a bare quilt plate takes its room's subject ink, a book's collection ink, or an ink picked steadily from its key (Library's shelf inks; Explore had no plate colours to reuse).
   - **Walkthrough 1 fixes (2026-12-02):** Neal's Pixel 6 and Simulator walk; items 3–6 and 8 passed.
     1. Shelf tiles one height: every tile takes the tallest tile's height across the whole grid (Android `EqualTiles`, iPhone a measured `Grid`); a larger text size grows them all; Spanish too.
     2. Nothing under about 100 MB divides into parts: `LibraryShelves.DIVIDE_BYTES` (100 MB, beside the 20 GB line). USDA's canning guide (19.8 MB, eight parts each pointing at the one reading edition) opened as eight "Complete Guide to Home Canning" rows because a shelf opened any pack with a `.gbooks` list as its collection; now a pack under the line is one item (its sheet: look online, Keep the whole pack with its size) on both phones, everywhere Browse was offered. In a bigger collection, parts one reading edition replaces are one row.
     3. Keep the whole pack hid whenever any slice of the Wikipedia set was on the phone (the starter's 100 articles), and when the catalog hadn't loaded yet on a cold start. Now the offer is the set's default unless a slice that big or bigger is here (then the next slice up), the lookup waits for the catalog (`WholePackLookup`, shared), "held" means queued or downloading only, and a failed lookup is logged.
     4. Spanish: the app language path works on both phones (tested); the knowledge-language path was what Neal used. Shelves now list the main knowledge language's packs first; the iPhone's Library follows a change made while it's open; Settings › Language says the library's languages change what you read, not the app's words.
7. **Check and merge:**
   - the full JVM and iPhone suites;
   - a GrangerCore release;
   - a Pixel 6 debug walkthrough;
   - Neal's Simulator round.
