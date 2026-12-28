# `.gbooks`: the book manifest sidecar (Plan KB2, schema 1; Plan LB3, schema 2)

A `.gbooks` file says which entries of one Kiwix pack are books and how to show them as a collection. It is a
read-only SQLite file, named after its source (`<zim stem>.gbooks`, e.g. `irp.fas.org_en_military-medicine_2026-10.gbooks`).
It keeps the sidecar contract of the Linked Library spec §5.1 (`tools/sidecar/meta.py`), so the catalog, the hold-back
rule and the upkeep loop treat it like `.gqid` and `.glink`. It is valid for the exact ZIM whose sha256 is in
`meta.sourceSha256`.

Built by `tools/bookpacks/build.py` from range reads (nothing downloaded whole), with each pack's settings in
`book_packs.json`. Checked by `tools/bookpacks/check.py`.

## Tables

```sql
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);
-- kind=gbooks, schemaVersion=1, sourceZim, sourceSha256, builder, builderVersion, builtAt (the contract)

CREATE TABLE collection(key TEXT PRIMARY KEY, value TEXT NOT NULL);
-- title, noun ("books" | "documents"), provider, licence, shelf ("literature" | "children" | "manuals" | "learning"),
-- sourceDate (the ZIM's Date), zimName, zimUuid (the ZIM header's UUID: a phone reading books by range checks it
-- first, Plan BK), origin ("nautilus" for a nautilus pack, whose keys are its `fp`s and whose phone ids stay
-- `book:nautilus:<pack name>/<fp>`)

CREATE TABLE groups(name TEXT PRIMARY KEY, ord INTEGER NOT NULL);
-- section headers in order ("Level 1", "Firearms Manuals", "The book"); items with group_name '' come first

CREATE TABLE items(
  key TEXT PRIMARY KEY,      -- stable across snapshots: a Kolibri node id, or the path without scheme or volatile query
  path TEXT NOT NULL,        -- the entry's path in the ZIM (namespace C), as libzim finds it
  format TEXT NOT NULL,      -- pdf | epub | pages (Plan LB3: a textbook made of the pack's pages; see `pages` below)
  title TEXT NOT NULL,
  title_source TEXT NOT NULL,-- override | path | link | block | page | pdf | heading | filename (filename = weakest)
  author TEXT, description TEXT, licence TEXT,
  language TEXT,             -- BCP-47 where known ("en", "sw"), else the source's own name ("Lusoga")
  group_name TEXT NOT NULL DEFAULT '',
  ord INTEGER NOT NULL,      -- order within the collection
  bytes INTEGER NOT NULL,    -- the entry's size (exact in shared clusters, the cluster's size otherwise)
  pdf_kind TEXT,             -- text | scan | unknown; null for an EPUB. The phone's PdfOrigin decides when unknown
  part_of TEXT,              -- key of the whole file this one is a part of
  work_key TEXT, work_title TEXT, part_no INTEGER,  -- parts of a work with no whole file: one row with parts
  qid TEXT,                  -- the work's Wikidata QID, when known (Linked Library: "In your books", Related)
  zim_offset INTEGER,        -- Plan BK: where the file's bytes start in the ZIM (a stored cluster); `bytes` is then
                             -- exact, and one HTTP range read [zim_offset, zim_offset + bytes) fetches the book.
                             -- Null when it sits in a compressed cluster (none found in any book pack, 2026-11-20)
  sha256 TEXT,               -- Plan BK: of those bytes, when the builder read them (--hash); null for packs too big
                             -- to read whole (Survivor Library): the phone then checks zimUuid, length and magic bytes
  edition TEXT,              -- Plan BK: JSON {url, sha256, bytes, title} of the reading edition Granger made of this
                             -- book (an EPUB on our release), or null
  page_count INTEGER         -- Plan LB3: a `pages` textbook's number of pages (its rows in `pages`); null otherwise
);

-- Plan LB3: a `pages` textbook's reading order. Only in a manifest with textbooks (schema 2).
CREATE TABLE pages(
  item_key TEXT NOT NULL,    -- the textbook's items.key
  ord INTEGER NOT NULL,      -- 0, 1, 2… in reading order
  depth INTEGER NOT NULL,    -- 0 a chapter, 1 a section, 2 or more a subsection
  page_id TEXT NOT NULL,     -- the page's id: its HTML is `htmlBody` in `content/page_content_<id>.json`
  title TEXT NOT NULL,       -- as the pack titles it, numbers kept ("1.2: Microeconomics vs. Macroeconomics")
  path TEXT NOT NULL,        -- its path in the pack's page tree (`content/shared.json`)
  PRIMARY KEY(item_key, ord)
);
```

### Textbooks made of pages (Plan LB3, the `mindtouch` extractor)

LibreTexts packs are built by `mindtouch2zim` as one-page sites: `content/shared.json` holds the page tree
(`{rootPagePath, libraryOnlineUrl, pages: [{id, title, path}]}`, flat, in reading order) and each page's clean HTML is
`htmlBody` in `content/page_content_<id>.json`. A textbook is a page with a `00:_Front_Matter` child, under
`Bookshelves/` (Under_Construction and Sandboxes are skipped; a book holding another book counts as the inner one), or
under `Courses/` by the rule below. Its item has `format = "pages"`, `key` = `path` = its root page's path (stable across
snapshots), `group_name` = the shelf above it ("Mathematics"; "" for a top-level book), `bytes` = 0, and its title
without "Book:" and "(Author)" (the author goes into `author`). Front Matter is left out of its `pages`, unless nothing
else is there; Back Matter comes last.

**Courses (round 2, Neal 2026-12-10).** A textbook under `Courses/` joins after the shelf books when all of these hold:
it has at least 20 content pages (Front/Back Matter and generic titles left out: stock titles like "Introduction", and
titles found in 4 or more of the pack's shelf books); no more than 40% of those titles match a page of the pack's own
shelf books (numbers, case and punctuation aside); it isn't meta, instructor material or a scratch copy (Construction
Guide, Remixer University, ADAPT, Instructor, Copy, Draft, Old, Sandbox, Syllabus…); and it isn't an 80% copy of a
larger Course already taken in the pack. The release build then reads 4–6 pages of each and drops a Course whose
sampled text is more than half shelf pages (traced by mindtouch2zim's `lt-<library>-<page id>` classes, and by 5-gram
overlap with a same-titled shelf page; `--no-body-check` turns it off; upkeep's drift check never reads bodies and keeps
the Courses the previous manifest had). With `--elsewhere DIR` (the other packs' built `.gbooks`), their shelf pages
count as shelf text too, and a pack set to `coursesDropElsewhere` (Chemistry) drops a Course another pack took.
A book or Course in which no page has any text or picture, only the titles of its subpages, stays out too (the
release build reads for this; `--no-body-check` turns it off). Workbench, Learning_Objects and Ancillary_Materials stay out. A Course's `group_name` is `Courses`, or `Lumen Learning`
for Lumen's books; both come after the subjects, each sorted by title. Its `author` is its institution ("Smith · Some
College" when the title names an author too). Its title: a root named "Text", "Chapters"… takes its course's title, a
chapter number and "Book-" go from a nested one, and a term ("S23 ", ", Fall 2024", "(Fall 2025)") goes where that
leaves a clean title. The phones show the `Courses` section in the app's language ("Cursos").

A manifest with any `pages` item is written as **schema 2**: a phone that reads only schema 1 would ignore the unknown
format, find no books, and show an empty collection where the pack's own site was. It skips a schema-2 sidecar in the
catalog instead.

## Reading it on the phone (Plan KB2 Phase 2)

- Book id: `book:kiwix:<zimName>/<key>`. Places, marks and tabs survive a new snapshot as long as the key stays.
- One row per item, except:
  - items with `part_of` sit under their whole;
  - items sharing a `work_key` show as one row titled `work_title`, with parts in `part_no` order.
- Sections come from `groups` in `ord` order. A collection with more than one `language` gets a language chip.
- A `pages` textbook (Plan LB3) is `book:kiwix:<zimName>/<key>` too. Its pages open in the reader as
  `index/page_<page_id>` (the pack's own stubs, which the phone renders from `page_content_<id>.json`), its contents as
  `index/book_<root page id>`.

## Changing the schema

Add columns freely; a phone ignores what it doesn't read. Bump `schemaVersion` (and the app's
`SidecarEntry.KNOWN["gbooks"]`) only when a phone reading the old layout would show something wrong.
