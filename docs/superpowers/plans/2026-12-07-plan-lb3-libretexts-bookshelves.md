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

1. [ ] **Tools:**
   - the `mindtouch` kind in `build.py`;
   - the `pages` table in schema.md;
   - check.py and upkeep;
   - build all 13 packs into the vectors-work bookpacks folder;
   - the catalog changes, unsigned until release;
   - tests with a small fixture;
   - a short report per pack: books, pages, skipped trees, Courses.
2. [ ] **Shared:**
   - the gbooks reader for `format = pages` and the `pages` table;
   - the page-book model (contents, place, progress, read pages);
   - Continue and Finished;
   - the page source for the reader (local ZIM or online);
   - Listen across pages;
   - commonTest.
3. [ ] **Android:**
   - the collection and textbook screens;
   - the reader's page mode with Previous/Next and Contents;
   - MathJax from the pack;
   - links;
   - strings in English and Spanish;
   - Robolectric and Compose tests.
4. [ ] **iPhone:**
   - the same screens and reader mode;
   - XCUITests on the builder's Simulator only, with a small LibreTexts-style fixture.
5. [ ] **Check:**
   - the full JVM and iPhone suites;
   - `make_text_ids.py --check`;
   - a Pixel 6 debug check with K-12, using a local catalog.
   - Then Neal's check; the release of the 13 sidecars and the catalog signing; push; the core release.
