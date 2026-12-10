# Plan LB3: LibreTexts as bookshelves (both phones)

**Goal:** a LibreTexts pack is a shelf of textbooks, not a website. Each textbook is one book, with its chapters, its sections and your progress. You read it in Granger's own reader, in your theme, with Listen, and it shows in Continue and On this phone like any other book.

**From:**
- LB2's call 7 (2026-12-04), which deferred "LibreTexts as bookshelves (one book per textbook, with chapters and progress)" to LB3.
- Neal's LB check, 2026-12-03: "the k-12 education libretexts pack … only presents in zim, vs as a bookshelf in the app".
- Neal OK'd LB3, 2026-12-07.

## Where things stand (survey 2026-12-07)

**The packs.** The catalog has 13 English LibreTexts packs, 216 MB (Statistics) to 4.4 GB (Humanities):
- Science & math: bio, chem, geo, k12, math, phys, stats;
- Medicine: med;
- Making: eng;
- General reference: biz, human, socialsci, workforce.

**Inside a pack.** K-12 (`libretexts.org_en_k12_2026-01-16`) is built by `mindtouch2zim` 0.1.1 as a single-page app:
- `index.html` (the Vue app) and `index/page_<id>` stubs that redirect to `index.html#/<path>`. That's why the reader shows it as a site.
- `content/shared.json` (924 KB for K-12): `{rootPagePath, libraryOnlineUrl, pages: [{id, title, path}…]}`. It's the whole page tree in reading order, flat; the hierarchy comes from the paths.
- `content/page_content_<id>.json`: `{"htmlBody": "<div class=\"mt-section\">…"}`, each page's clean HTML.
  - Images point into `content/…`.
  - Maths is TeX for MathJax, which the ZIM carries at `mathjax/es5/…`.

**Textbooks in the tree.**
- A textbook is a page with a `00:_Front_Matter` child. Its chapters are its children (`01:_…`, `02:_…`), and their children are the sections (`1.01:_…`).
- K-12 has 34 such pages:
  - 30 under `Bookshelves/` (Economics, Algebra, Geometry, Biology, Earth Science, Writing…), from 18 to 423 pages each;
  - 4 under `Under_Construction/` and `Sandboxes/`, which aren't books.
- One case nests: `Bookshelves/Photography` holds `Book:_Digital_Photography_Basics_(Politzer)`.

**Book packs today (KB2, BK).**
- A `.gbooks` sidecar (`tools/bookpacks/schema.md`, schema 1) lists a pack's books.
  - Each item is one file (`format` pdf | epub) with groups (sections) and order.
  - It's built by range reads in `tools/bookpacks/build.py` from `book_packs.json`, released as `bookpacks-<date>` and named in the signed catalog.
- On the phones, a book is `book:kiwix:<zimName>/<key>`, and it opens in the ebook or PDF reader.
- Pack pages (LB2) are recorded in History, and their positions count toward Continue.

## Design

1. **The manifest.** `.gbooks` gains textbooks made of pages, for the 13 packs. A textbook is an item with `format = "pages"`, `path` = its root page's path, and `group_name` = its shelf in the pack (the path segment above it, tidied: "Mathematics", "Science and Technology"; top-level books go under "").
   - A new table holds the reading order:
     `pages(item_key, ord, depth, page_id, title, path)`.
     - `depth` 0 is a chapter, 1 a section, 2 or more a subsection.
     - `page_id` names `content/page_content_<id>.json`.
   - Front Matter is left out of the reading order, except where a book has no other start. Back Matter (the index, glossary, licensing pages) comes last under "Back matter".
   - Titles keep their numbers ("1.2: Microeconomics vs. Macroeconomics") and lose the "Book:" prefix and the "(Author)" suffix. The author goes into `author`.
   - Under-construction and sandbox trees are skipped. A nested book (Photography) counts once, as the inner one.
   - `schemaVersion` stays 1, because older phones ignore an unknown `format` and the new table. Check that the old app really skips an unknown format; if it doesn't, bump to 2 and the app's `SidecarEntry.KNOWN`.
2. **Building.** `build.py` gains a `mindtouch` kind: a range read of `content/shared.json`, the textbooks and their pages from the tree, and the page count per book. It's set per pack in `book_packs.json`. A pack not built by mindtouch2zim is reported and left alone. `check.py` and the upkeep drift check cover the new kind.
3. **The shelf.** On both phones a LibreTexts pack shows as a book collection, as Knots and Survivor Library do (LB2: under Books & collections, on its shelf).
   - Opening it lists its textbooks by section, each with its page count and progress ("Algebra · 204 pages · 12% read").
   - The pack's site stays one tap away as "Open the pack's own site", for its search and the pages outside the books.
4. **A textbook.** Opening a textbook shows its contents: chapters, with sections under them, and a mark on the ones you've read. "Start reading", or "Continue · ⟨section⟩" when you've begun. A tap opens that page.
5. **Reading.** Pages open in Granger's reader, not the site.
   - The reader takes `htmlBody` from `page_content_<id>.json` and frames it as a page with the reader's theme, text size, links and images from the pack.
   - MathJax comes from the pack's own `mathjax/es5` when the page has maths.
   - At the foot are **Previous** and **Next** in the book's order, with the next section's title. The top bar's Contents opens the book's contents sheet.
   - Links between pages of the pack open in the reader. A link to a page in this book moves within it.
   - Kept, with Keep, as other pack pages are.
6. **Progress and Continue.**
   - A textbook's place is its current page and how far down it you are. "Read" means you reached the end of the page, or moved Next past it.
   - Progress is pages read out of pages in the book.
   - The textbook shows in Continue (Home and Library) as a book, "Algebra · 3.4: Solving Inequalities", not as loose pack pages.
   - A finished book (every page read) moves to Finished.
7. **Listen** reads the current page and carries on into the next page of the book, as a book reads chapter to chapter.
8. **Online.** A textbook can be read before the pack is kept: pages come from Kiwix's online library at `library.kiwix.org/content/<zimName>/…`, as Look online does. The shelf then says "Keep the pack · ⟨size⟩".

## Builder's calls (decided; Neal can overrule any)

1. **Granger's reader, not the site.** The page HTML is clean, so the books look and read like Granger's other books and articles, and Listen, the theme and Keep all work. *Alternative:* keep the site and only add the shelf and a contents list. That's cheaper, but the reader and Listen wouldn't follow.
2. **Bookshelves only.** LibreTexts' "Courses" trees (in the larger packs) are mostly remixes of the bookshelf texts. They're left out, and the site still has them. If a pack has a Course with no Bookshelf counterpart, list it in the builder's notes for Neal.
3. **Front Matter out, Back Matter last**, as design 1 says.
4. **A page counts as read** when you reach its end or press Next past it, not merely when it opens.
5. **One book id per textbook:** `book:kiwix:<zimName>/<key>`, with key = the root page's path (stable across snapshots), so places survive a new pack.
6. **No new database migration** if the existing book positions and History can carry a page-book's place (current page id + scroll fraction) and its read pages. If they can't, the migration is 19, noted in the plan, and the shared-phone install rule applies (check the phone's DB version first).
7. **Release:** the 13 new `.gbooks` go up as release `bookpacks-<date>` with the existing `upload_release.sh`, and the catalog is re-signed, only after Neal's check. Until then the builder tests with a local catalog and fixtures.
8. **Spanish:** every new line in English and Spanish. LibreTexts' content stays English.

## Tasks

1. [x] **Tools:**
   - the `mindtouch` kind in `build.py`;
   - the `pages` table in schema.md;
   - check.py and upkeep;
   - build all 13 packs into the vectors-work bookpacks folder;
   - the catalog changes, unsigned until release;
   - tests with a small fixture;
   - a short report per pack: books, pages, skipped trees, Courses.
   - Done 2026-12-07: `build.py` kind `mindtouch` (`build_mindtouch`, `mindtouch_books`) reads `content/shared.json` by range (no dirent scan), lists the textbooks under `Bookshelves/` as `format = "pages"` items (key = path = root path, `page_count`, "Book:" and "(Author)" off) with their reading order in a new `pages` table; a manifest with textbooks is written as **schema 2** (see the note). `check.py` checks the pages (order, ids, titles, count) and, with `--source`, each book's first page and a sample of 60 others in the ZIM; drift counts textbook pages (>10%). Upkeep's dry rebuild goes through `build.build`, so it covers the kind. The 13 packs are in `book_packs.json`. Fixture: `tools/test-zim/make_mindtouch_zim.py` → `testdata/libretexts/libretexts-test.zim` + `.gbooks` (54 + 45 KB, committed). 44 bookpacks tests pass. Catalog untouched in git: the 13 sidecars are attached only to a local catalog in the scratchpad, signed with a throwaway key, for the Pixel check.
   - Built 2026-12-07 into `vectors-work/bookpacks-2026-12-07/` (each `check.py` ok; `*.log` has the stats, `*.courses-unmatched.txt` the Courses):

     | pack | books | pages | skipped trees | Courses | Courses without a same-titled bookshelf book | shelves | .gbooks |
     |---|---|---|---|---|---|---|---|
     | bio 2025-01 | 85 | 10,403 | 6 | 118 | 107 | 17 | 3.8 MB |
     | biz 2026-01 | 121 | 11,804 | 8 | 144 | 127 | 23 | 4.2 MB |
     | chem 2025-01 | 174 | 15,753 | 17 | 432 | 402 | 47 | 6.7 MB |
     | eng 2025-01 | 191 | 12,936 | 10 | 50 | 47 | 33 | 5.8 MB |
     | geo 2026-01 | 56 | 5,942 | 1 | 37 | 30 | 11 | 2.1 MB |
     | human 2026-07 | 435 | 30,369 | 38 | 418 | 388 | 85 | 13.2 MB |
     | k12 2026-01 | 29 | 3,700 | 4 | 0 | 0 | 5 | 1.0 MB |
     | math 2026-01 | 159 | 11,477 | 4 | 280 | 261 | 31 | 4.2 MB |
     | med 2025-01 | 104 | 10,541 | 11 | 78 | 74 | 15 | 3.8 MB |
     | phys 2026-01 | 81 | 7,714 | 2 | 83 | 81 | 24 | 2.9 MB |
     | socialsci 2025-01 | 292 | 21,660 | 36 | 264 | 231 | 62 | 9.5 MB |
     | stats 2026-01 | 42 | 3,413 | 6 | 70 | 67 | 9 | 1.4 MB |
     | workforce 2026-01 | 94 | 5,500 | 3 | 47 | 46 | 25 | 2.4 MB |

   - Builder's notes:
     - **Schema 2, not 1.** The old app does skip an unknown format, but then a LibreTexts pack with a schema-1 manifest would become a book collection with no books where its site was. So a manifest with textbooks is schema 2 (`PAGES_SCHEMA_VERSION`) and the app's `SidecarEntry.KNOWN["gbooks"]` and `BookManifest.SCHEMA_VERSION` are 2: old phones never fetch it and keep the site. Other book packs stay schema 1.
     - **Courses (call 2):** ~1,860 Course books across 12 packs have no bookshelf book of the same title (the title match is rough: most are course remixes of bookshelf texts under another name). Too many to list here; the lists are beside the sidecars for Neal.
     - Nested books (K-12 Photography) count as the inner one; Under_Construction and Sandboxes are skipped (also the nested "books" inside them).
     - A title like "A World Perspective of Art Appreciation (Gustlin and Gustlin) 1.0" keeps its author in the title (the "(Author)" isn't last). Rare; a later builder fix.
2. [x] **Shared:**
   - the gbooks reader for `format = pages` and the `pages` table;
   - the page-book model (contents, place, progress, read pages);
   - Continue and Finished;
   - the page source for the reader (local ZIM or online);
   - Listen across pages;
   - commonTest.
   - Done 2026-12-07: `BookFormat.TEXTBOOK` (no file: `filePath` "", `sizeBytes` = its page count, `Book.pageCount`); `BookManifest` reads `pages` items, `page_count` and the `pages` table (`textbookIndex`, `pages`). `Textbooks.kt`: `TextbookPages` makes a textbook's pages at the pack's own `index/page_<id>` (from `htmlBody`, scripts out, pictures and files pointed into the pack, `#/<path>` links to a book page kept in the reader as `page_<id>`, others to the pack's site, MathJax `tex-chtml` from the pack when the page has TeX, Granger's stylesheet, the book's line at the top, Previous/Next with the next title at the foot) and its contents at `index/book_<first page id>` (pages read, Start reading / Continue · ⟨section⟩, chapters with sections, a ✓ on read ones, the pack's own site last). `Textbooks` keeps the place in `book_positions` (locator `{"kind":"textbook","page","fraction","read":[…]}`): `ReadingSessions` calls it as pages open (Next past a page reads it), `PackLibrary.savePosition` as they scroll (the end reads it); progress = read/total, 1.0 only when every page is read (else ≤ 0.97, below Finished). `ReadingSessions.openTab` of a textbook opens its contents in its pack's tab. Library's Continue leaves a textbook's pages out (the book shows from its place); the iPhone's Home keeps them. Listen: `ArticleReadSource` reads a textbook page as the reader shows it and runs on into the next pages (3 ahead at a time). Tests: `TextbooksTest` (8), `OnThisPhoneTest`, `ZimResolverTest`, `ArticleReadSourceTest`.
   - Builder's notes:
     - **No migration (call 6).** The place, the read pages and the progress fit `book_positions`; DB stays 18.
     - **The textbook screen is a reader page (design 4).** Its contents are `index/book_<id>` in Granger's reader, made in the shared core, so both phones show the same thing in the reader's theme, and the reader's top bar, Keep and Back work. No native textbook screen was added. Likewise the "Contents sheet" (design 5) is the book's line at the top of each page, back to that page.
     - **Opening a textbook always shows its contents**, from the collection and from Continue (one tap to Continue · ⟨section⟩). The page's tab and History title is "⟨Book⟩ · ⟨page⟩", so Home's Continue (Android's tabs, the iPhone's pages) reads "Algebra · 3.4: Solving Inequalities".
     - Pages outside any textbook in a textbook pack also read clean (search hits land on `index/page_<id>`), without the book's line.
     - **Online (design 8) is not built**: a textbook reads only from a kept pack. Reading pages from library.kiwix.org needs an online pack archive the app doesn't have yet; left for a follow-up.
3. [x] **Android:**
   - the collection and textbook screens;
   - the reader's page mode with Previous/Next and Contents;
   - MathJax from the pack;
   - links;
   - strings in English and Spanish;
   - Robolectric and Compose tests.
   - Done 2026-12-07: the collection is the existing book-pack collection (with "Open the pack's own pages"); a textbook row says "204 pages" and its percent read. `ZimResolver` takes the shared textbook pages before the pack's entry (`pageOverride`), so the reader shows them with its theme, text size, links and Keep. The reader turns to the next page as the voice reads on into it (`State.turnTo`; turning doesn't stop the voice). Words in `strings_lb3.xml` (values, values-es). `TextbookRowTest` (Compose).
4. [x] **iPhone:**
   - the same screens and reader mode;
   - XCUITests on the builder's Simulator only, with a small LibreTexts-style fixture.
   - Done 2026-12-07: `Core.item` serves the shared textbook pages (`IosLibrary.textbookItem`), so the pack reader shows them; `Route.book` of a textbook opens its contents in `ReaderScreen` (`textbookStart`); the collection row says "N pages"; the words come from the String Catalog (`Core.textbookWords`). `-debugPack` takes a `.gbooks` beside the pack as its manifest (DEBUG). `LibreTextsUITests` (in OnThisPhoneUITests.swift): contents → Start reading → Next → contents says 1 of 8 read and Continue · 1.1 → Library's Continue has the book, not loose pages → it reopens at its contents. Fixture in `tools/ios/test-fixtures.sh` (`libretexts/`), `GRANGER_TEST_LIBRETEXTS` in `tools/ios/test.sh`.
   - Builder's note: on the iPhone the voice reads on into the next page, but the page doesn't turn with it yet (Android's does).
5. [ ] **Check:**
   - the full JVM and iPhone suites;
   - `make_text_ids.py --check`;
   - a Pixel 6 debug check with K-12, using a local catalog.
   - Then Neal's check; the release of the 13 sidecars and the catalog signing; push; the core release.
   - Automated part done 2026-12-09: full JVM 4,092 tests, 0 failures after a clean rerun (PlayerEngineTest's two timing tests failed once and passed on rerun; core/player untouched); `:app:assembleDebug` OK; iPhone unit tests 71 (3 skipped), 0 failures; iPhone UI tests every suite green (`LibreTextsUITests` included; run in two guarded passes after the first full run stalled; FeedbackUITests' Spanish spread and SmokeTests' Ready offline failed once and passed on rerun); `make_text_ids.py --check` clean; bookpacks 44 + upkeep 12 Python tests pass. Left: the Pixel 6 check with K-12 and a local catalog (scratchpad `lb3/local-catalog`, signed with a throwaway key), then Neal's check.
   - **Round 1 fixes (2026-12-10)**, from Neal's iPhone check (shelf, opening, theme, maths, Next/Previous, Continue and Listen passed):
     - *Contents rows did nothing.* A tap on a row's title did open it (XCUITest, on the fixture and on real K-12, by every route in). But a row's link was only its words, so a tap beside a short title hit the plain page: the bars toggled, or nothing happened past 80% of the width. Each row is now a block link, with the ✓ inside it. On the iPhone, any link from a textbook page or contents now stays in the reader with its fragment, so "Open the pack's own site" opens the site there (it went to a topic page). Android already loads every such link in place. UI test `testARowInTheContentsOpensItsPage`: a tap beside a section's title, a chapter, the own site.
     - *No Previous/Next under a video.* Not an unclosed iframe: every K-12 iframe is `<iframe style="display: none;"></iframe>`, closed. mindtouch2zim's video box is `height: 0` with a `padding-bottom` of 56.25%, 75% or (568 boxes) 0, so the video's picture spilled out of it. Because the box is `position: relative`, the picture painted over the foot and took its taps. Now:
       - the box is reset to its picture's height;
       - the foot sits above the page (`z-index`, `clear`);
       - iframes go: an empty one is dropped, one with an address becomes "▶ Watch the video online" (a new string, in both languages), and an unclosed or self-closed one loses only its tag.
       - Test: `TextbookHtmlCommonTest`.
       - K-12 scan: 2,203 pages have iframes (none with a src, none unclosed). 8 have an empty `<video src="">` (a blank player box, left as is). 83 have a `<title>` in the body (hidden, harmless). 32 have a `<style>` (a TOC style, and one `iframe {…}` rule). 32 front-matter pages have a `<canvas>` for a QR code (blank, its script out). No `<object>`, `<embed>`, forms, textareas or unbalanced tags.
     - *Words stayed English.* The iPhone now reads the words from its String Catalog as each page is made; Android always read them from its resources. No page cache holds them (`no-store`, and pages are made per request). On Neal's Simulator (read only), the app language is English (no per-app language; the device is en-US), and the library's languages are Spanish then English. So the app's words, these included, were English as designed. A start in Spanish shows them in Spanish (`testATextbookSpeaksTheAppLanguage`, `theWordsFollowTheAppLanguageAsEachPageIsMade`).
   - **Round 2 (2026-12-10)**, from Neal's Pixel check (debug 1893: video pages passed) and his OK on Courses:
     - *Contents on a textbook page showed nothing, or only the page open.* The reader's Contents read the open page's own headings (a textbook page has one or none). Now, on a textbook's page or contents, both phones list the book: chapters and sections, a ✓ on read pages, the page open marked and scrolled to, and a tap opens that page in the reader. The data is shared (`TextbookContents.of`, `Textbooks.contents`, `Library.textbookContents`; `IosLibrary.textbookContents`). The page's own headings are dropped there (its pages are the sections). A textbook pack's page in no book keeps its headings. New words "Current page" / "Página actual". Tests: `TextbooksTest`, `TextbookContentsTest` (Robolectric/Compose), `LibreTextsUITests.testTheReadersContentsListTheBook` and a Spanish check in `testATextbookSpeaksTheAppLanguage`.
     - *Continue's newest tile showed another item's picture.* Not the data: the Pixel's DB (copied read only) has the right covers, and a textbook has none. `BookCover` kept its cover path in `produceState`, whose value is remembered without keys, so when the large tile's slot moved on to the textbook, the previous book's cover stayed. The path is now remembered per book (and the rail cover per path), and Continue's cards are keyed by item; on the iPhone the cover view drops the last picture as its book changes, and the large tile is keyed. A textbook falls back to the generated cover (its title over the lantern rule). Test: `BookCoverTest`.
     - *Courses join the shelves (Neal's rule and decisions 1–8).* `build.py`'s mindtouch kind takes a `Courses/` book with 20+ content pages (Front/Back Matter and generic titles out), no more than 40% of its titles on the pack's own shelf books, not meta/instructor/scratch, and not an 80% copy of a larger Course taken. The body check (on by default; `--no-body-check`) reads 6 pages per Course and drops one whose sampled text is more than half shelf pages (`lt-<library>-<id>` origins, from its own pack and, with `--elsewhere`, the other packs; 5-gram overlap with a same-titled shelf page). Chemistry (`coursesDropElsewhere`) drops the Courses another pack took (11 Lumen books). Upkeep's drift check reads no bodies and keeps the previous manifest's Courses. Sections: "Courses" after the subjects, then "Lumen Learning", each by title; the institution is the author line; a root named "Text"… takes its course's title, a nested book loses its chapter number, a term goes where that's clean. "Courses" shows as "Cursos" in Spanish on both phones. Pages the tree names but the pack lacks now leave the reading order (877 pages; 3 shelf books and 5 Courses had none of theirs, in chem, geo, human and math); round 1's check had sampled past them. 70 bookpacks tests.
     - Rebuilt 2026-12-10 into `vectors-work/bookpacks-2026-12-07/` (round 1's kept as `*.gbooks.r1`; `*.courses.txt` lists each pack's Courses taken and dropped; every `check.py --source` ok). The local and Simulator catalogs are regenerated (throwaway key).

       | pack | shelf books / pages | Courses considered | title rule out (small / on shelves / not books / copies) | body check dropped | dropped (another pack) | Courses added: books (Lumen) | pages | .gbooks MB r1 → r2 | body reads MB |
       |---|---|---|---|---|---|---|---|---|---|
       | bio_2025-01 | 85 / 10,403 | 93 | 13 / 50 / 1 / 1 | 7 | 0 | 21 (9) | 3,140 | 3.8 → 4.9 | 30 |
       | biz_2026-01 | 121 / 11,804 | 117 | 12 / 63 / 0 / 1 | 7 | 0 | 34 (10) | 4,091 | 4.2 → 5.7 | 21 |
       | chem_2025-01 | 173 / 15,734 | 390 | 61 / 213 / 6 / 9 | 20 | 11 | 66 (9) | 6,772 | 6.7 → 9.2 | 71 |
       | eng_2025-01 | 191 / 12,936 | 39 | 7 / 13 / 1 / 4 | 3 | 0 | 11 (0) | 1,004 | 5.8 → 6.2 | 6 |
       | geo_2026-01 | 55 / 5,859 | 27 | 2 / 17 / 1 / 0 | 2 | 0 | 5 (1) | 409 | 2.1 → 2.2 | 4 |
       | human_2026-07 | 433 / 30,329 | 369 | 81 / 147 / 0 / 10 | 15 | 0 | 116 (25) | 10,426 | 13.2 → 17.0 | 65 |
       | k12_2026-01 | 29 / 3,700 | 0 | 0 / 0 / 0 / 0 | 0 | 0 | 0 (0) | 0 | 1.0 → 1.0 | 1 |
       | math_2026-01 | 159 / 11,477 | 255 | 31 / 159 / 5 / 12 | 22 | 0 | 25 (2) | 2,638 | 4.2 → 5.1 | 27 |
       | med_2025-01 | 104 / 10,541 | 64 | 13 / 24 / 0 / 7 | 5 | 0 | 15 (3) | 2,633 | 3.8 → 4.7 | 14 |
       | phys_2026-01 | 81 / 7,714 | 69 | 9 / 29 / 0 / 3 | 4 | 0 | 24 (0) | 2,524 | 2.9 → 3.8 | 15 |
       | socialsci_2025-01 | 292 / 21,660 | 233 | 51 / 118 / 1 / 4 | 9 | 0 | 50 (15) | 5,781 | 9.5 → 11.7 | 36 |
       | stats_2026-01 | 42 / 3,413 | 60 | 8 / 27 / 1 / 2 | 9 | 0 | 13 (1) | 1,404 | 1.4 → 1.9 | 11 |
       | workforce_2026-01 | 94 / 5,500 | 37 | 8 / 11 / 0 / 1 | 2 | 0 | 15 (0) | 1,417 | 2.4 → 2.9 | 5 |
       | **all** | 1859 / 151,070 | 1753 | 296 / 871 / 16 / 54 | 105 | 11 | 395 (75) | 42,239 | 61.0 → 76.2 | |
   - **Round 3 (2026-12-10)**, from Neal's iPhone check: Statistics from the Get more side said "This collection's list isn't online. Keep the whole collection to read it." with no way to keep it.
     - *Cause.* The collection's list loads once, when the screen opens, from the catalog pack in memory. Opened before the catalog is in (reproduced on the builder's Simulator by opening the screen straight after launch), it finds no pack, so no list and no request. With the catalog in, the same Simulator (also with a copy of Neal's app data) loaded Statistics' list from the local server: 55 textbooks under their sections, Courses and Lumen Learning included. Neal's own run left no trace (no request, no `.part` file, no log), so the exact trigger there is not proved; going offline for a moment also gives no list. Two more faults were in the same place:
       - With no list, the screen had no catalog size to offer: the iPhone showed "Keep the whole collection · 0 B", and Android showed no Keep at all.
       - Textbook rows said "0 B · online" and were greyed out. A tap did nothing, because they have no byte range to read.
     - *Fixes (shared, both phones):*
       - `catalogPack` waits up to 20 s for the catalog, asking it to load, before looking up the pack (`IosLibrary.remoteCollection`, `GrangerApp.remoteCollection`).
       - With no list, `RemoteCollectionViewModel` takes the title, size, very-large flag, pack pages and About from the catalog entry (`entry`). The header then offers "Keep the whole collection · ⟨size⟩", even over the very large line, with the usual confirmation (free space asked first when very large). Retry loads the list again.
       - A textbook row says "⟨n⟩ pages · Keep the pack to read it" (new words, English and Spanish). A tap or Keep this book on it asks to keep the whole pack (`RemoteEvent.AskKeepPack`); while the pack is coming it says so; once it's here, the installed collection opens (`OpenInstalled`). Textbooks stay out of a section's Keep all.
       - DEBUG on the iPhone: `-debugRemoteCollection <pack id>` opens a pack's collection, and `-debugListDir <folder>` reads book lists from a folder (for UI tests).
     - *Test clean-ups:*
       - UI test classes that leave state (Spanish knowledge language, a test pack in Documents/Packs) now clear the app's data once more in `class tearDown` (`CleanData.leaveClean`).
       - `MeaningSearchTests` sets the library's languages to English for its test. It uses a copy of the fixture another test left behind, rather than adding a duplicate, and removes only its own copy.
     - *Tests:* `PackBookReadsTest.aTextbookPacksSchema2ListLoadsWithItsTextbooks`, plus four in `RemoteCollectionViewModelTest`: textbook rows with pages and the Keep ask; coming or here; no list keeps title, size and Retry; a collection opened before the catalog waits for it. Two in `LibreTextsUITests`: a collection before keeping lists textbooks with Keep; with no list it still offers Keep.
     - *Run 2026-12-10:*
       - Full JVM: 4,109 tests, 0 failures (143 skipped).
       - iPhone unit tests: 71 (3 skipped), 0 failures. `MeaningSearchTests` passes after the UI runs.
       - Guarded UI tests: `LibreTextsUITests` 6/6 (both new ones included); `OnThisPhoneUITests`, `SpanishUITests` and `LibraryShelvesUITests` 10/10. After the runs the app's data was clean: no pack in Documents/Packs and no knowledge languages left.
       - `make_text_ids.py --check` is clean.
