# Granger v1 — Plan Roadmap

Spec: `docs/superpowers/specs/2026-10-15-granger-v1-design.md`

The spec spans nine milestones across independent subsystems. Each milestone gets its own implementation plan, written when the previous one has landed, so every plan builds on real code and measured numbers instead of guesses. Each plan ends with working, tested software.

| # | Plan | Delivers | Status |
| --- | --- | --- | --- |
| 1 | Foundation + model spike | Toolchain, Gradle project, `:app` + `:core:ai`, `DeviceTier`, `LlmEngine` over LiteRT-LM, debug spike screen, measured Pixel 6 results and decisions | **Written:** `2026-10-15-plan-01-foundation-model-spike.md` |
| 2 | Reader | `:core:zim` (java-libkiwix `org.kiwix:libkiwix`), test ZIM, `:core:library` (Room), Library screen, WebView reader, title + full-text search, bookmarks, reading position | **Done:** `2026-10-15-plan-02-reader.md` |
| 3 | Catalog + downloads + Readiness | `tools/catalog-gen`, Ed25519-signed catalog, `:core:catalog`, `:core:downloads` (WorkManager, resume, sha256, volumes), Downloads + Readiness screens | **Done:** `2026-10-16-plan-03-catalog-downloads-readiness.md` |
| 4 | Pack builder + Granger Classics | `tools/pack-builder` (python-libzim), Classics manifest, Classics pack on a GitHub release, catalog entry | **Done:** `2026-10-16-plan-04-pack-builder-classics.md` |
| 5 | Shell + Library | Flame theme + icon, side rail (bookmarks per article, History, Recent), immersive mode, open-to-last-place, media types / collections / filing, Library screens, Granger + Kiwix source screens, Settings (Models, Readiness), polished web-style reader with selection actions, schema migration | **Done:** `2026-10-16-plan-05-shell-library.md` (reader device tests pending) |
| 6 | E-book reader + Classics EPUBs | Readium reader (pagination, text settings, highlights, notes, dictionary, in-book search), `:core:books` (EPUB/TXT/MD, DRM detection; search index is contentless FTS4), My books, pack-builder EPUB output, Classics re-release, Search over e-books | **Done:** `2026-10-17-plan-06-ebook-reader-classics.md` (the 347-book "Download all" not yet run on a device) |
| 7 | Archive.org source | Public-domain filter (1930 or earlier) until waiver, shelves + search, open-only downloads (EPUB, else text / OCR text) with sha1/md5 verify, filing, metadata | **Done:** `2026-10-17-plan-07-archive-org.md` |
| 8 | Research (was Inquire & Abstract) | Old Ask pipeline (rewrite → find → chunk → rank → answer/decline, citation validation, medical banner, Think deeper) plus metadata grounding, cross-source connections, selection entry, kept chats with threaded follow-ups | **Done:** `2026-10-17-plan-08-research.md` |
| 9 | Eval harness | `tools/eval`, ~300-question dataset, metrics, threshold/prompt tuning to the pass bar | **Done, bar not reached:** `2026-10-18-plan-09-research-eval.md` (Research stays debug-only; see below) |
| M1 | Media: players and phone media | Phone media (MediaStore + picked folders) referenced in place, TagLib tags, music player (Auxio-grade), audiobook player (Voice-grade), one mini-player + Player rail tool, music browsing, playlists, Recent plays | **Done:** `2026-10-19-plan-m1-media-players.md` (spec `docs/superpowers/specs/2026-10-19-media-design.md` §2, §3.1, §5–§8, §10; parity `media-parity-checklist.md`: ✅ 39, ⏭ 4, ❌ 8) |
| M2 | Media: sources and downloads | LibriVox, archive.org audio with the rolling filter, sources by media type, media downloads with origin records, "Show in other apps" | **Done:** `2026-10-19-plan-m2-media-sources.md` (2026-10-19; 1236 JVM tests; Pixel 6 walkthrough in `media-parity-checklist.md`) |
| M3 | Media: Search, Research, Auto, widget | Media index in Search, Research media passages + eval check, Android Auto, widget, final Done-means walkthrough | **Done:** `2026-10-19-plan-m3-media-search-research-auto.md` (2026-10-20; 1512 JVM tests; eval and walkthrough below and in `media-parity-checklist.md`: ✅ 43, ⏭ 0, ❌ 8). **The Media project is done.** |
| P1 | Polish | Wiki Back within the tab, the new wiki top bar, one rail list with pins, the toolbar on the left or right; library v9. The logo and full screen are held back (see "Carried forward from P1") | **Done (partly):** `2026-10-20-plan-p1-polish.md` (2026-10-20; 1593 JVM tests; Pixel 6 walkthrough all PASS) |
| K1 | The full Kiwix catalog (English) | Family table with licenses, bulk generator with a report, Recommended + folded categories on the Kiwix screen, filing for new families, 16 MB catalog cap; Wi-Fi installs (`tools/dev/phone-wifi.sh`) | **Done:** `2026-10-20-plan-k1-kiwix-catalog.md` (2026-10-20; 927 packs published; 1602 JVM tests; Pixel 6 walkthrough all PASS). Follow-ups in K2 |
| K2 | Kiwix follow-ups | Category chips on the Kiwix screen, DevDocs nav as a Contents drawer in portrait, library v10: the Kiwix folder and the Maps media type | **Done:** `2026-10-20-plan-k2-kiwix-followups.md` (2026-10-20; 1620 JVM tests; Pixel 6 walkthrough all PASS) |
| R0 | Project 2 spike: retrieval + answerer | Offline ranking replay on `m3-tune-1` (EmbeddingGemma rerank, hybrid, source-kind weights), vocabulary-gap rewrite on the phone, E2B / E4B / Hugging Face answerers compared on the Pixel 6, results and decisions for the project 2 plan | **Done:** `2026-10-20-plan-r0-research-spike.md` (2026-10-21; results in `docs/superpowers/spikes/2026-10-research-spike-results.md`: nothing adopted as is; a dense book index is project 2's lever; tuning-split start 45% grounded / 91% declined; project 2 must write a fresh held-out set) |
| V0 | The voice: engine spike | `:core:speech` with the vendored sherpa-onnx AAR, `VoiceSpikeActivity`: the system voice, Piper (ljspeech, libritts_r) and Kokoro measured on the Pixel 6 (first audio, real-time factor, memory beside E2B, the music mix), a listening session, results and decisions for V1 | **Done:** `2026-10-21-plan-v0-voice-spike.md` (2026-10-21, measured and listened to; results `docs/superpowers/spikes/2026-10-voice-spike-results.md`; spec `docs/superpowers/specs/2026-10-21-voice-design.md`) |
| V1 | The voice: read-aloud in both readers, through the player | `Speech` with the system and sherpa engines, utterances and read sources, `ReadAloudEngine` on a second `AudioTrack`, the voice as a third player mode (carrier item, focus, saved place, library v11), the web reader's page script and the e-book reader's Readium content iterator with sentence marks and Follow, voices in the catalog with unpack, Settings → Voice, Readiness rows, the screen-off acceptance run | **Done:** `2026-10-21-plan-v1-voice.md` (2026-10-22; screen-off run passed, results doc; Neal's Pixel 6 walkthrough passed after three fix rounds: voice ranking, e-book follow, Read aloud from the page's first visible sentence; `Features.READ_ALOUD` on; the ljspeech zip is on release `voices-v1`, catalog re-sign pending) |
| V2 | The voice: a better voice, the mix, the full view, spoken answers | `SpokenText` (years, decades, ranges, units before Piper), the second catalog voice after a licence check and a listening session (clean candidates: `libritts-high` CC BY 4.0 from scratch; `norman`, `kristin`, `kusal`, `john` public domain) with named speakers, pause/stop in the readers, music under the voice with the mix level and the transport driving the voice (`SessionPlayer` over `ForwardingSimpleBasePlayer`), the full-view sheet, spoken Research answers (streamed with the setting on), `ReadAloud.start` for project 4, the rail's live entry, the widget's voice resume | **Done:** `2026-10-22-plan-v2-voice.md` (2026-10-22; 1789 JVM tests; Neal's walkthrough passed after two fixes: the sherpa engine freed under a sentence in flight on a voice switch, and the Music tab's play button stuck on play under the voice. Task 3, the second catalog voice, moved to V3: `libritts-high` is eight times too slow and the medium LibriVox voices sound no better than `ljspeech`) |
| V3 | The voice: a Granger voice of our own | Spike with a trained artefact: a medium Piper model fine-tuned from the public-domain `ljspeech` checkpoint on LibriTTS-R speakers (CC BY 4.0), to get the LibriTTS sound Neal rated best at `ljspeech`'s speed (`libritts-high` is clean but eight times too slow on the Pixel 6; `libritts_r` is `lessac`-derived). Recipe under `tools/voices/train/`, GPU fine-tune, Pixel 6 numbers, listening, then the catalog through V2 Task 3 | **Done:** `2026-10-22-plan-v3-trained-voice.md` (2026-10-26). `vits-piper-en_US-granger_libritts-medium` on `voices-v1` and in the catalog: two speakers, **Maggie** and **Martin** (LibriTTS-R readers 3922, 4535), round 2's epoch 796 (two rounds on RunPod 4090s); Pixel 6 RTF 0.16 screen off, 0.10 on; Neal: good enough to ship, still short of `libritts` on inflection and flow. Speakers through V2 Task 3's plumbing (`granger:<dir>@<n>`) |
| V4 | The voice: a British voice from a teacher model | A voice designed in Qwen3-TTS (Apache-2.0) on the Mac, cloned for steady speaker identity, then distilled into the Piper medium model with `en-gb` phonemes; Neal's pilot picks NorthLondonNanny and SouthLondonProfessor; ships as a new voice id. These are the high-quality voices the Reading tab (U2) waits on to take over audiobook duties | **In progress:** branch `v4-teacher-voice` (pilot tools f9c653b, c0041be; round 2 7a9e884); no plan file yet. Runs on the Mac beside the UX work. **Pilot (2026-10-28):** about 55 min per voice, one two-speaker model; timbre and British vowels held, delivery flat with artifacts, and at livelier settings the Nanny drifts into the Professor's accent. **Round 2:** about 2 h more per voice as 2–4-sentence passages (LibriTTS-R plus public-domain Gutenberg novels), then **one single-speaker voice per speaker**, each its own pack (about 73 MB) with its own playback settings. Neal, 2026-10-28: with Think deeper gone the size budget goes to voice, a core feature, and more voices are planned. Piper `high` (about 110 MB, 2–3× slower) only after a Pixel 6 speed check |
| A1 | Voice input | Speech input for Research questions and commands through the **phone's own on-device recognizer**, not a bundled model: `SpeechRecognizer.createOnDeviceSpeechRecognizer` (API 31+), with `checkRecognitionSupport` / `triggerModelDownload` on API 33+. **No biasing** (the spike found it adds at most 5 points on names); names are fixed after recognition by a **title matcher** against the live library: commands and app sections first, then titles by words and edit distance. Support detected at runtime and the feature hidden or degraded without it (phones without Google's speech services, de-Googled ROMs). An optional downloadable sherpa-onnx model (already in the app; about 20–70 MB) as the fallback later, never in the base download. Dictation-shaped: short utterances, no word timings. **A0 spike done (2026-11-02, `docs/superpowers/spikes/2026-10-voice-input-spike-results.md`):** offline, questions 3.3% word error rate, end of speech → final p90 ≈ 0.4 s, unaffected by a resident E2B or music playing; names 40–45% exact without the matcher, 20/20 on the replays with it. **Decided (Neal, 2026-11-02):** ship the system recognizer as is; the mic in both the Research ask box and Search; hidden on phones without on-device recognition; `en-US` installed, **`en-GB` offered** (a download through `triggerModelDownload`). Allow for a slow first use (16.6 s once, cold). How it feels in the app waits on the ongoing Ask improvements | Neal, 2026-10-28; spike done 2026-11-02. **Done 2026-11-02** (`2026-11-02-plan-a1-voice-input.md`, walked through on the Pixel 6 by Neal): a mic in Search (with **Did you mean …?** from the title matcher) and in the Research ask box (English only until Spanish Ask is built: `ResearchViewModel.ASK_VOICE_LANGUAGES`); **Settings → Voice input** (US / UK English, language downloads, **Ask as soon as I stop talking**); hidden below Android 13 and on phones without on-device recognition. Dictation only; spoken commands later. Counts as Research work, so it went ahead under the freeze. **Next:** Ask's conversation mode builds on it. The iPhone path goes in I0 |
| R1 | Project 2: dense retrieval | `:core:text` (one chunker for phone and Mac), `tools/vectors` (the vector set across the nine domains, built on the Mac), `:core:vectors` (int8 search on the phone), `DensePassageFinder`, hybrid ranking, fiction weighting on by default, parallel keyword search, vectors in the catalog. Spec: `docs/superpowers/specs/2026-10-21-research-library-design.md` | **Done:** `2026-10-21-plan-r1-dense-retrieval.md` (2026-10-24; all 20 `.gvec` built; merged and pushed; dense search about 14 s on the full set) |
| R2 | Project 2: books you add, the held-out set, pass or stop | Books imported on the phone are embedded on the phone, the parallel keyword search tuned, tuning-split additions per domain, a fresh held-out set written and graded by a separate subagent, the pass-or-stop scoring against the 80% / 90% bar (spec §8, §13), the media cue words "movement", "piece", "suite" and "chapter" (from R3's walkthrough) | **Now (2026-11-05):** `2026-11-02-plan-r2-pass-or-stop.md`. **The Preview shipped (F1 part 2, 2026-10-31) before the bar was measured**, on the tuning split's 80%. Held-out scoring 1 of 2 (2026-11-03): 67% grounded, 85% declined, fail. A blind development set says 56% / 84%; retrieval's remaining levers are bounded under the gap; the behaviour LoRA (merged) and a self-exported E2B were tried the night of 4–5 November and don't lift it (`docs/ask/r2-findings-2026-11-04.md` §12). Task 11's fail path: **Neal (2026-11-05): Ask stays a Preview** with the numbers on record (spec §8). The kept code merged to main 2026-11-05: the decline checks, the dates block's verdict, older words, the language filter, own-book vectors on the phone, the reserved book place, the Classics cards tooling; R2's headword lookup gave way to L4's dictionary entry (`WordQuestion`, `DictionaryEntry`), the same idea with lemma lookup, already on main |
| R3 | Project 2: deep links | An address for every citation kind, article highlights at the passage, better book quotes, media addresses and play buttons, the Pixel 6 walkthrough (spec §7, §13). Independent of R1 and R2; can run in a second session | **Done:** `2026-10-22-plan-r3-deep-links.md` (2026-10-22; 1871 JVM tests; Neal's Pixel 6 walkthrough passed for every citation kind but the moved-page note; findings in "Carried forward from R3") |
| R4 | Project 2: the answer model | Speculative decoding (MTP), thinking off, and a speed screen of the `litert-community` 2–4B models (Qwen3.5, MiniCPM5, SmolLM3, Ministral, Phi-4-mini) against E2B on the Pixel 6 | **Done to Task 3:** `2026-10-23-plan-r4-answer-model.md`. Only E2B reaches first words under 12 s; every 3–4B model was killed for memory or took 15–146 s; MTP doesn't help on this GPU. R5 took over |
| R5 | Project 2: Research built around E2B | Keyword search 8.8 → 1.8 s, the answer in the passages, entities and `YearFacts` (multi-step 4 → 10 of 20), a question that stands alone searched by meaning alone, Think deeper and E4B removed, auto best guess after a decline | **Done:** `2026-10-26-plan-r5-e2b-research.md` (grounded 91/126 on the whole split; merged with R4 and pushed, c2a52eb, 2026-10-27). Check pass dropped; plain rewrite failed the gate, so E2B's rewrite stays |
| H1 | Readiness model | `domain` and `tier` per family in `tools/catalog-gen/kiwix_families.json` (nine domains; essential / comprehensive), Granger Classics by section, `catalog_gen.py` writes them, `:core:catalog` parses them, the Readiness coverage chart (one bar per domain: None / Basic / Comprehensive, tap → Kiwix filtered to the domain), Storage by source, deficiency sentences (old snapshot, no full-text index, empty domain), the integrity rows under "Files". Spec: `docs/superpowers/specs/2026-10-21-home-readiness-onboarding-design.md` | **Done:** `2026-10-22-plan-h1-readiness-model.md` (2026-10-22; 1825 JVM tests, 40 catalog-gen tests; Neal's Pixel 6 walkthrough passed: "solid improvement to Readiness' usefulness". The tiers get calibrated in a later session with the catalog's target size, about 90 GB; see Carried forward; done in H4) |
| H2 | Home | Home as a rail tool (opening the app still resumes; first run, crash and reboot land on Home), the Open-to setting, `home_feeds` (scope × kind × query), Random / On this day / Search feeds redrawn once a day, Continue cards, the readiness strip, first-run defaults | **Done:** `2026-10-22-plan-h2-home.md` (2026-10-22; 1914 JVM tests; Neal's Pixel 6 walkthrough passed: "Nice!", with two changes made on the spot: book cards open a novel from the start and poetry at a random chapter, and Kiwix cards carry the article's lead image) |
| H3 | Onboarding | Welcome (the brand), This phone, Pick a start (Efficient / Comprehensive from the readiness model), Your situation (region → maps and Wikivoyage; use-case chips), Review and start → Home; "Set up suggestions again" in Settings. Billing and the telemetry opt-in stay in Plan 10 | **Done:** `2026-10-22-plan-h3-onboarding.md` (2026-10-22; 1936 JVM tests; Neal's Pixel 6 walkthrough passed every step with two fixes: one line per ZIM flavour, an installed flavour covers the other). Task 5, the Welcome brand, shipped 2026-10-26 with the mark from Neal's sketch C (launcher, themed icon, Welcome, About); the catalog with the onboarding tables is signed on the branch |
| H4 | Readiness calibration | The tiers at about 90 GB (Comprehensive 90.3 GB, Efficient 11.1 GB, plus the region's map): Stack Overflow, Gutenberg LCC-PR and math/stats Stack Exchange leave the tiers, Top 1M replaces the full Wikipedia, Wiktionary moves to comprehensive; tier bytes count one entry per ZIM; `readiness.contains` (a pack inside an installed one counts as held); the presets carry one flavour per ZIM. From "Carried forward from H1" and H3. The walkthrough added: each By source row opens to its own files (the Files lists go) | **Done:** `2026-10-22-plan-h4-readiness-calibration.md` (2026-10-23; 1949 JVM tests, 50 catalog-gen tests; Neal's Pixel 6 walkthrough: "looking better across the board"; see Carried forward) |
| T1 | Field and Night | The brand brief's theme pass (§10 step 3): Field (paper, ink, enamel) and Night (night, gunmetal, lantern, phosphor) as two schemes, Settings → Appearance → Theme (follow the phone by default), every screen and the widget on the scheme, the flame palette gone, Spectral and Courier Prime bundled, the status voice | **Done 2026-10-27:** `2026-10-26-plan-t1-field-and-night.md`. Pixel walkthrough passed; with it came the owl mark (launcher, themed icon, status bar), the Spectral wordmark and tagline, Courier kept for the status line and readouts, the e-reader's Match app theme, and the revised palette (A Field, C Night). 1,861 JVM tests |
| S1 | Slim | Slim (swap a pack for a smaller flavour of the same family, same `zimName`, bookmarks and places kept). **Park is out** (Neal, 2026-11-02); Preview on library.kiwix.org takes its place for looking before a big download. Spec to write | After launch |
| P2 | The PDF pass | PDFs in the e-book reader (Readium's PDFium adapter: page, outline, bookmarks, place; no selection or highlights), PDF import (encrypted refused), archive.org Get PDF (Text PDF first) and PDF-only items with a 100 MB prompt and Don't ask again, PDFs in Kiwix packs as pack documents, page text in the book index for Search and Research (scans marked Not searchable); library v13 | **Done:** `2026-10-23-plan-p2-pdf.md` (2026-10-24; 2063 JVM tests after the rebase on R1; a 318-page archive.org Text PDF indexes in 31 s on the Pixel 6; merged to main) |
| U1 | The UX pass: audit and spec | Every screen walked on the Pixel 6 with screenshots, both from a fresh install and from Neal's library. Lists the awkward cases from features added one plan at a time, ranks them against the core mission (own the world's knowledge, read it, ask it) and redraws the navigation map: rail tools, Home, Library, Sources, Readiness, Settings depth. It folds in the rough spots already logged in Carried forward (nothing shows active downloads in one place; sources with hundreds of files; Search grouping; edge-swipe discoverability; the Player's tabs) and specs U2 | **Done 2026-10-28:** spec `2026-10-28-ux-audit-design.md` (D1–D6 decided by Neal: rail holds up to 4 open items; Get more + Downloads off the Library header; reading chrome slides away; the model ticked in onboarding as Ask (Preview); Research → Ask; Search by kind). Walk on the Pixel 6, library install + Granger Fresh (`installDebug -Pfresh`); notes and shots in `docs/superpowers/u1-notes.md`, `u1-shots/` |
| U2 | Listen: the reader takes the Player's place | The Player tool becomes **Listen**, with a **Reading** tab and **Music**. Reading is read-aloud of the open book or article as a full player: the sentences, chapters from the book's contents, speed, voice, sleep timer, a saved place per book, music under it. **Audiobooks become passive:** their tab, shelf, Home feed scope, Home default and library type appear only once an audiobook is on the phone. LibriVox stays under Sources as the way to add one, but Home, onboarding and the Player stop promoting it. The audiobook player's tools (chapters, bookmarks, sleep, speed) carry over to every text in the app, and Reading becomes the main way to listen as V4's voices land | After U1's spec |
| U3 | The UX overhaul | The fixes U1 ranks, in one plan or several. It ends with a fresh-install walkthrough that a friend could follow without Neal | Three plans: **U3a first hour done 2026-10-28** (`2026-10-28-plan-u3a-first-hour.md`; Neal's Pixel walkthrough passed with fixes on the spot: the Granger voice in onboarding, Ask's + and Chats sheet, maps not unsearchable, pictures by default with Save space (Efficient 17.7 GB, Comprehensive 101.5 GB, catalog re-signed); 2101 JVM tests). **U3b find and hold done 2026-10-28** (`2026-10-28-plan-u3b-find-and-hold.md`; Neal's Pixel walkthrough passed after one round of rail fixes: one entry per book read aloud, Clear history's cut-off and cleared plays; 2200 JVM tests). **U2 done 2026-10-28** (`2026-10-28-plan-u2-listen.md`: Search finds books, Classics find/sort/categories, Listen holds the audio shelves and the player with Reader and Music or Audiobook tabs, chapters and End of chapter for every text, one Listen button, albums show what's playing, system voices fold; rail icon headphones; Neal's Pixel walkthrough passed with one fix; 2277 JVM tests). **U3c done 2026-10-29** (`2026-10-28-plan-u3c-reading.md`: Browse as its own rail tool with packs grouped by knowledge area, open items shrink on short rails, one reader bar with a wiki Main page button, chrome over the page with the rail staying in wikis, themed covers, Back returns to the reader, Ask Markdown; the mini player is the one place for playback; Neal's Pixel walkthrough and the closing fresh-install walkthrough passed after three rounds of fixes, see Carried forward from U3; 2410 JVM tests). **U3 done** |
| LV | Library views | Every Library shelf (Classics, your books, music, audiobooks) gets the same views from one shared component: by default an alphabetical list with a letter strip to jump through it, and a cover grid as the other view (Neal, 2026-10-29) | LV done 2026-10-30: `2026-10-29-plan-lv-library-views.md`; list + grid, sticky letters and letter strip, The/A/An skipped, view and sort remembered per shelf kind, audiobook Continue row; walkthrough passed on the Pixel 6 (2464 tests) |
| DL | Downloads you can see | Home shows downloads in progress and opens the queue; the download detail page says what it's doing, how far, how long; onboarding orders downloads so what makes the app useful first lands first (the Granger collection, a Granger voice) before the big packs (Neal, 2026-10-29) | DL done 2026-10-30: `2026-10-30-plan-dl-downloads.md`; one queue in a stored order, Pause all and Download next, speed and time left, one notification, Home live card, quick wins first; WikEM (withdrawn by Kiwix) removed, catalog link-checked before signing and re-signed; walkthrough passed on the Pixel 6 (2520 tests). Carried forward: the true first-run order check on a fresh install; Gutenberg packs → plan GB |
| IA | archive.org sets and text PDFs | Multi-part items (comic runs, magazine issues, volumes) say so and can be got one part at a time or as a set, filed as one group in order; born-digital text PDFs from archive.org become real ebooks on arrival (chapters, flowing text, verse kept, Listen), the PDF kept for its pages (Neal, 2026-10-30, after the bug pass) | IA done 2026-10-30: `2026-10-30-plan-ia-sets-and-text-pdfs.md`; sets (parts, Get all / Choose parts, a collection per set) and text PDFs as ebooks (PdfToEpub with quality gate; eval 18/20 born-digital pass, scans/pictures stay pages; Original pages, Remove original pages, Read as ebook; 23 s for 603 pages on the Pixel 6); walkthrough passed on the Pixel 6. An existing single-part archive.org book folds into its set when the item's page is opened (GRA-174, 2026-12-23). Carried forward: cookbook/journal layouts pass but read rougher |
| GC | Granger Classics refresh | New brand on the covers (owl, Spectral, one colour per section) and a colophon; verse that reads on a phone (hanging lines, kept indents and alignment, no monospace, no overprinted line numbers); added translations (Long's Meditations replacing Casaubon, Mackail's Aeneid, Norton's Dante, the rest of the Metamorphoses, Genji and Proust, Dutt's Mahabharata, Douay-Rheims) and modern Bibles from eBible (WEB with the deuterocanon, BSB, JPS 1917); 1930 works newly public domain; a rights guard; one new release with rebuilt vectors (Neal, 2026-10-30) | GC done 2026-10-31: `2026-10-30-plan-gc-classics-refresh.md`; 372 books (was 347) in release `classics-2026-10-30`, epubcheck clean, verse check passes; covers direction D with a colophon; eBible importer and rights guard; vectors for all 372 under `vectors-2026-10-30` (recall unchanged except Bible questions now answered by the new Bibles); catalog re-signed; walkthrough passed on the phone 2026-10-31. Carried forward: optional verse-number gutter for the WEB/BSB Psalms |
| GB | Gutenberg packs as book collections | A Project Gutenberg Kiwix pack shows in the Library as a book collection named for its subject, beside Granger Classics; its EPUBs open in the e-book reader; titles searchable at once and full text once opened, with what is searchable shown; offered under Books in Get more, not with the Kiwix packs (Neal, 2026-10-30) | GB done 2026-10-30: `2026-10-30-plan-gb-gutenberg-books.md`; packs named for their subject (catalog re-signed), books as GUTENBERG rows copied out on open, one collection per pack beside the Classics, titles searchable at once and full text once opened with marks on books, collection and Library row, Make all searchable, Project Gutenberg under Books in Get more (book-only sets there); walkthrough fixes: search refresh on return, Contents place within big files, Listen double-tap race; passed on the Pixel 6 (2598 tests). Carried forward: Starter/Efficient/Comprehensive sets no longer in Get more (onboarding only) pending Neal; a book can appear twice in Search (pack page + book); first Listen in a big Gutenberg file is slow to start; copied-out EPUBs not counted in Readiness storage |
| KB | Kiwix book packs | Audit every Kiwix pack for e-book bundles (EPUB like Gutenberg, PDF like the zimgit/nautilus packs) by reading each ZIM's header and metadata (Counter) over HTTP ranges, without downloading; book packs then show only under Books in Get more and open as collections, the rest stay in Browse's Kiwix catalog. Folds in the carried-forward "Kiwix catalog friendliness" item (Neal, 2026-10-30) | KB done 2026-10-30: `2026-10-30-plan-kb-kiwix-book-packs.md`; audit of all 924 packs by HTTP range probe (tools/catalog-gen/zim_probe.py); catalog `content` + `flavour` (50 book packs: 41 gutenberg2zim, 9 nautiluszim), re-signed with a newer generatedAt; packs.scraper (schema 15) so the phone knows book packs without the catalog; PackBooks generalised from GB, nautilus packs as collections with earlier PDF reading adopted; Prunelle picture books as fixed layout; Get books / Get audiobooks & music / Kiwix libraries; Kiwix list: one row per pack with labelled flavours, plain words, 10 GB check, devdocs/Q&A/maps folded, any-order search; Switch confirms and removes the old flavour; passed on the Pixel 6 (2711 tests). Carried forward: Wikipedia sizes as one family (Neal: Top 1M, best articles, 100 essential and the like are subsets of the full Wikipedia and belong as options within one Wikipedia row); PDF-heavy zimit packs (Survivor Library etc.) as collections need on-phone entry listing; a cached catalog replaced by an older one once during the walkthrough, cause not found (likely another workstream) |
| WF | Wikipedia as one family | One Wikipedia row: how much (100 essentials / Best 50,000 / Top 1 million / Everything) x pictures; subject packs as add-ons that say what they add (overlap measured over HTTP ranges); a bigger slice covers the smaller in Readiness and onboarding, with an offer to remove the smaller; Wikivoyage likewise (Neal, 2026-10-30) | WF done 2026-10-30: `2026-10-30-plan-wf-wikipedia-family.md`; overlap measured over HTTP ranges (100 ⊂ Best 50,000 ⊂ Top 1M nest; every subject adds 52–93% even to Top 1M); catalog set/setRank/setLabel/subjectOf/adds/articles/sample, re-signed with V4 voices; one Wikipedia and one Wikivoyage row (How much x Pictures), Wikipedia subjects A–Z with "Adds about N articles"; bigger covers smaller in Readiness and onboarding, remove offer with places moved, no duplicate hits; passed on the Pixel 6 (2758 tests). Carried forward: Physics/Chemistry/Maths/Knots/Geography left Recommended for Add a subject |
| F1 | Friend build | Release signing (the upload key backed up like the catalog key), a version code from the build, and R8 checked against Readium, libkiwix, sherpa-onnx and LiteRT-LM. A Play Console app with an **internal testing** track (up to 100 testers). **Research on in release builds as a Preview**: a Preview tag and a "can be wrong" line, on ASK-tier phones only, with the models listed in release (`includeUnevaluatedModels`, or `evalPassed` for the friend catalog). A local crash log and Settings → Send feedback (an email with the device, the build and the log; no telemetry). A tester note: what to try, known issues, sizes before mobile-data downloads. The Play policy check for archive.org and non-commercial packs moves here from Plan 11. A fresh-install run on a second phone that isn't a Pixel 6 | After U3 (Neal, 2026-10-27: Play internal testing, Research as Preview). **Part 1 done 2026-10-31:** the pipeline. Release signing with the upload key (`~/.config/granger/upload-keystore.p12` + `upload.properties`, outside the repo, backed up by Neal), version code = commit count (`-PversionCode` overrides), R8 with `app/proguard-rules.pro`; `./gradlew :app:bundleRelease`, 142 MB AAB, 51 MB to a Pixel 7. R8 checked on the Pixel 7: two runtime breaks fixed (enum route args, sherpa-onnx chunk callback). Play app `app.granger`, internal track, version code 747 installed from Play on the Pixel 7 (746 burned by a discarded production draft; upload each bundle's mapping file). **Part 2 done 2026-11-02** (`2026-10-31-plan-f1b-friend-build.md`): Ask on in release as a Preview (the device tier alone gates it); E2B and EmbeddingGemma `evalPassed` in the catalog; a local crash log (Java handler plus the system's native-crash and ANR records, newest five); Settings → Send feedback, an email the user sees and sends, aimed at the phone's mail apps by package (a `mailto:` selector failed on the Pixel 7); the reader survives its renderer dying. Policy check `docs/friend-testing/play-policy-check.md`; tester note `docs/friend-testing/round-1-tester-note.md` (shared as a doc). Build 853 from Play verified on the Pixel 7, then a fresh install there: two first-run fixes on the branch (old crashes after cleared storage; "Waiting for Wi-Fi" on Wi-Fi). Carried forward: the fresh-install findings in the release checklist (A); the e-book reader's WebViews (Readium) don't handle renderer death; a non-Pixel phone is still to do (checklist A) |
| F2 | Friend round 1 | Friends on the internal track, one place for their feedback, findings triaged into this roadmap, round 2 scoped | After F1 |
| I0 | iPhone: spike | Each dependency's iOS path: libkiwix (Kiwix's own iOS app ships it), Readium's Swift toolkit, Gemma E2B on iOS (LiteRT-LM or MediaPipe), sherpa-onnx, Room/SQLite, background downloads (URLSession), AVFoundation players, on-device speech input for A1 (`SFSpeechRecognizer` with `requiresOnDeviceRecognition`, or `SpeechAnalyzer`), phone media (no MediaStore: Files imports and the Music library's non-DRM items), CarPlay, WidgetKit. The architecture choice: a shared Kotlin core through Kotlin Multiplatform (`:core:research`, `:core:text` and `:core:vectors` are already pure Kotlin) with SwiftUI or Compose Multiplatform screens. The minimum iPhone (the Pixel 6's role), the Apple Developer Program and TestFlight. E2B and the voice measured on a real iPhone. Spec and decisions | **Done 2026-11-20:** `2026-10-28-plan-i0-iphone-spike.md`, results `../spikes/2026-10-iphone-spike-results.md` (§4 the three cores compile for iOS with ~160 lines of platform code, tests pass on both; §5 SwiftUI and Compose shells; Task 7 harness dropped as Ask is off). **Neal's calls (2026-11-20):** SwiftUI over a shared Kotlin core; the first build is online Granger plus Kiwix packs (no Ask, music, CarPlay); first testers are app-developer friends building from GitHub; Apple side under AETHERBOUND LLC |
| I1+ | iPhone: the port | Spec `../specs/2026-11-20-iphone-design.md` §6: I1 shared core, I2 app + online reading, I3 library store + keeping + Home + Explore, I4 packs + downloads, I5 books + Library + read-aloud + Listen, I6 audio + system (music, audiobooks, CarPlay, widget, voice input), I7 Spanish + feedback + parity audit + hand-off to Neal, I8 friends (TestFlight under AETHERBOUND LLC) | **Next** (Neal, 2026-11-20: most family and friends who want to try Granger are on iPhones). Spec calls answered 2026-11-20 (copyright AETHERBOUND LLC, tab bar, prebuilt GrangerCore, bundle ID app.granger). **I1 done 2026-11-20** (`2026-11-20-plan-i1-shared-core.md`): text/research/vectors KMP in place, new `:core:zim-api`, `:core:catalog-api`, `:core:online`, `:shared` → `GrangerCore.xcframework` (SKIE, iOS 26, 11.4 MB; release `ios-core-2026-11-20`); Ksoup matches all 922,349 published chunks; 3,842 JVM tests; R8 release smoke on the Pixel 6; `ios/CoreSmoke` opens Moon and verifies the catalog with CryptoKit; a fresh clone builds with Xcode alone. Topic records moved to I3. **Neal 2026-11-20: build straight through to 1:1 with Android (`../ios-parity.md`), hand off to Neal for his Simulator test, friends after (I8).** Plans I2–I7 rebuilt for parity in the spec §6. **I2 done 2026-11-20** (`2026-11-20-plan-i2-ios-app.md`): `ios/Granger` (tabs, Field/Night from Android's theme, owl icon, `granger-zim:` page host with the shared CSS and tap script, topic page, reader with Contents and text size, online Search, Home with featured article / Picture of the day and Continue, privacy line, Settings, one network gate); 5 UI tests on the Simulator; GrangerCore `ios-core-2026-11-20-2`. **Next: I3** (library store, keeping, Home, Explore): plan `2026-11-20-plan-i3-library-home-explore.md` (I3a shared Room KMP + sidecars + `:core:screens`, I3b iPhone screens), all 8 calls OK'd |
| PC | Podcasts | A **Podcasts** shelf in Listen beside Music and Audiobooks (Neal, 2026-10-28): subscribe to feeds while online, episodes downloaded to keep and play offline, the same player and saved places as audiobooks. Spec to write | After F2 |
| L0 | Languages: research, Spanish first | What a second language takes, end to end: the app's own text in Spanish (strings out of Compose, per-app language on Android 13+), Spanish content in the catalog (Kiwix `es` packs, Spanish public-domain books, LibriVox), the readiness tiers per language, Research in Spanish (E2B and EmbeddingGemma quality, prompts, keyword search), a Spanish voice with a licence check, speech input, and the iPhone's path. Ends in a spec and the L1+ plans (Neal, 2026-10-30) | **Research started 2026-10-30:** notes in `docs/superpowers/spikes/2026-10-30-language-research.md` (code audit, Spanish packs and books, model quality, voice licences, suggested L1–L5 order). **Neal's calls (2026-10-30):** the app in Spanish and Spanish knowledge both, built together, both before shipping; neutral Latin American Spanish; proceed now with everything that doesn't need the phone; plan the Spanish voice training, don't start it yet. Spec `2026-10-30-languages-design.md` (decided: Spanish-speaking friends review the translation first; glossary stands for now; Clásicos Granger is its own collection, for learners too; a second language is offered only when the phone lists one); plan L1 `2026-10-30-plan-l1-strings.md` (strings out of Compose, branch `l1-strings`: Tasks 1–7 and the bug pass merged, 2588 tests pass; Task 8 waits for GB, Task 10 for the phone). Plan L2 `2026-10-30-plan-l2-spanish-app.md` on `l2-spanish`: the 849-string Spanish draft and its completeness tests done, the review sheet `docs/superpowers/l2-review.md`; the language setting waits for GB (MainActivity). L3 research `spikes/2026-10-30-l3-spanish-catalog.md` with Neal's calls (Spanish Comprehensive with the full Wikipedia with pictures, about 48 GB; Efficient about 9.5 GB, both with iFixit; iFixit treated as in English; Clásicos public domain where readers live too, 244 → about 230 works) **Late 2026-10-30 / 2026-10-31:** L1 finished on `l1-strings` a7870f8e (main merged, 1,042 strings and 74 plurals, the guard locked, a pseudo-locale test; the phone walkthrough is left). L2 desk work done on `l2-spanish` 62ebf325 (the language setting, Spanish for every string, fit and formats; the walkthrough and friend review are left). Plan L3 `2026-10-30-plan-l3-spanish-knowledge.md`: Tasks 0–10 done on `l3-spanish-knowledge` 1ab63873, with 2720 tests. Neal signed off the Spanish tiers: Efficient 9.4 / 5.4 GB, Comprehensive 46.7 / 22.9 GB, packs only. Clásicos Granger has 185 works (dead by 1945, Spain + Argentina), on GitHub release `clasicos-es-2026-10-30`. LibriVox is unchanged for English-only libraries. Task 11 (sign, phone, merge with L1/L2) waits for the phone. The L4 Spanish eval set is on `l4-spanish-eval` ed158a27 (104 tuning, 55 held-out, 30 mixed, 141 medical labels). **Merged + pushed 2026-11-02 (a57c98a9):** L1 strings, L2 Spanish app, L3 Spanish knowledge (catalog signed: 62 Spanish packs, Clásicos Granger 185 books, Spanish tiers 9.8 / 46.9 GB, vectors on release `vectors-es-2026-11-01`), L4 Spanish research layer; 3151 JVM tests. Walkthroughs on the Pixel 6 (build 1051, 2026-11-02): English as before, the en-XA pass found no missed UI strings, Español passed (Spanish pack and Clásicos book downloaded and read, Spanish Ask answered with citations, archive.org and LibriVox in Spanish, Spanish tiers in Pick a start and Readiness), back to English with nothing lost; findings in "Carried forward from L4". Next: the L4 baseline (Spanish medical bar) and the friend review. See "Carried forward from L4". |
| SW | Swahili, right behind Spanish | The third language, built on L0's work: the app's text in Swahili, Swahili knowledge in the catalog (Kiwix `sw` Wikipedia and Wiktionary, public-domain books where they exist), readiness tiers, a Swahili eval set and Research in Swahili (E2B and EmbeddingGemma quality to measure; Ask off until it passes), and the phone's voice for read-aloud until a Swahili voice is chosen after a licence check. Testers from Neal's contacts in Tanzania. Spec to write, reusing the languages spec (Neal, 2026-11-02: on his plan already) | After Spanish ships (L1–L4); the feature freeze holds until the closed test runs |
| PS | Share phone to phone | Pass Granger and its packs from one phone to another with no internet: open packs from an SD card, USB drive or shared folder (ZIM sideloading, a v1 non-goal, comes in here); send packs over a local link (Wi-Fi Direct is in Android itself; Nearby Connections needs Google Play services, which de-Googled and F-Droid phones may lack); send the app itself (Play installs split APKs, so the share needs a universal APK, and Play policy on apps that hand out their own APK must be checked: app sharing may live only in F-Droid and direct builds, like the archive.org waiver); every received pack checked against the signed catalog's sha256 so an altered copy is flagged. For shutdowns and places where data is costly or filtered (Neal, 2026-11-02; the OTF concept note's Objective 1). Spec to write | After the closed test starts; the feature freeze holds until then |
| LL | The Linked Library (Granger vs. Kiwix) | Encarta-feel layer over the packs, no generated text: one sidecar format + delivery (pays down the gtime/gvec duplication), a QID index per Wikipedia pack, reference links in the Classics (Light default), *In your books*, then the enriched article, Notebook, reading companion, study, Trails/Atlas. Music, audiobooks, archive.org, games, maps and readiness fold in rather than retire. Learning and curiosity lead (Neal, 2026-11-11) | **Spec drafted:** `../specs/2026-11-11-linked-library-design.md`; **planned:** LL0 + LL1, `2026-11-11-plan-ll0-ll1-qid-index-linked-classics.md` |
| 10 | Monetization + onboarding + telemetry | `:core:billing` (Play + F-Droid flavors), **Supporter instead of Pro** (brand brief §6, 2026-10-23: one-time, extras only, import free for everyone; replaces import gating), onboarding; **no telemetry** (Neal, 2026-11-02: Send feedback covers it); the F-Droid flavour turns `Features.ARCHIVE_WAIVER` back on; no storage cap (Neal, 2026-10-19: no limit but the phone's storage; remove the unused cap plumbing) | |
| 11 | Beta | The Play listing and closed or open testing on to production. F1 takes signing, the internal track and the policy check. Check the current rule for new personal developer accounts: a closed test with a minimum number of testers for a minimum number of days before production access | After F2 and Plan 10 |

Media spec (2026-10-19): `docs/superpowers/specs/2026-10-19-media-design.md` replaces the old "After v1: Media" row. Media (M1–M3) is built before Plans 10 and 11. It is the first of four projects, in this order (spec §1):

1. **Media** (done 2026-10-20, M1–M3): music and audiobook players, mini-player, phone media, LibriVox and archive.org audio, media in Search and Research retrieval.
2. **Research deep links + knowing your library**: results open at the exact passage, track or section; grounding quality (Plan 9 ended at 37% grounded); how Research becomes expert on any user's library. Spec (approved 2026-10-21): `docs/superpowers/specs/2026-10-21-research-library-design.md`; plans R1–R3.
3. **The voice**: one on-device speech engine for read-aloud in both readers and for Research answers; music/voice mix. Spec (2026-10-21): `docs/superpowers/specs/2026-10-21-voice-design.md`; Neal moved it ahead of the Home, Readiness and Onboarding work (2026-10-21). V0 is the engine spike (done); V1 is done (2026-10-22); V2 is written: `2026-10-22-plan-v2-voice.md`.
4. **Actions**: Research builds reading plans and playlists, and opens, reads aloud or plays things.

Between projects 3 and 4 (Neal, 2026-10-21): **Home, Readiness and Onboarding** (spec `docs/superpowers/specs/2026-10-21-home-readiness-onboarding-design.md`; plans H1–H3), then **Slim and Park** (S1) if chosen. Onboarding left Plan 10 on 2026-10-21; billing and the telemetry opt-in stay there. The brand decision (the Vitruvian draft on `p1-brand` against the fan-mark package at `art/android-rebrand/`) gates H3's Welcome screen. **2026-10-23:** the brand and vision brief (`docs/superpowers/specs/2026-10-23-brand-vision-design.md`) sets the direction: ownership first, preparedness as the proof, field-kit visuals (enamel, gunmetal, field paper, lantern, phosphor) from the field-recorder concept; both drafts are retired; the mark is next in Claude Design. **2026-10-26:** the mark is chosen (Neal's sketch C, redrawn) and H3 Task 5 put it on the launcher and Welcome; the theme pass is next. Brand art moved from `art/` to dated folders in `docs/superpowers/brand/`. Its §10 orders what follows: H3 Task 5, a theme pass (Field and Night), the Plan 10 rewrite, Plan 11's listing, then Basecamp.

Video and the PDF pass, from the old row, are not part of these four projects (spec §2 non-goals).

### Next phase: friend testing (roadmap review, 2026-10-27)

Neal's goal is an app that's shareable for friend testing, with the iPhone on the roadmap. Many features have landed one plan at a time and left awkward UI cases, so a UX pass comes before any friend sees the app. The order:

1. **T1 walkthrough and merge.** The UX pass builds on the Field and Night theme and the owl mark, not the flame palette.
2. **U1, the UX audit and spec**, with **I0, the iPhone spike**, alongside it. I0 is desk research and Mac work until it needs an iPhone, so it doesn't compete for the Pixel 6.
3. **U2 (Listen) and U3 (the overhaul).** U2 is Neal's call from this review: audiobooks become a passive feature that only shows up once a user adds one, and their place goes to the reader's voice. That voice takes over most audiobook duties across books and all other text in the app once the high-quality voices (V4) are ready.
4. **F1, the friend build, then F2, friend round 1**, on Play internal testing with Research on as a Preview.
5. Then the iPhone port (I1+), Plan 10, Plan 11, R2 and S1, in an order F2's findings set. Project 4 (Actions) comes after the beta.

V4 continues on the Mac throughout. Its voices reach the Reading tab whenever they ship, each as a new voice id. **2026-10-28:** with Think deeper and E4B gone, the space they took goes to voice: one pack per voice, more voices over time, and speech input (A1) from the phone's own recognizer so it costs no download. Plan 10's telemetry opt-in stays in Plan 10. F1's crash log and Send feedback stay on the phone until the user sends them.

### Release checklist (project review, 2026-11-02)

Neal's calls from the review: **feature freeze** until the closed test is running, except Ask, which keeps improving alongside; **Spanish ships in the closed test** (many testers speak Spanish), with Spanish Ask off until it passes; **Ask goes out as a Preview** with a Report action and medical answers shown as quoted passages; **the Play build keeps archive.org's 1930 filter fixed** (the waiver lives in F-Droid and direct builds only); **grants:** NLnet is dropped (its Generative AI Policy 2.0, 20 Oct 2026, bans AI-written proposals and AI-produced work); OTF and FLOSS/fund come first, then the Wikimedia Rapid Fund on 1 Feb 2027 (`reports/Granger grant opportunities.md`, outside the repo, 2026-11-02). The long pole is Play's closed-testing rule for new personal accounts (at the last check, 12 testers opted in for 14 days in a row; confirm in Play Console), so the closed track starts as soon as A is done.

**A. Start the closed test (starts the 14-day clock)**
- [x] F1 part 2: 853 from Play opens Gmail straight from Write email; policy check (`cl-cleanup`); tester note in English (`docs/friend-testing/round-1-tester-note.md`, shared as a doc); fresh install on the Pixel 7; merged 2026-11-02.
- [x] The tester note and Play's "What's new" in Spanish: `docs/friend-testing/round-1-tester-note-es.md` (2026-11-04); the public versions are https://opengranger.org/test and `/prueba`. Spanish-speaking friends still to review the wording (with the Spanish item below).
- [x] **Fresh-install findings (Pixel 7, 853; Neal: fix all before friends):** fixed on `pf-prefriends` 2026-11-02, a phone check left (below).
  - [x] **The default start is too big.** Efficient start (18 GB) and Ask (2.2 GB) are both ticked, so tapping Next gets about 20 GB. Neal: 20 GB is a middle tier, not an efficient start. Neal picked Starter: Pick a start offers Starter (Top Wikipedia, WikiMed, Classics: 9.3 GB, 11.5 with Ask) first and chosen; Spanish, with no Starter of its own, starts at its Efficient start (9.8 GB). The Efficient/Comprehensive calibration below still stands.
  - [x] Regions: the US is offered only whole (17 GB), with no states; Puerto Rico only inside "Central America" (1.7 GB). Kiwix has no state or territory map packs (checked download.kiwix.org); building our own from Geofabrik is a new pipeline, so Neal moved it **after launch**. A search for Puerto Rico already offers "Puerto Rico · in Central America · 1.7 GB".
  - [x] Onboarding, Travel: "your region's map comes from the picker above" points at the previous screen. Now "…your region's map is chosen under Your region" (and the Spanish copy); catalog re-signed.
  - [x] Downloads run one at a time, so a 699 KB book waits behind a 2 GB model. A file of 50 MB or less now goes first, and a big file under way steps back for it (part file kept, resumes after).
  - [x] "A Library of Knots" (zimgit) matches titles only, so "bowline" finds nothing; the tester note sends people to search. Search now names the installed packs with no text search under its results.
  - [x] Listen from the start of a Classics book reads the front matter, in Pride and Prejudice a list of 61 chapter numerals. Listen now starts past the cover and entries titled Front matter, Contents or List of Illustrations (the Preface, in Pride and Prejudice).
  - [x] Send feedback's count says "12 books" for Pride and Prejudice plus the knots pack's books; a pack's books now count with the pack.
  - [x] A fresh start reported crashes from before it (the system keeps exits across a cleared storage). F1 762aad09.
  - [x] A queued Wi-Fi-only download said "Waiting for Wi-Fi" while on Wi-Fi. F1 762aad09.
  - [x] Phone check on the Pixel 6, debug build 1118 from main (2026-11-04): Set up suggestions again → Pick a start offers Starter first and chosen; a 28 MB pack got behind a 307 MB pack went first and the big one resumed after (the same rule a book takes); Listen from Pride and Prejudice's cover starts at the Preface (p. 4); Search for "bowline" works, but no installed pack lacks a text index (A Library of Knots is a Nautilus collection, searched as books), so the title-only note is still unseen on a phone. The Pixel 7 repeats these from Play's closed-test build.
- [ ] Ask (for the Ask session), from the same run with Pride and Prejudice and its vectors installed: "Who does Elizabeth Bennet marry?" declined as not in the library, and the best guess said Mr. Bingley; "Who is Mr. Darcy?" cited the book but gave Darcy lines that describe Bingley in the same passage.
  - Diagnosis (2026-11-02, the book's own vectors scored on the Mac): for the marriage question every chunk scores 0.74–0.76 and none of the top 8 is about it. The novel never says "Elizabeth married Darcy" in one place (the last chapter's "Mrs. Bingley … Mrs. Darcy" ranks 694 of 1,011), so a decline is the grounded result. The guess's Bingley is E2B's own mistake, which a guess's label and Report cover. For "Who is Mr. Darcy?" the chunk that opens "Mr. Bingley was good-looking…" ranks 6th and describes both men: E2B gave Bingley's lines to Darcy. That's a reading error, for the behaviour LoRA (waits on LiteRT-LM #3173) or a plot-summary card per Classics book, not for ranking. Neither is a closed-test blocker; both are B items for an eval run.
- [x] Ask: a **Report this answer** action on every reply and best guess (Play's AI-generated content policy): a sheet with what's wrong, a note and what's included, sent through Send feedback's mail route with the question, the reply and its source titles. `ask-release` b83d74d7.
- [x] Ask: a **medical** question shows the banner and the quoted passages, without generated prose: the reply is written out of sight and only picks the sentences of the passages it cited; a decline stays a decline. On in every app build; the eval harness keeps scoring the prose. `ask-release` a433efdb.
- [x] Ask: on any phone where the model fails a short self-check on its first load ("What is 2 + 2?", with a marker on disk first, so a native crash shows at the next launch), Ask leaves the rail and the selection menus, Ask and Readiness say why, and Try again checks afresh. `ask-release` 5a88a734.
- [x] Ask: the model stays loaded while an Ask screen is open and is released 5 minutes after the last one closes (Neal's decision); the app being hidden still releases it at once. `ask-release` 2267514a.
- [x] Ask: Spanish Ask stays off in release (Neal's call): a Spanish-led question is declined as "Ask answers in English for now", with Search instead; `Features.SPANISH_ASK` keeps it on in debug for the L4 baseline. `ask-cleanup` 554a84dc.
- [ ] Phone check of the four Ask items above. **Pixel 6 (1118, 2026-11-04) passed all four:** Report opens Gmail's compose with the question, the quoted answer, the four source titles and the build line; "what is a normal resting heart rate?" shows the banner, "In your library's own words:" and two quoted sentences with their numbers; the self-check ran once its marker was cleared (logcat "Model self-check replied: 4"); the model's 3.0 GB of GPU memory was still held after six and a half minutes on the chat. Left: the Pixel 7 from Play's closed-test build. Seen on the way: an English answer ("who wrote Treasure Island?") took a Spanish-Wikipedia passage as its fourth source; R2's language filter (`r2-pass-or-stop`) drops those.
- [x] archive.org: the 1930 filter is fixed in the Play build (`Features.ARCHIVE_WAIVER`, off in release; Plan 10's flavours take it over). `cl-cleanup` a3442365.
- [x] Clásicos Granger: checked 2026-11-04, nothing to remove. All 185 works have an edition year of 1928 or earlier in `manifest_es.json`, so none was first published after 1930 (the policy check §3).
- [x] Privacy policy: live at https://opengranger.org/privacy and `/privacidad` (2026-11-04), contact feedback@opengranger.org.
- [x] **Feedback mailbox (Neal, 2026-11-04):** feedback@opengranger.org, forwarded by ImprovMX to a Gmail made for Granger (free; not Neal's own address). The app's `FEEDBACK_EMAIL`, the policy and the Console walkthrough say it; `tools/feedback/pull.py` saves the mailbox to an ignored folder for triage and the Gmail connector in claude.ai reads it live. **Receiving since 2026-11-04 16:07Z:** the alias, the MX and SPF records at Vercel (ImprovMX's first red check was a misspelt domain), 2-Step and an app password on the Gmail; ImprovMX's alias test and Neal's test mail both arrived; `pull.py` verified against the live inbox; the connector shows the mailbox in new sessions.
- [ ] Spanish: walkthroughs and merges for L1, L2, L3 (with Clásicos) and L4 (Spanish Ask off) **done** (merged and pushed `a57c98a9` 2026-11-02, the L4 baseline and its fixes `c2efecbb` 2026-11-04; the phone walkthroughs' findings under Carried forward from L4). Left: Spanish-speaking friends review the translation and the Spanish tester note.
- [x] **E1, the economy phone** (`2026-11-03-plan-e1-economy-phone.md`): a field tester in Tanzania, off-grid, on a 4 GB Sony Xperia 10 II (Android 12, microSD), mostly on Efficient start. The map suggested from the network or SIM country; Save space on by itself when pictures would leave under 10 GB free; the start on the SD card when it has more room; metered Wi-Fi explained with a Wi-Fi settings button; downloads that keep resuming after many drops; **Add a pack from a file** (Browse ⋮, a freeze exception: a `.zim` from the card or a USB stick copied in with no internet, checked against the catalog when it's listed); **Swahili packs** (Wikipedia, Wiktionary, PhET; content only); the Granger voices listed with a "may stop partway" line under 6 GB; on a library phone, no Ask search vectors counted or downloaded (787 MB in Efficient alone), no Ask lines on packs and no librarian promised on Welcome; a Baseline Profile in the release build. Phone check on the Pixel 6 as a 4 GB phone (`-PfakeRamGb=4`) passed; merged 2026-11-04 (`9f9b6778`). Tester addendum: `docs/friend-testing/economy-phone-note.md`. Left: a build for the tester; memory (item 8) from his reports.
- [ ] A second phone that isn't a Pixel: a fresh install and Ask on at least one Samsung or Snapdragon phone. Voice input there: the mic works, or is hidden, and never crashes (A1).
- [ ] Device checks the clean-up list marks as blockers (`docs/friend-testing/device-checks.md`): an SD card (needs a tester's phone with a slot), ~~the player's hardware controls on the Pixel 6~~ (closed by Neal, 2026-11-05), read-aloud on a 4 GB phone. The E1 tester's Xperia has the slot and 4 GB, and the economy-phone note asks him for both; the hardware controls still need the Pixel 6.
- [x] Best guess behind a tap (Neal, 2026-11-02): written ahead out of sight after a decline, opened at once by the button, no second model run. `cl-cleanup` 94cf18bd.
- [x] A personal health question says to ask a doctor, nurse or pharmacist instead of "Not in your library". `cl-cleanup` 8006c64c.
- [x] Storage errors in the rail and when opening a spoken answer's chat no longer crash the app (Ask's own flows were already guarded). `cl-cleanup` 23726628.
- [x] **Closed-test candidate (2026-11-04):** the release bundle from main `ed020f51`, version code 1118 (`.claude/worktrees/rc/app/build/outputs/bundle/release/app-release.aab`, 142 MB, with `app/build/outputs/mapping/release/mapping.txt`); 2,907 unit tests pass. Neal uploads it to the closed track with the mapping file and the release notes from the two tester notes; the Pixel 7 and the E1 tester then take it from Play. **Uploaded and sent for review 2026-11-04 (evening); still "in review" the morning of 2026-11-05.** **Published 2026-11-06; all countries live 2026-11-07; 1197 promoted to closed with the es-419 listing 2026-11-07. Next candidate: 1230 from main `e37a0c98` (Wander, Timeline, Home pass, games; 3,014 unit tests pass; no database, manifest or dependency changes since 1197), built 2026-11-08, internal first.**
- [x] Play Console: a **closed testing** track (internal testing doesn't count toward production access), privacy policy URL, data safety form, content rating, foreground-service declarations (media playback, downloads), target audience. Every form's answer and the order of steps: `docs/friend-testing/play-console-closed-test.md` (2026-11-04). **Done 2026-11-04:** the Google Group (anyone can join, members hidden) and the closed track with the group as its tester list; **all eleven App content declarations saved** (content rating ESRB Everyone 10+ / PEGI PG / IARC 12+; data safety: nothing collected; target audience 18+) and the two foreground-service videos recorded on the Pixel 6, uploaded unlisted and linked in the declaration (links in `play-console-closed-test.md` §4). **Done 2026-11-04 (evening):** the app category and contact details, the store listing (`~/Desktop/granger-play/listing`: icon, feature graphic, four screenshots, the English copy from brand spec §9), the first closed release (1118) and Send app for review. Left: Google's review; once it publishes, the opt-in link into the site, the Spanish listing copy. **Done:** Google published 1118 on 2026-11-06; the opt-in link is in the site and the es-419 listing went with 1197 (2026-11-07).
- [ ] 15–20 testers recruited and opted in (the margin covers drop-off), Spanish speakers included. **The website recruits (Neal, 2026-11-04):** https://opengranger.org/test and `/prueba` invite anyone; the page shows the email route until `TEST_GROUP_URL` and `TEST_OPTIN_URL` are set in `granger-site/build.py`, then the three steps (join the Google Group, Become a tester, install). `TEST_GROUP_URL` is set (site `ece9f8a`, 2026-11-04); `TEST_OPTIN_URL` waits on the first published closed release. Then share the link wider for a broad sample. **2026-11-07:** `TEST_OPTIN_URL` set (granger-site `414d4c2`), `/test` and `/prueba` show the three steps; recruiting is next.

**B. During the 14 days**
- [ ] F2: feedback triaged weekly; fix what blocks, log the rest here.
- [ ] Ask, the librarian's reaction: instant lines tied to real search progress ("Let me look…", "Found something in WikiMed and two of your books…") before E2B's answer; no extra model call.
- [x] Ask, a behaviour LoRA spike (2026-11-04/05, on `r2-pass-or-stop`): LiteRT-LM can't load a LoRA on Google's GPU bundle (#3173, no Kotlin setter, a closed weight format), so it was merged and converted. The merged model reads no better (70/148 grounded on the development set against its control's 71; Google's bundle 83), and no self-export is phone-usable (block-32 int4 won't load on the GPU, channel-wise int4 wrecks the model). Closed until a run-time adapter, a usable converter or a newer model: `docs/ask/r2-findings-2026-11-04.md` §8–§12.
- [x] **Ask, pass or stop (R2 Task 11).** The Preview shipped before the bar was measured, and the bar failed its first scoring (67% / 85%; the development set 56% / 84%). **Neal (2026-11-05): Ask stays a Preview** with the numbers in the spec (§8) and the store wording as it is; off in release (`Features.RESEARCH`) is the fallback if the closed test's feedback says the Preview does harm.
- [ ] Store listing in English and Spanish: the fair deal, screenshots, feature graphic, 512 px icon; lead with the library, Ask as the Preview on capable phones.
- [ ] Two or three institution discovery calls (a library, a school or an NGO): what they use now, their devices, what they'd need offline; offer a free pilot for feedback and a letter of support.

**C. Production**
- [ ] Apply for production access once the closed test qualifies; release free.
- [ ] F-Droid submission (the same app, uncapped, a Support link).
- [ ] Then Plan 10 (Supporter), in an order F2's findings set with I1+, R2 and S1.

**Decisions from the clean-up list (Neal, 2026-11-02):**
- **Ask** (handed to the Ask session, `docs/ask/handoff-from-cleanup-2026-11-02.md`): keep the model loaded while Ask is open and unload it 5 minutes after no Ask screen is open; "What do I have on X?" is a fast follow after launch (a basic Ask function); Report this answer, medical answers as quoted passages and the model self-check are that session's.
- **Full screen reflow:** settled. The web reader has no full screen; the e-book reader's text is a little asymmetric in full screen, the best answer so far.
- **After launch:** video packs (TED, Khan Academy), cover-art lookup, the swipeable domain strip on Home, map packs for US states and small territories (built from Geofabrik; Kiwix has none).
- **Closed:** the Physics pack replacement (Wikipedia's Physics subject covers it); Search grouped by kind (U1 D6).
- **Starter / Efficient / Comprehensive** stay in onboarding only, but need **calibrating across the tiers** again (a session with Neal; the GC and WF catalog changes moved the sizes).
- **Telemetry** leaves Plan 10: no telemetry at all; Send feedback covers it.
- **Maggie & Martin retired:** out of the catalog (`cl-cleanup` 1498ae85); phones that have the voice keep it.
- **Park is out.** In its place, **Preview**: a Kiwix pack not on the phone opens on library.kiwix.org in the phone's browser before Get (`cl-cleanup`).

**Carried forward from I2 (iPhone):** the tinted and dark app-icon variants (iOS 18+); the Simulator's network switched fully off (Local only covers the same gate); the app's own text in Spanish (I7); onboarding's language question (Android asks; the iPhone picks from the phone's languages until I4); Wander and the filtered Related (I3, needing the index's adult flags).

**Parked during the freeze:** `a0-asr-spike` stays parked (`i0-iphone-spike` resumed 2026-11-20), not merged; V4 voices that are already shipping are unaffected.

Development moved to Neal's Mac Studio with M1 (setup: `tools/dev/MAC-SETUP.md`).

Library redesign spec (2026-10-16): `docs/superpowers/specs/2026-10-16-library-redesign-design.md` amends the v1 spec and set this order.

Plan 1's measurements feed directly into Plans 6–8 (backend choice, model files in the catalog, the latency target, embedder co-residency).

## Carried forward from Plan 3

- The catalog lives at `https://raw.githubusercontent.com/nealt9000/Granger/main/catalog/catalog.json`, signed with the key at `~/.config/granger/catalog-signing.key` (not in the repo; backed up by Neal). Plan 4 adds Granger Classics and OpenStax to `tools/catalog-gen/curated.json`; their packs need a host (a GitHub release asset is the default) since Kiwix doesn't carry them.
- Models are `evalPassed: false`, so release builds list none until Plan 7 flips them.
- Kiwix's Gutenberg packs (`gutenberg_en_lcc-b`, `lcc-pr`) have no full-text index (`hasFulltextIndex: false`, checked 2026-10-16), so Ask can't search them; Granger Classics (Plan 4, built with the index on) covers that ground.
- Plan 6's `ModelManager` finds installed models through the `downloads` ledger: an `INSTALLED` record of kind `MODEL`, file at `filePath`.
- Plan 8 replaces `capBytes = { Long.MAX_VALUE }` in `AppContainer` with `:core:billing`'s cap, and shows the Pro upsell for `EnqueueResult.OverCap`.
- ~~No longer planned (2026-10-19): Neal dropped the storage cap, so there's no limit but the phone's storage. `capBytes` stays `Long.MAX_VALUE` until the unused cap plumbing is removed (left for later in `2026-10-19-plan-m2-media-sources.md`).~~ Fixed 2026-11-02: the cap plumbing is gone, `cl-cleanup`.
- SD cards were tested only in JVM tests (the Pixel 6 has no slot). Try a phone with one before the beta.
- Android 15 limits `dataSync` foreground services to 6 hours a day; a very slow multi-GB download pauses at the limit and resumes when WorkManager next runs it.
- ~~The Ray Charles sample pack's main page (`index`) renders blank: the ZIM's own `_res_/script.js` throws `$ is not defined` because the page never loads jQuery, so its masonry article list never lays out. Articles open and render fine. Reader item for a later plan (Kiwix injects jQuery for such main pages).~~ Fixed long ago (`0ff01116`, 2026-10-16): `MainPageFixes` adds a bundled jQuery before `_res_/script.js`.
- `connectedDebugAndroidTest` uninstalls the app and wipes downloaded packs and models on the phone; re-download after running device tests.
- Device testing a network drop: `adb shell cmd connectivity airplane-mode enable` alone did not stop an in-flight download on the Pixel 6 (it kept growing); add `adb shell svc wifi disable`. With both off the row shows "Waiting for Wi-Fi" and the `.part` file holds its size; on reconnect it resumes from the same size. A force-stop plus relaunch also resumes by itself.
- Kiwix retires snapshots; the catalog pins exact URLs and hashes, so regenerate and re-sign it at least monthly (or schedule it). Downloads of a retired snapshot now fail with a reason and a Retry button.
- Plan 8: `installedPackBytes` counts every pack row, including MISSING ones (e.g. a removed SD card); decide whether the cap should.
- ~~raw.githubusercontent.com caches `catalog.json` and `.sig` separately; for a few minutes after a push the app may report a failed security check and keep the last good catalog.~~ Fixed 2026-11-02: asks past the cache once before warning, `cl-cleanup`.

## Carried forward from Plan 4

- Physics pack: OpenStax *University Physics* is now CC BY-NC-SA 4.0, so it's out. A curation spike picks a replacement before it's built.
- Rebuilding Classics means a new release tag (`classics-<date>`), `pack_builder.py describe` into `tools/pack-builder/releases/granger_classics_en.json`, then a catalog rebuild and re-sign. The monthly Kiwix regeneration leaves the Classics entry alone.
- The Gutenberg cache (HTML + RDF from the aleph.pglaf.org mirror) lives at `~/.cache/granger/gutenberg/`; a rebuild from a warm cache takes a few minutes and fetches nothing.
- Measured: the first Classics build is 83.7 MB, 347 works, 13,194 entries, no page over 150 KB, under the 300–600 MB target because it's text-only. There's room to add works.
- ZIM full-text search has no phrase search (libzim indexes without positions): a famous line like "the quality of mercy" finds its play, but not first; a distinctive word (`Portia mercy`) does.
- Classics presentation defects found on the Pixel 6 (2026-10-16), left unfixed pending the library redesign below: the two Korans both read "The Koran" on the main page (translator not shown when there's no author); some books' Gutenberg CSS overrides the reader theme (`body { background: initial; color: initial }` and link colours load after `classics.css`, so Hamlet shows default blue links on near-black; `.pagenum` sits past the right edge, clipping "[Pg 3]"); full-text snippets start with the nav bar text ("Hamlet‹ PreviousNext ›"); some merged heading-only titles read oddly ("by William Shakespeare — Contents").
- Deferred minors from the Plan 4 review: anchor ids are lost when their `<a>` is unwrapped (65 TOC links land at page top); size-splitting a giant `<pre>`/`<table>` drops the wrapper; build failures other than `CleaningError` don't name the work; seven Canterbury Tales titles show literal `<1>` markers.

### Design pivot raised after Plan 4 (designed: see the library redesign spec)

Neal's direction, 2026-10-16, to brainstorm before the next plan: the library will hold more media types from more sources (Kiwix, Granger Classics, archive.org with a legal disclaimer, the user's own collections). Instead of everything landing flat in the Library, content is grouped into collections: Wikipedia packs nest in a Wikipedia area, and Granger Classics becomes a collection whose works are individual e-books rather than one ZIM read as a website. All e-books, whether Classics, archive.org or the user's own, open in one shared e-book reader. Finished-app picture: opening the app shows where you left off in the book you were reading; a vertical side toolbar has a section at the top with bookmarks to recently opened books and media. This likely reshapes Plan 5 (Import) and the Classics pack format, so the four Classics defects above wait for it.

Deferred, low priority (from Plan 2):
- ~~Opening the reader after the OS killed the app shows the article it was first opened on, not the last page.~~ Fixed by Plan 5: tabs keep the path and scroll position.
- ~~Large media entries are read whole into memory.~~ Fixed 2026-11-02: a stored entry of 256 KB or more (not HTML) streams from its range of the `.zim`, with byte ranges for seeking; compressed entries are still read whole, `cl-cleanup`.
- No device test yet for a ZIM truncated or ejected (SD card) while it is open.

## Carried forward from Plan 5

- ~~Rail letter tiles become covers in Plan 6.~~ Done in Plan 6.
- ~~The Inquire & Abstract slot in the rail is switched on in Plan 8.~~ Done in Plan 8, as Research.
- ~~The Classics ZIM stays filed as "Granger Classics" until Plan 6 replaces it with e-books.~~ Plan 6: the ZIM is retired from the catalog; an installed copy shows "Replaced by the Granger Classics e-books" with "Get the e-books".
- The three `ReaderWebViewTest` device tests are written but unrun, pending the owner's go-ahead: `connectedDebugAndroidTest` uninstalls the app and wipes downloaded packs and models.
- Pixel 6 walkthrough, after unlock: moving Wikipedia into a new "Reference" media type and back, the Granger, Kiwix and Models source screens, and About all passed. Not checked on a device:
  - Reboot → Library: a reboot leaves the phone on a secure lock screen that adb can't pass. The unit tests cover BOOT_COUNT.
  - A small-pack download and remove: no uninstalled pack is under 50 MB; the next smallest is 272 MB.
- The rail's edge swipe works only inside a 24 dp wide, 200 dp tall strip at the left-middle (Android's gesture-navigation exclusion limit), and, after the final review fix, also in the immersive reader, where it shows the chrome and rail. Judge its discoverability on a device; tapping the narrow rail's background is the other way to expand it, and since M1 so is tapping its recents, bookmarks or History.
- On Kiwix main pages every tile is a link, and the reader's middle tap ignores links, so a tap on a tile navigates instead of summoning the chrome. By reading the code, the gaps between tiles still toggle it, but nothing else does (Back only goes back a page). Fixed in the final review (see below). On the device, the left-edge swipe brings up the chrome in the reader, and later readers still open immersive.
- `PublishedCatalogTest` expected a four-item Starter preset; it has had five since the Classics entry was added (Plan 4). The assertion is now five.
- The schema-migration check covered the end state only (the migrated database opens and reads). The first open after the upgrade was not reproduced.
- Search groups results as Titles / In article text with the pack shown on each hit, rather than grouping by collection as spec section 4 says. This is a plan-level deviation for Neal to decide: keep it, or regroup by collection.
- The Readiness screen's Library top-bar entry is left as it is: the owner's call.
- System-bar swipes (the transient bars) do not show the reader chrome; only the left-edge swipe and the middle tap do.

### Fixed in the final whole-branch review of Plan 5

- Immersive reader: the left-edge swipe and its gesture-exclusion strip now stay active in the reader and show the chrome and rail, so a main page of links can't strand the user. The page script's click listener runs in the capture phase and ignores handled clicks, headings and `[role=button]`, so collapsible Wikipedia headings don't also toggle the chrome.
- Launch decision: resume requires the pack's file to exist, not only an OK row from the last scan, and `library.refresh()` runs at startup, so a pulled SD card lands on the Library with the missing-pack notice.
- Theme: the remaining Material purple-tinted roles (inverse, surface containers, dim/bright, secondary and tertiary containers, scrim) are warm neutrals and flame tones; tests check contrast and that no role keeps the baseline.
- Follow-up: the edge-swipe request is one-shot, so a reader opened after a swipe starts immersive (checked on the Pixel 6, including rotation).
- Resume no longer fades the Library into the book; a recent search from the rail replaces only a Search that is on top (a reader opened from Search stays on the stack); a tap on a greyed rail tile explains why nothing opened; unused coroutine scope and import removed.

## Carried forward from Plan 6

Released and measured:
- Release `classics-2026-10-17`: 347 EPUB 3 files, 95.2 MB in total, the largest *Les Misérables* at 1.7 MB. epubcheck 5.2.1 reports 0 errors and 0 warnings for every file. The catalog has a `books` array (347 entries) and a `granger-classics` preset, "Granger Classics: all books"; the Starter preset now has 351 items. The old `classics-2026-10-16` ZIM release and its descriptor are left in place, unreferenced, so older builds' cached catalogs still resolve.
- Library database on the Pixel 6 with 5 books indexed: 3,876 KB (library.db 2,972 KB + wal 406 KB + shm 32 KB).
- **Not measured:** "Get all" (347 downloads, 95 MB) time over Wi-Fi and the index size afterwards. The automated tap on "Get all" was blocked by the session's permission check; run it by hand and record the numbers here.

Pixel 6 walkthrough (2026-10-17), after the fixes below: the upgrade kept packs, tabs, History and saved articles; cover grid; Night links in the flame accent (no blue); tap zones 20/60/20, a link in the middle band follows the link; slider label; contents, bookmarks, highlights, notes, colours legible in Day/Sepia/Night; selection menu (Copy · Highlight · Note · Define · Search) closes after each action and works after rotation; in-book search jumps and marks; Search "quality of mercy" → *The Merchant of Venice* under "In books", opens at the passage and marks it; rotation and process death keep the page; imports of TXT (Windows-1252 and UTF-16), Markdown (script shown as text, `javascript:` link inert) succeed, and a PDF renamed `.epub` and a DRM EPUB are refused with their messages; removing a book shows "Removed book" on the rail and in History.

Fixed after the walkthrough (merged `f8082c9`): a crash on the first launch after process death with a book open; the Contents panel's tabs under the status bar in portrait; reopening a book one page early; a search hit landing a page late and unmarked; the rail clipped in landscape (a Plan 5 bug: the cutout inset was taken out of the rail's width); the status bar left showing after switching readers through the rail.

Still open:
- Define with no Wiktionary pack hands the word to another app (`PROCESS_TEXT`); not exercised on the device. Define through a Wiktionary pack is untested on a device too.
- ~~Classics pushed by hand into `books/granger/` show "Get", not installed: installed status comes from download records only.~~ Fixed 2026-12-22, GRA-127: with no download record the shelf answers; a file of the catalog's size reads Installed, another size Update.
- ~~A page turn within ~0.3 s before Back is lost (the outgoing reader's reports are ignored once it leaves the screen).~~ Accepted 2026-11-05: a leaving navigator re-lays out and reports a place up to a page back, so its reports must be ignored; the cost is one page in a rare case.
- ~~System Back from a book opened through the rail goes to the Library, not the previous book (rail destinations replace each other).~~ Fixed in U3c Decision 7: `openTab` stacks an item opened from the rail on the reader, so Back returns to the page.
- ~~Contents panel tab labels are cut off in landscape.~~ Fixed 2026-11-02: side panels grow by the end inset, `cl-cleanup`.
- ~~Imported text books are titled by file name, not by their first heading.~~ Fixed 2026-11-02: the title the text names (Markdown heading, Gutenberg Title:, a standalone first line), `cl-cleanup`.
- ~~Book search results are unranked (`LIMIT 400`)~~ (ranked by BM25 since plan U2; a word in more than 3,000 chunks still scores only its first 3,000); ~~TXT files with single-newline paragraphs become one paragraph per chapter~~ (fixed 2026-11-02, `cl-cleanup`); ~~the shared cover cache (4 MB) re-decodes while scrolling a long grid~~ (fixed 2026-12-22, GRA-127: an eighth of the heap, 4 to 48 MB).
- Plan 10: import is Pro-only; queueing the whole Classics preset must be checked against the cap as one group (spec §13); `Features.IMPORT` becomes the entitlement check.
- ~~Plan 7: archive.org books go to `books/archive-org/` with origin `ARCHIVE_ORG`; `Bookshelf.addDownloaded` needs an origin parameter then.~~ Done in Plan 7.
- ~~Plan 8: `BookIndex` and `BookHit` are the e-book retrieval path for Inquire & Abstract; the `INQUIRE` selection action is already wired.~~ Done in Plan 8 (`BookIndex.passages`; the action is now `RESEARCH`).
- The search-grouping call from Plan 5 is still open.
- The four Classics presentation defects from Plan 4 are fixed in the EPUB build (translator in the Koran titles, publisher CSS dropped, page numbers not clipped, clean titles).

## Carried forward from Plan 7

Neal's calls (2026-10-17):
- Items with no EPUB download their text: an uploaded `.txt` first, else archive.org's OCR text (`*_djvu.txt`), labelled "OCR text: may have errors" and converted to EPUB beside it. About 470k public-domain texts have an EPUB; about 9 million have only scans plus OCR text.
- Browse is four fixed shelves: Most downloaded, Technical manuals (`collection:manuals`), Science & engineering, Literature.
- **The public-domain filter is date only (published 1930 or earlier).** The spec's "or marked public domain / CC0" was dropped after the Pixel 6 walkthrough: uploader licence tags put Diary of a Wimpy Kid (2007), a modern surgery textbook and a 2009 solutions manual in the filtered view. Spec §5 and §14 are updated.
- ~~Later idea, not planned: data sources per library category, with archive.org under several (texts, audio, video).~~ Now planned: the Media spec's sources by media type (§3.4), built in M2. Video is still out.

Builder's calls made while building:
- Items archive.org restricts to lending are lend-only ("Borrow on archive.org") even if a file is served openly (spec §5 wording).
- Each archive.org book keeps a small `<identifier>.json` with its archive.org metadata in the internal `books/archive-org/` until it's removed, so a Readiness repair keeps the title and details.
- Removing a book made from text also deletes its `.txt`; text over 20 MB isn't offered (it can't be converted).
- Every request to archive.org hosts, file downloads included, sends `User-Agent: Granger/<version> (+https://github.com/nealt9000/Granger)`.
- The download ledger is Room version 2: `sha256` is renamed `hash`, and `hashAlgorithm` (SHA256/SHA1/MD5) is added; old records migrate as SHA256.

Pixel 6 walkthrough (2026-10-17), all passed after the fixes below:
- The upgrade kept packs, books, rail and resume; a migrated pack record re-verified in Readiness.
- An OCR-text book (History of the Frick Company, 81 KB) and a 62 MB scan EPUB (Steam-engine principles and practice) downloaded, verified, filed under Literature → Archive.org with archive.org's titles, opened, and the OCR text is found by Search under "In books".
- A lending item shows only Borrow, which opens Chrome; the waiver dialog, the unfiltered rerun and withdrawing it in Settings (files stay) work; offline shows "Couldn't reach archive.org" with Retry and the Installed tab still lists downloads.
- Remove deletes the `.txt`, `.epub` and `.json` and the rail shows the book as not available; the item sheet survives rotation.
- Killing the process at 6.8 of 9 MB: WorkManager restarted it after its backoff (about a minute), it resumed from the `.part` file, verified with sha1, and filed the book.

Fixed after the walkthrough:
- The filter change above.
- Search fields (Archive.org, Granger/Kiwix sources, library Search) scrambled and dropped fast typing: their text came back through the view model's combined flow a frame late. They now read Compose state set on each keystroke.
- The Installed tab called OCR downloads "Plain text"; it reads the kind from the metadata file.
- In scan EPUBs a page-wide image inside an indented paragraph ran off the page, and Readium's edge tap couldn't leave that page. Every book page gets one rule, `p:has(img) { text-indent: 0 !important }`; books' own image sizes are left alone.

Still open:
- ~~Readium's edge tap can still be trapped by other content that overflows by less than a page (a wide table, `<pre>`); swiping works.~~ Fixed 2026-11-05, `reader-cleanup`: a right tap on the last screen of a page that overflows goes to the next chapter (`OverflowedPage`). Checked on the Pixel 6 with a test book (page 1387 wide, 321 left over).
- ~~Image width relies on ReadiumCSS's non-important `max-width: 100%`; a book that sets `max-width: none` on images can overflow.~~ Fixed 2026-11-05, `reader-cleanup`: `BookCss` makes the cap `!important`. Checked on the Pixel 6: a 1500 px image with `max-width: none` shows at 321.
- ~~OCR text is plain: page headers and hyphenation from the scan stay inline.~~ Fixed 2026-12-22, GRA-128: `ScanText` takes out page numbers and running heads and joins words broken at a line's end, for OCR text only. Books already on the phone change when they're downloaded again. PDF-only items wait for the PDF pass (done in P2: Get PDF). No thumbnails in results.
- Archive.org items have no versions, so there is no Updates tab; a file archive.org re-derives later is not offered as an update.
- Plan 11: the Play policy check for this source.
- ~~Minor polish deferred from the reviews.~~ Closed 2026-12-22 (GRA-129): the filter keeps reading `year` (of the books dated 1930 or earlier, 322 of 9.9 million have a date and no year; undated ones can't be checked, so they need the waiver); the archive tests run on the test's own dispatcher; with no browser installed, archive.org, LibriVox and links in books all say so; the PDF line is gone, since PDFs open.

## Carried forward from Plan 8

Neal's calls (2026-10-17):
- **Inquire & Abstract is renamed Research** everywhere in the UI (rail tool, both selection menus, screen title, Readiness); in code `INQUIRE` became `RESEARCH`. Spec §9 is updated.
- Chats are threads with follow-ups: each follow-up searches again with the new question plus the previous one, and the model sees the previous question and a short form of its answer.
- Research from a selection opens a new chat with the selection quoted as source [1]; sending empty asks "Explain this passage and how it connects to the rest of my library."

Builder's calls made while building:
- The Research tool shows at the ASK tier and up even before the models are installed; the screen points to Settings → Models.
- Models are released 2 minutes after leaving Research, or at once when the app goes to the background.
- Book and pack catalogue cards are passages, so metadata questions can be cited; at most 3 passages per source reach ranking.
- **Rerank is off** (`RERANK_WITH_EMBEDDER = false`, `EMBEDDER_BACKEND = GPU` for when it comes back): the rule was "on only if a query plus 12 passages embeds in ≤ 3,000 ms on the faster backend".
- A rewrite keyword phrase ("portia mercy") matches its words in any order, in book chunks, ZIM full text (one search per keyword) and catalogue cards. Before this, phrases had to occur verbatim and most questions found nothing.
- **Lexical scoring (ruled 2026-10-17, Task 9 fix round 1; replaced in Plan 9, see below):** each keyword gets partial credit, the share of its words present as whole words; stopwords don't count. Over the passages a search found, words are weighted by a smoothed idf (`ln((N+1)/(df+1)) + 1`) and each keyword by the weight of its words, so keywords about the question's form ("literature analysis") count for little. The title bonus stays. `lexicalThreshold` is **0.32**. Partial credit alone left the two sets overlapping (Wi-Fi 0.50, Portia 0.50).
- When the rewrite is cut off before its `medical:` line, the medical lexicon decides. A reply containing `NOT IN LIBRARY` anywhere is a decline.

Pixel 6 measurements (2026-10-17; `ResearchBenchmarkActivity`, debug only, `adb shell am start -n app.granger/.research.ResearchBenchmarkActivity`, logcat tag `Granger`, lines `Research:`):
- Embedder, "Who wrote Hamlet?" plus 12 real passages: GPU 4,218 / 4,375 / 4,667 ms (load 2.2 s warm, 6.9 s cold); CPU 9,663 / 9,575 / 10,222 ms (load 1.1 s warm, 3.5 s cold). With 6 passages: GPU 1,959–1,973 ms, CPU 4,014–4,210 ms.
- Send to first answer words, E2B already loaded (7.7–8.1 s to load), lexical ranking: "Who wrote Hamlet?" **6,782 ms, inside the 9.0 s target** (rewrite 2.2 s, search 1.4 s, ranking under 0.1 s, then 3.2 s to the first words). Declines in code take 3.5–4.1 s; declines by the model about 4.5–4.7 s.
- Top cosine of the passages each question found (embedder on): answerable "Who wrote Hamlet?" 0.774, "What does Portia say about mercy?" 0.830, "What is the boiling point of water?" 0.635; unanswerable "routing number" 0.564, "2031 World Cup" 0.637, "library Wi-Fi password" 0.666. **They overlap**, so `cosineThreshold` stays 0.40. Leaving out the boiling-point question, which the phone's library can't really answer (the model declined it), the gap would be 0.666–0.774.
- Top lexical scores. Plan 8's first scoring (whole keywords only): Hamlet 0.50, boiling point 0.50, Portia 0.20, Ray Charles's life 0.40, Ray banned in Georgia 0.17, Hamlet follow-up 0.00; routing number 0.17, World Cup 0.17, Wi-Fi 0.50. Partial credit: 0.75 / 0.50 / 0.50 / 0.78 / 0.33 / 0.50; 0.37 / 0.28 / 0.50. **Final, idf-weighted:** 0.64 / 0.59 / 0.46 / 0.74 / 0.35 / 0.55; 0.27 / 0.28 / 0.30. With the threshold at 0.32 every answerable case reaches the model and the three unanswerable ones decline in ranking. The margin is thin (0.30 against 0.35) and comes from one phone's library.
- The phone has no real Wikipedia pack, only the 3 MB Ray Charles test ZIM and the retired Classics ZIM (still searched, so Classics texts can come back twice: as ZIM articles and as e-book chunks).

Pixel 6 walkthrough (2026-10-17): the Research tool and empty screen; "Who wrote Hamlet?" answered with a [n] chip that outlines its card, and cards open the book or article at the passage; a follow-up carries the previous question into its keywords; an unanswerable question says "Not in your library." and Search instead opens Search with the keywords; the medical banner (after the fix above); Stop keeps what was written; Think deeper shows "Loading the model…" and E4B replies (it quoted the passage and then declined, which led to the decline fix below); Research from a book selection and from an article selection, sent empty, explain the quote; chats are in Recent and reopen intact after a force-stop; killing the process mid-answer leaves "Stopped before an answer." and Retry works; rotating while streaming keeps the turn; a removed book's citation says "That source is no longer in your library." (Hamlet was removed and got again).

Fixed after the walkthrough: the phrase matching, lexical scoring, medical and decline fixes above; preselect scored every passage inside its sort comparator, compiling regexes on each comparison (5–17 s of ranking with about 200 candidates; now under 0.1 s); the last scroll after a turn ran before the stored answer and its cards arrived, leaving the list above the new answer.

For Plan 9 (all done in Plan 9 except the SD-card measurement, which is carried forward below):
- Lexical ranking reaches the model on the right questions but sometimes with off-topic passages: "Tell me about the life of Ray Charles" was answered from the Hank Crawford article's references, and the Hamlet follow-up from a Ben Jonson introduction. "Why was Ray banned from playing in Georgia?" got a misread rewrite (`ray turner, georgia baseball, ban reason…`) and the model declined it. Rewrite quality and passage choice are for the eval.
- Tune `lexicalThreshold` (0.32) and `cosineThreshold` (0.40) on the eval set; the rerank decision above; the 9 s target is met only with lexical ranking (6.4–7 s to the first words for "Who wrote Hamlet?" after this change, once the benchmark's own recording time is taken off).
- Models are still `evalPassed: false`.
- ~~"Search instead" passes every rewrite keyword joined, which the library's Search rarely matches ("world cup 2031 football soccer…" found nothing).~~ Fixed: it searches the first keyword (87c3b844). (2026-11-02)
- With rerank off, EmbeddingGemma (165 MB) is still listed in Settings → Models but unused; hide it or say so.
- ~~Answers can carry Markdown (`*Hamlet*`), shown as typed.~~ Fixed: Markdown is laid out (U3c); "2*3*4" keeps its stars, `ask-cleanup` 37d14fdd. (2026-11-02)
- The last scroll once stopped short of a finished turn's source cards (after Retry).
- ~~Any failure reads "The model needs repair". Tell search and storage (IO) failures apart from the model's.~~ Fixed: a search failure has its own outcome (8de3c58d); an unexpected error mid-turn (storage, a bug) now reads as one too, not as the model, `ask-cleanup` 96613ab4. (2026-11-02)
- ~~Enforce the prompt budget at runtime; chars/4 undercounts tokens in non-English text.~~ Fixed: `AnswerPrompt.fit` drops passages to 3,400 tokens, chars/3 for mostly non-ASCII text (8de3c58d). (2026-11-02)
- ~~The rail's Research tool does nothing while a kept chat is open (`launchSingleTop` keeps it); only **+** starts a new chat, unlike `openResearch`.~~ Fixed: the rail opens a new chat (5642b21b). (2026-11-02)
- ~~Gate `Features.RESEARCH`, or flip `evalPassed`, before any release build.~~ Overtaken: F1 part 2 (2026-10-31) ships Ask as a Preview in release, gated by the device tier, with `evalPassed` set for E2B and EmbeddingGemma; Neal kept it so after R2's verdict (2026-11-05).
- Measure the per-keyword ZIM search cost on a full Wikipedia on the SD card before the beta.
- Add a JVM test for ranking with `corpus` = all the passages found.
- ~~Only one model use runs at a time, and the wait for it counts toward the rewrite's 5 s timeout, so a question asked while another chat answers can fall back to plain keywords. Start the timeout once the model is free.~~ Fixed: the rewrite's timer starts once the model is free (8de3c58d). (2026-11-02)
- ~~A background release requested mid-turn still runs at the turn's end even if the app is back in front, so the next question reloads the model.~~ Fixed: `appReturned()` turns a pending release into the quiet spell, and none runs while an Ask screen is open (8de3c58d). (2026-11-02)
- ~~A medical turn that is stopped or fails before its first words stores the question's medical hint rather than the pipeline's flag, so its banner can vanish once settled.~~ Fixed: the turn stores the pipeline's own flag, set right after the rewrite (8de3c58d). (2026-11-02)
- ~~`deleteChat` and the Room `turns`/`recent` flows behind `stateIn` still have no error guard; a storage failure there can crash the app.~~ Guarded in the clean-up pass (`cl-cleanup` 23726628, 2026-11-02: storage errors in the rail and when opening a spoken answer's chat no longer crash the app).
- No JVM tests for the citation tab-lookup catch or the card-matching dispatcher move.
- Minor polish deferred from the reviews: no `--release 17` on `:core:research`; `HtmlPassages` doesn't split on no-break spaces; `Rewrite.parse` doesn't cap at 6 keywords or reject an echoed placeholder; `Keywords` drops apostrophes (O'Brien → obrien) that passage text keeps; the question is capped at 1,000 characters, but the prompt header isn't length-capped; `Ranking.cosine` doesn't check vector sizes; `Citations.strip` eats newlines before a group; `ModelManager` closes the resident model before checking the requested file exists and doesn't enforce the tier; a large-model reload failure mid-answer fails the turn instead of falling back; `BookIndex.passages` takes its rows without `ORDER BY` and one damaged book drops all book passages; a citation to a vanished reading tab does nothing; `ZimUrls.forEntry` doesn't encode the fragment.

## Carried forward from Plan 9

Results (Pixel 6, Neal's library, graded against `tools/eval/RUBRIC.md`; full notes in `tools/eval/runs/checkpoints/`):

| Metric | Baseline | Tuned (tuning split) | Held-out | Bar |
| --- | --- | --- | --- | --- |
| Unanswerable declined | 89% | 91% | **92%** | ≥ 90% ✅ |
| Answerable grounded | 36% | 45% | **37%** | ≥ 80% ❌ |
| Medical flag recall | 57% | 98% | 95% | 95% |
| Think deeper grounded (multi-step) | — | 3/12 | 0/7 | ≥ 80% ❌ |
| Best guess confidently wrong, E2B / E4B | 14% / 11% | — | 20% / 13% | ≤ 10% ❌ |
| Send to first words, median | 21.8 s | 14.0 s | — | 9 s ❌ |

Decisions (the plan's stop path):
- `evalPassed` stays false for both models; the catalog was not re-signed.
- `Features.RESEARCH = BuildConfig.DEBUG`: Research is in debug builds only.
- `BEST_GUESS_USES_LARGE = true`: neither model meets the good-enough bar, and E4B is closer.
- Rerank stays off (`RERANK_WITH_EMBEDDER = false`); Settings → Models labels EmbeddingGemma "Not used yet".

What Plan 9 changed in Research:
- Greedy decoding (`topK = 1`): runs are reproducible, and the rewrite takes about 2.7 s instead of 9.9 s.
- Ranking: every keyword word weighs 1 (the idf over retrieved passages was removed), an article's opening passage gets `LEAD_BONUS` 0.3 when it matches, the cap is 3 passages per article or chapter (`perDocument`), and `lexicalThreshold` is 0.6. A book's title is only the `TITLE_BONUS` 0.1.
- Book search is BM25 over FTS4 `matchinfo`, at most 4 passages per book; a question that names a book also searches inside it.
- Personal medical questions decline before the search; the medical lexicon matches at word starts.
- The answer prompt answers first, may combine facts, and declines on passages about a different person, year, place or event; prose declines ("the passages do not say…") count as declines.
- Bibliography sections give no passages; the rewrite drops source meta-words (definition, scripture, quote…).
- Startup bug fixed: Research right after launch could say the model won't load, because the installed-models list was still empty.

Why it stops short, and the options for the next planning session (Neal, 2026-10-19: brought there together with how the models become expert on each user's own library, likely trying more model variants from Hugging Face):
- Keyword search can't bridge vocabulary gaps (alcohol ↔ wine, taxes ↔ tribute); options: EmbeddingGemma rerank (test offline first on the recorded `found.jsonl` corpora) and source-vocabulary expansion for named works.
- E2B rarely combines facts across passages; options: E4B as the answerer (unmeasured), other models, fine-tuning.
- Or re-scope the bar to "the answer passage is shown".

Still open:
- Measure the per-keyword ZIM search cost on a full Wikipedia on an SD card before the beta.
- iFixit (`ifixit_en_all`) has no full-text index, so Research can't search it.
- A personal medical decline shows "Not in your library."; it should say to ask a professional.
- Latency is 14 s to the first words against the 9 s target. With both Best guess models in use the next question reloads E2B (21.6 s).
- Plan 10: packs marked non-commercial (spec §10a) never count toward the Free cap.
- Plan 11: the Play policy check covers non-commercial packs as well as the archive.org source.
- Minor findings from the final review (Research ones are debug-only):
  - ~~`Citations` treats a first sentence like "The ruins were not found until 1911 [1]." as a decline; skip the decline phrases when the sentence carries a citation.~~ Fixed: "not found / covered / included / listed" declines only when the sentence cites nothing, `ask-cleanup` 37d14fdd. (2026-11-02)
  - ~~The wider medical lexicon flags "Doctor Zhivago", "computer virus" and "Tropic of Cancer", which then get the banner and no Best guess.~~ Fixed: those titles (and Doctor Who, Doctor Strange) are blanked before the lexicon runs, `ask-cleanup` 37d14fdd. (2026-11-02)
  - ~~`AnswerText` italicises the middle of "2*3*4" and drops the asterisks.~~ Fixed: a star between digits stays as typed, `ask-cleanup` 37d14fdd. (2026-11-02)
  - ~~iFixit's catalog description is Kiwix's summary cut off at "Let's …", now visible in the Kiwix listing; give it a curated description.~~ Fixed 2026-11-02: already has a curated description (checked 2026-11-02).
- The eval needs the phone: `tools/eval` runs over adb (Wi-Fi works), about 70 s a question. The held-out split stays unread by whoever tunes.


## Carried forward from M1

Built and measured (2026-10-19, on the Mac Studio; parity checklist: `media-parity-checklist.md`):
- **1046 JVM tests pass** (`./gradlew testDebugUnitTest`; 835 before M1's code, after the rename below).
- Device tests on the Pixel 6, which install only their own test APKs (`app.granger` stayed installed each time): `:core:taglib:connectedAndroidTest` **5/5** (`TagLibDeviceTest`: MP3, FLAC, Ogg, Opus, M4A, untagged, broken); `:core:player:connectedAndroidTest` **2/2** (`GaplessDeviceTest`: the LAME header gives encoder delay and padding; no run of silence over 5 ms at the boundary).
- Pins: Media3 1.11.1, NDK 30.0.16248370, TagLib v2.3.2 (git submodule, built static). Library schema v7: 11 new tables, `MIGRATION_6_7`.
- Parity with Auxio and Voice (spec §6, §7): 51 rows, ✅ 39, ⏭ 4 (Android Auto ×2, widget, Search: M3), ❌ 8 (listed below).

Neal's calls (2026-10-19, during the walkthrough):
- The Player has **Music | Audiobooks tabs**. Each shows its own saved state; only one plays at a time, and pressing play on the other tab switches to it. Each player links to its shelf at the bottom.
- Music tabs run Albums, Artists, Songs, Genres, Playlists, Folders, and **Albums is the default** (the plan had Songs first).
- In the narrow rail, tapping the recents, the bookmark tiles or History **opens the full rail**, where they have titles; only the tools go straight to their screens. A long press on a bookmark tile still offers to remove it.
- **M2 requirement: an album downloaded from archive.org stays one album by its origin item** (the item's album and artist metadata), whatever its files' tags say. Test case: Holst, *The Planets*, LSO 1922–24. Its six untagged files group by folder and "Venus" carries its own title as its album, so on the phone it splits in two. A folder-merge rule for phone files was declined: it would merge unrelated singles in folders like `Download/`.

Builder's calls and deviations from the plan:
- `BookMark` was renamed `BookAnnotation` before any Media code: on a case-insensitive macOS volume `Bookmark` and `BookMark` overwrote each other's `.class` files. The table stays `book_marks`; the Room schema is unchanged.
- An untagged album is named after its folder ("Unknown album" only when the folder is blank), not "Unknown album".
- MISSING tracks are hidden from music browsing (the plan greyed them). Playlists still list them, dimmed; audiobooks are unchanged; nothing is deleted.
- The phone scan leaves out everything under `Android/` and, on API 31+, recordings: MediaStore flagged 63 WhatsApp Business voice notes as music. A folder picked inside `Android/media` is still scanned.
- Embedded covers are stored once, named by a hash of their bytes (not `<fingerprint>.jpg`). A file that crashed TagLib is never read for tags again.
- Android's `c2.android.mp3.decoder` already drops the 529-sample MPEG decoder delay, so `ReplayGainProcessor` takes it off the encoder delay for that decoder.
- The reader's mini-player is drawn over the page while the reader chrome shows (the spec says the slot pushes content down). Agreed with Neal.
- Review fixes: a restored book keeps its finished mark until it's played; a saved book position whose file is lost is kept until the user picks a place; a queue where every item fails in a row stops instead of looping, and a failing book pauses; a rescan that dies with an `Error` ends as Failed; play pressed during a transient loss asks for focus again.

Pixel 6 walkthrough (2026-10-19), after the fixes below; Neal listened for everything audible. Installing over the existing app kept his library (DB backed up first). The phone's music and audiobook appeared, and the 91 files under `Music/` and `Audiobooks/` were unchanged (size, mtime, md5). The audiobook resumed after a force-stop (killed at about 1:02 in chapter 2, reopened paused at 0:58). Audiobook → music → audiobook lost no position. *The Wall* (FLAC) played seamlessly. The mini-player was the same across Library, Search, Research and the reader. A phone call paused the book and the end of the call resumed it. The full players were readable, and the Player tabs, shelf links, Albums-first tabs and folder-named albums all passed. Skipped by Neal: deleting and restoring a file in the Files app (covered by `syncInsertsThenMarksAbsentRowsMissing` and `missingRowComingBackIsOkWithStateKept`). The short gap heard in *The Dark Side of the Moon*, "Brain Damage" → "Eclipse", is in the source: `Eclipse.mp3` starts with 2,950 zero samples (about 67 ms) after the decoder's skip.

Fixed after the walkthrough: the players' icons and text were near-black on the dark background (`57350ab`); WhatsApp audio listed as music (`623faa5`), then showing greyed after the rescan (`3866dbb`); the end of a call didn't resume the book (`c41b868`: the system focus path is tested end to end, a delayed grant is accepted, a user pause cancels the resume, and every focus decision is logged under `GrangerFocus`; the first failure's cause wasn't reproduced); narrow-rail recents (`e995da9`) and bookmarks and History (`b9b15ec`) jumped straight in; a flaky restore test's shared clock (`337376b`). Then Neal's tabs build: `3ab5838`, `d873097`, `dff6f60`, `54cca7d`.

Still open:

Data and scanner:
- ~~Losing the audio permission marks items from picked folders MISSING too (the plan's rule), although SAF grants don't need it; and picked folders aren't scanned at all while the permission is denied (the scanner's gate; Settings says so).~~ Fixed 2026-11-05, `listen-cleanup`: only the media store's items go MISSING; picked folders keep scanning on their own grants, and the scan cache stays, so allowing it again reads nothing over.
- ~~A third-party SAF provider that returns a null cursor on a passing error leaves that folder's items MISSING until the next good scan (nothing is deleted).~~ Accepted 2026-11-05: children already throw and count as unknown; a null cursor on the top folder is how a provider says the folder is gone (SD card out, folder deleted), and the two can't be told apart. Nothing is deleted and the next good scan restores it.
- A file moved within a single scan shows up once, under its new uri. Fine; noted only.
- A playlist row's position is its entry ordinal, which is right only while every entry has a track row (true today: the scanner never deletes rows).
- ~~The artist list takes an artist sort tag only from single-artist tracks.~~ Fixed 2026-12-22 (GRA-143): on a multi-artist track each artist takes its own part of the tag, by position, when there are as many parts as artists; otherwise the tag is left out. Files scanned before keep the tag as it was stored until they change.
- ~~Orphaned cover files are never cleaned up (old `<fingerprint>.jpg` files and shared covers nothing uses).~~ Fixed earlier: `CoverSweep`, after a complete scan.
- ~~The TagLib skip list never resets, so a file whose tag read was cut short by any process death is skipped for tags forever.~~ Fixed 2026-11-02: two strikes (one death only makes a file suspect, a clean read clears it; old one-strike skips get one more read), `cl-cleanup`.
- Parity gaps, later: original dates are read and stored but not shown or sorted by; no way to exclude folders from the scan.

Player and engine:
- Parity gaps for M3, with the service work for Android Auto: tapping a queue row doesn't play it (`PlayerHub` has no play-at-index call); no `onPlaybackResumption`, so a headset play press after process death does nothing; a single-file book shows no next/previous in the notification, which shows the book's title, not the chapter's.
- `MediaControllerPlayerHub` and `PlaybackService` have no automated test; they're covered only through `PlayerEngine`.
- ~~The focus content type (speech or music) isn't requested again when the mode switches while focus is held.~~ Fixed 2026-12-22, GRA-136: `FocusPolicy` asks again when the type changes (`switchingModeAsksForFocusWithTheNewContentType`).
- ~~Pressing play in the mini-player on a book that just ended, without leaving it, hits the end again at once; reloading it from the book page restarts it.~~ Fixed 2026-11-02: play on an ended book starts it over, `cl-cleanup`.
- ~~A finished book restored after process death loads at the start, but the database says finished until the next save.~~ Works as intended, 2026-11-05: the mark stays until the user plays (`finishedMarkOnTheLoadedBookSurvivesItsNextSave`).
- ~~The chapter-lookup rule exists twice, in the app (`chapterAt`) and in the engine (`ChapterMap`, internal); keep them in step.~~ Fixed 2026-12-22, GRA-136: `ChapterMap` is the only one, for both players and the screens.
- ~~Worst-case position loss after process death is about 6 s (a 1 s tick on a 5 s interval).~~ Accepted 2026-11-05: writing more often costs battery for seconds that auto-rewind mostly covers anyway.
- ~~After play is refused mid-call, the end of the call doesn't resume.~~ Fixed in `c41b868` (`playDuringACallPlaysWhenTheCallEnds`).

UI:
- ~~No signal when a book's saved place can't be found, or when a queue stops because every item failed.~~ Fixed 2026-11-02: `PlayerHub.notices` toasts, `cl-cleanup`.
- ~~Adding a bookmark gives no feedback beyond the list.~~ Fixed 2026-11-02: it toasts "Bookmarked: …", `cl-cleanup`.
- ~~On the Player's inactive tab, starting music writes no Recent row; shuffle, repeat, speed, sleep timer and bookmarks can't be changed there; and a saved book's chapters are read again on each state change rather than live.~~ Fixed 2026-12-22 (GRA-140): settings change the saved state without playing it; a chapter or the sleep timer plays the book. An all-songs queue still gets no Recent row once history was cleared (its title is only kept there).
- ~~Album, artist, genre, playlist and folder pages aren't scoped to a collection (their routes carry no `collectionId`).~~ Fixed 2026-12-22 (GRA-134): pages opened from a collection stay in it. Playlists still span collections.
- ~~Playlists reorder through Move up / Move down only, no drag.~~ Fixed 2026-12-22: songs have a drag handle, GRA-133.
- ~~No "move audiobook to collection" from the shelf.~~ (fixed 2026-12-22, GRA-135)
- The "songs" Recent row replays its songs by title: its key records the collection it was played in (GRA-134, 2026-12-22), not the sort.
- Settings scrolls to Music & audiobooks by a fixed item index (5).
- The music Compose screens have no UI tests (view model and DAO only).
- Parity gaps, later: "Add to playlist" isn't in ~~the full player~~ (fixed 2026-11-02, `cl-cleanup`) ~~or the queue~~ (fixed 2026-12-22, GRA-133); only Songs can be sorted; ~~no cover replacement for audiobooks~~ (fixed 2026-12-22 on Android, GRA-135).

Device checks still to do:
- Deleting a file in the Files app, then restoring it (skipped in the walkthrough).
- ~~Resume after a reboot (M2's Done-means, with a LibriVox book; never `adb reboot`).~~ PASS in M2's walkthrough.
- With nothing loaded, no media notification or foreground service appears (the hub binds the playback service at launch).
- The media notification relies on Android 13+'s media-session exemption: `POST_NOTIFICATIONS` is only requested before downloads.
- The notification and lock screen, Bluetooth and headset buttons, headset autoplay, ReplayGain, volume boost and an external equalizer haven't been tried one by one; nor the queue drag and the chapters, speed, sleep and bookmark sheets, nor the audiobook shelf and book page beyond the walkthrough's resume checks. Neal, 2026-11-05: the hardware controls have had no issues in his use along the way, so the row is closed on his word.
- Gapless was checked only with `c2.android.mp3.decoder` and FLAC; the 529-sample fix is keyed to that one decoder, and other phones' decoders are untested.
- If a call fails to resume again, read the `GrangerFocus` log.
- SD cards (the Pixel 6 has no slot), as for packs.

Environment:
- Development is in `~/Developer/Granger/Granger`. The old copy on `~/Desktop` (perhaps iCloud-synced) is stale: it spawned "X 2" duplicate files in `build/` directories that broke dexing.
- ~~`gradle.properties` still has the Linux machine's limits (2 workers, 2 GB heap, in-process Kotlin); they could be raised on the Mac.~~ Fixed 2026-11-02: sized for the Mac Studio (full rerun 99 s vs 116 s), `cl-cleanup`.
- `:core:zim`'s androidTest assets now include `testdata/audio` (about 200 KB). Harmless.

## Carried forward from M2

Built and measured (2026-10-19, on the Mac Studio):
- **1236 JVM tests pass** (`./gradlew testDebugUnitTest`; 1046 after M1). No new device tests.
- Downloads ledger schema v3 (an AutoMigration adds `groupId`); one WorkManager chain per book or album.

Neal's calls (2026-10-19):
- A slug title (an archive.org item whose title is its identifier) reads from the longest common prefix of its file names: Holst becomes "The Planets Op. 32, H. 125".
- Archive.org spoken word before the waiver shows no results, only a note pointing to LibriVox that also offers Show everything.
- LibriVox at 64 kbps, no setting. Cancel keeps the chapters already in; Remove deletes everything. LibriVox shelves: Recently added plus six genres.
- **No storage cap**: the only limit is the phone's free space.
- During the walkthrough: with the waiver accepted, archive.org audio **searches** cover all archive.org audio, community uploads included (less podcasts, LibriVox and the other kind's curated collections); shelves and filtered searches stay on the curated collections. Album pages number tracks plainly, with "Disc n" headers.

Fixed after the walkthrough: the book page's Play button now pauses the book that's playing (`08a26f1`); album numbering (`5e559ff`); waiver searches match titles and creators and cover all audio (`b4fc1f9`); the book and album pages say "Waiting for Wi-Fi", "Waiting for a connection" or "Retrying" (`4b664bb`, `aa2050e`); removing a download empties the player if it's loaded (`3e8dd71`).

Still open:

Sources and search:
- The Holst item needs the waiver: archive.org dates it by its 2025 upload, and the rolling filter reads `year`, so it stays hidden after 2027 too.
- ~~Book (texts) search still matches every field and ranks by downloads, the pattern that broke audio search; consider title and creator matching for texts.~~ Fixed 2026-12-22 (GRA-144): each word matches the title or the creator, in archive.org's relevance order.
- ~~Audio search ranks matches by downloads, not the website's relevance, so its order can differ from archive.org's.~~ Fixed 2026-12-22 (GRA-144): `sort[]=_score desc`; with no sort at all the order is arbitrary.
- Archive.org track titles keep the album prefix ("The Planets Op. 32, H. 125_ I. Mars…"); trimming it was offered, not chosen.
- Archive.org items have no versions, so no updates (as for books).
- ~~LibriVox descriptions keep HTML entities (`&amp;`); tags are stripped, entities aren't decoded.~~ Fixed 2026-11-02: decoded when the book is kept, `cl-cleanup`.
- An empty text query isn't treated specially; `choose()` doesn't check that the fetched item's id is the identifier asked for.
- A Browse row always offers Get (search results don't say whether an item has files); an item without them gets a notice on tap.
- The same archive.org identifier got under both Music and Audiobooks shares one group id (rare, unhandled). An item got from Music shows as downloaded in Audiobooks' Browse too (status per group); Open on one still downloading in the other view can land on an empty page until its first file is filed.

Downloads:
- `WorkManagerScheduler` has no test (no work-testing dependency). Cancelling or removing one file of a group by its item id doesn't stop a running chain member (its record is gone, so the worker ends GONE and deletes the file).
- A queued file that hasn't started (no bytes, no error) when the network drops shows "Waiting" only if nothing in the group has come in yet; between files the page reads "Downloading".
- Android 15's 6-hour `dataSync` limit on very long books.
- SD cards (the Pixel 6 has no slot). ~~Two volumes whose `StorageVolume` is null both key as `primary` (the first wins).~~ Fixed 2026-12-22 (GRA-147): only internal storage keys as `primary`. The same item on two volumes: the first root wins in the library; the Files app lists both copies.
- A crash can leave a stray `.granger-item.json.*.tmp` (a dotfile, harmless). Embedded chapters in downloaded files are ignored (one file, one chapter).
- ~~Readiness's row text says "the file", not "a file".~~ Fixed 2026-11-02: "Missing: it isn't on the phone", `cl-cleanup`.
- ~~The left-over cap plumbing (`capBytes`, `OverCap`) is still there, unused (Plan 10 removes it).~~ Fixed 2026-11-02: removed, `cl-cleanup`.

Library and player:
- `MediaLibrary.forget()` deletes a book's file tracks only when the caller passes their ids (`MediaDownloader.remove` does).
- ~~`PlayerHub.unload` empties the whole music queue when any removed track is in it, rather than taking those tracks out.~~ Fixed 2026-11-02: only those tracks leave the queue, `cl-cleanup`.
- An empty Music collection shows "No music yet" on every tab except Playlists. The LibriVox screen and sheet have no Compose tests beyond navigation.
- M1's `unknown|<folder>` album-key collision corner case is left as is.

Show in other apps:
- ~~Files by Google lists Granger under "Other storage" but opens the app instead of browsing it; in debug builds it opens the Spike launcher. Browsing works in Android's own file browser and any file picker.~~ Accepted 2026-11-05: Google's app decides this for other apps' providers; browsing works in Android's own file browser and any file picker.
- Tapping a file there sends it to Drive's quick viewer, which adds `?cpn=…` to the link and so loses its read grant ("problem with file"). Open with another app works. Drive's behaviour, not Granger's.
- The provider root has no search. The canonical-path check isn't pinned by its own test (the shelf-prefix check catches symlinks).

Device checks still to do:
- Deleting a phone file in the Files app, then restoring it (skipped again).
- The Play policy check for LibriVox and archive.org audio (Plan 11).

## Carried forward from M3

Built and measured (2026-10-20, on the Mac Studio):
- **1512 JVM tests pass**: `./gradlew testDebugUnitTest` plus `./gradlew :core:research:test`. `:core:research` is a plain JVM module, and `testDebugUnitTest` doesn't run it. The M1 and M2 counts (1046, 1236) left it out; it has 164 tests now. No new device tests.
- Library schema v8 (`album_notes`). New dependency: Glance 1.2.0 (the widget).
- Eval (`tools/eval/runs/checkpoints/m3/NOTES.md`): media cited 9/10, intrusion 0/3. Tuning split 91% declined, 44% grounded (tune-5: 91%, 45%). The held-out split was not touched.

Neal's calls (2026-10-19 and 2026-10-20):
- A song tapped in Search plays its album from that song. The Music and Audiobooks groups come after Titles.
- Task 10 tuned on the media set and the tuning split only:
  - On a media question, the best media card goes first.
  - "do I have" and "have I got" are now cues; "score" isn't.
  - A multi-word keyword that matches no work is tried word by word.

Fixed in the walkthrough: Media3's `MediaButtonReceiver` was never declared, so a play press after the process died went nowhere (`320021b`).

Built after the walkthrough, at Neal's request (branch `m3-followups-search-reader`, 1533 JVM tests):
- **Search groups show their first results, with Show all** (`04ff58c`, `93d9e53`): 8 for Titles, article text and books; artists 3, albums 5, songs 5, audiobooks 5. The button says "Show all N …", or "Show the first N …" when a fetch limit was reached; a new query folds every group. Titles: each pack is asked for 20 and the packs take turns, up to 50, so the first 8 mix packs.
- **Readers open with the toolbar showing** (`c5546c8`, `47c1864`): opening a reader or coming back to its tab shows the top bar, the collapsed rail and the system bars, with the page fitted beside the rail and below the bars. A middle tap goes full screen; rotation keeps full screen. The rail and mini-player sit beside the page, no longer over it. The insets don't follow the system bars' animation. Readium's own inset padding is off, and the e-book panels no longer leave a strip by the rail.
- Tried and reverted (Neal: both just as jarring on the phone):
  - fixed margins, where the page keeps one size and the bars show over its margins (`6479788`, reverted in `2b7578b`);
  - keeping the reading spot across the resize: a scroll anchor in the WebView, and Readium's locator restored after re-pagination (`be0d3bf`, reverted).

  Toggling full screen still reflows the page, so the text moves on each tap.

Research, raised in the walkthrough (not built): on factual questions, fiction (*Metamorphoses*, *War of the Worlds*) ranks the same as reference works. Weighing the kind of source is project 2's grounding work, measured on the tuning split.

Still open:

Research and the eval:
- "Who wrote Wicked?" answers from the musical's article; there's no "who wrote" cue, because it would also catch the tuning split's who-wrote group.
- unanswerable-031 (an NFL score) answers with an unrelated game since "score" left the cues. That's how it behaved before media.
- The word-by-word fallback runs for every question. Watch for media intrusion in later runs.
- Folder-named albums have no artist, so the model adds "Gustav" to "Holst" from its own knowledge.
- The cue list also catches non-media phrasings ("composed of", "world record", "track and field", "rubber band"). That means a cap of 2 and a lifted card there. Cues read only the question, so follow-ups stay at a cap of 1.
- ~~A card over 1,200 characters loses its tail, including "In your library as", to `AnswerPrompt`'s cut.~~ Fixed: the cut keeps a card's last "In your library as" line, `ask-cleanup` 96613ab4. (2026-11-02)
- `LexicalScore` doesn't fold accents, but the media gate does.
- ~~A CORRUPT (not MISSING) audiobook still opens from a citation.~~ Fixed: an audiobook that isn't OK is left out of the media index, as the player already refuses it, `ask-cleanup` 70926345. (2026-11-02)
- `media.json` has to be re-exported and validated if Holst is re-tagged or moved, or the album-key rules change. The "Venus" album's artist tag is "Release - Topic".
- ~~The Mac's system Python has no pytest. `tools/dev` should say how to make the eval venv.~~ Fixed 2026-11-02: `tools/dev/MAC-SETUP.md` lists the venvs and how to make them, `cl-cleanup`.

Search and the media index:
- ~~After a library change, a search can briefly use the previous snapshot.~~ Fixed 2026-12-22 (GRA-151): a search waits for a rebuild already due. If the library flow itself fails, the index keeps its last snapshot until restart.
- ~~Artist hits come only from album artists.~~ Fixed 2026-12-22 (GRA-151): artists credited only on songs are found too, as the Music tab lists them. `MediaWork.creator` is raw "; "-joined text.
- There's no Compose UI test for Search's media groups.
- A song tap gives no feedback beyond the mini-player.
- ~~On a cold start, a Search with a query waits for the index's first build.~~ Fixed 2026-12-22 (GRA-151): only the Music and Audiobooks groups wait; books and articles land beside them.

Player, session and Auto:
- ~~In book mode, a controller's `seekTo(index, ms)` goes straight to ExoPlayer.~~ Fixed 2026-12-22 (GRA-154): it goes through the engine, so the place is saved and the end-of-chapter timer moves with it.
- ~~`SessionPlayer.isEngines` compares media ids only, so a re-send of the same queue with another start index is swallowed.~~ Fixed 2026-12-22 (GRA-154): it moves to that item without reloading.
- ~~Tapping the current song's queue row restarts it from 0.~~ Fixed 2026-11-02: carries on instead, `cl-cleanup`.
- The queue-row tap has no Compose UI test.
- ~~Artwork tokens depend on the order of the roots, and the key changes on reinstall or clear data, so URIs cached by Auto or the launcher can stop resolving.~~ Accepted 2026-11-05: a root only moves with a second removable volume, and a new key only comes with a reinstall or cleared data; Auto gets fresh links on its next browse.
- ~~A cover written after the queue loads stays `file://` until the items are rebuilt.~~ Fixed 2026-11-05, `listen-cleanup`: player items mint their link from the path, so a later cover shows up.
- ~~`Artwork.uri` touches the disk on the main thread.~~ Fixed 2026-11-05, `listen-cleanup`: `uriFromPath` for player items, checked when served; the key and roots warm on start.
- ~~Auto doesn't get `notifyChildrenChanged` when the library changes; it refreshes when it browses again.~~ Fixed 2026-11-05, `listen-cleanup`: folders a browser opened are announced once the library settles. Not yet tried on a head unit.
- Recents whose source is gone are left out. ~~An empty playlist recent is still listed.~~ Fixed 2026-12-22 (GRA-154): left out too, in Auto and CarPlay (shared `MediaBrowse`).
- If the engine takes over 5 s to load, Auto reports a failure while playback still starts.
- Only an album, an audiobook and search were played on the head unit. A playlist, next and previous, the queue, and switching players were checked on the phone but not on the head unit.

Widget:
- ~~No `previewLayout`; the picker uses the generic preview, which Neal found usable.~~ Fixed 2026-12-22, `gra-155-widget-preview`: the medium layout with a sample chapter (API 31+).
- ~~The cover is decoded on the drawing path (cached, ≤ 300 px).~~ Fixed 2026-12-22, `gra-155-widget-preview`: decoded on the IO dispatcher before the frame is drawn.
- Every change also calls `updateAll` (not profiled). It is what starts a render when Glance's session has ended, so it stays.
- ~~The second button's label is "Back" and doesn't follow the skip setting.~~ Fixed 2026-11-02: "Back 30 seconds" from the setting, `cl-cleanup`.
- A boot or resize update starts the process, which binds the service and restores the player paused.

Readers and Search after the follow-ups:
- Toggling full screen reflows the page (see above). A better feel may need a different model: a bar that slides with scrolling, or an animated resize. Not chosen yet.
- Titles ask every pack for 20 suggestions per keystroke; not timed on the Pixel.
- ~~`ArchiveViewModelTest.overCapShowsTheLimitNotice` failed once ("Main looper not mocked") and passed on reruns. It looks flaky, and the cap code is due to go in Plan 10.~~ Fixed 2026-11-02: not the cap code; any test in the class could fail. A reply on the real `Dispatchers.IO` landed after a test ended and Main was reset. The archive.org client now takes its dispatcher and the test passes its own (8 in 8 under load), `cl-cleanup`.
- ~~Agent worktrees don't check out the taglib submodule: run `git submodule update --init --recursive` in a new worktree before building.~~ Fixed 2026-11-02: `tools/dev/new-worktree.sh` does it (and copies `local.properties`), `cl-cleanup`.

Device checks still to do:
- Deleting a phone file in the Files app, then restoring it (skipped in M1, M2 and M3).
- The Play policy check for LibriVox and archive.org audio (Plan 11).


## Carried forward from P1

Built and measured (2026-10-20, on the Mac Studio):
- **1593 JVM tests pass** (`./gradlew testDebugUnitTest` plus `./gradlew :core:research:test`). No new device tests.
- Library schema v9: `rail_pins`, and `reading_tabs.backStack` (`MIGRATION_8_9`). On the Pixel 6 the real library went from v8 to v9 on first open; both databases were backed up first.
- Built: Task 2 (library v9), Task 3 (wiki Back within the tab), Task 4 (the wiki top bar), Task 5 (one rail list with pins), Task 6 (the toolbar on the left or right).

Pixel 6 walkthrough (2026-10-20), installed over the app (`firstInstallTime` still 2026-10-16). Neal did every step; **all PASS**:
- Back with ← and system Back steps back one article at a time, then leaves the reader. This also holds after a rail switch, after a link to a section of the same article, and after the app is swiped away.
- The wiki top bar: ←, Home, "Search Wikipedia…", ☆, ⋯ (Random article, Find in page), with no page title; it fits beside the rail.
- The rail: one list newest first, pin with the flame dot and the "Pinned" label, the pin survives a dozen newer items, Unpin and Remove for each kind (a removed article stays in History).
- The toolbar on the right: it moves at once, the right-edge swipe opens it, the left edge is still Back, landscape, both readers, and it is kept after a restart.

Builder's calls and deviations (see the plan and its task reports):
- Home sits in the wiki bar itself, not under ⋯. The search box shows while a page loads, so the bar keeps its shape.
- A 7th pin shows a notice ("6 items are pinned already. Unpin one first.") rather than asking which to unpin.
- Remove works for every kind of item. A removed chat or play is hidden (`SharedRailHidden`, SharedPreferences) until it is used again.
- A pinned play is dropped only when its play record is gone, not when its album is; tapping one whose album is gone shows the "can't be played" notice.
- Start/End insets stand for left/right because the app has no `supportsRtl`. Revisit this if RTL is ever added.

Held back:
- **Logo (Task 1):** a draft is on the unmerged branch `p1-brand`: the traced Vitruvian Man in the Neural Flame, the launcher glyph, monochrome, About mark, the 512 px Play icon and `tools/brand/`. Neal is continuing the design in Claude Design. The 6.1 MB Commons scan is not in git (it is ignored; `build_mark.py fetch` downloads it again). Claude's review of the draft: the glyph works at 48 px, but a figure with spread legs in a circle can read as a peace sign. The full mark's trace is scratchy next to the clean lines, the fire sits between the legs rather than under the figure, and the open circle reads as a light bulb. At About's 56 dp it is too busy.
- **Full screen (Task 7):** on hold; Neal is thinking it over. The plan keeps the overlay proposal as a draft. Toggling full screen still reflows the page.

Still open:
- Build setup: Java and the Android SDK aren't on the agent shells' PATH. Use `JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home` and `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`. A new worktree needs `local.properties` copied in and `git submodule update --init --recursive`.
- Robolectric's WebView doesn't fire page callbacks. The step that clears the WebView's history after loading from the stored stack is covered only by the device walkthrough.
- The rail's scroll position resets when the side is switched (expected).


## Carried forward from K1

Built and published (2026-10-20, on the Mac Studio):
- **The catalog lists 927 Kiwix packs**: the 18 curated ones under Recommended, plus 909 more from 1,311 English entries. It is 0.92 MB, re-signed and live. 384 video packs are held back. `catalog/kiwix-report.txt` lists every family kept or held.
- The family table is `tools/catalog-gen/kiwix_families.json`: 182 families, each license checked at the source page that states it, with that URL. Neal's calls (2026-10-20): DevDocs is in; families with no stated license are listed as "Not stated by the source"; WikEM is CC BY-SA 4.0.
- **1602 JVM tests pass**, and 28 catalog-gen tests (pytest in a scratch venv; `tools/dev` still doesn't say how to make one).
- The catalog signing key is now on the Mac (`~/.config/granger/catalog-signing.key`, mode 600). It was copied from the Linux machine and checked against `catalog/public-key.txt`.
- Builds go to the Pixel over Wi-Fi: `tools/dev/phone-wifi.sh install` (paired 2026-10-20; MAC-SETUP.md, "Wi-Fi installs").

Pixel 6 walkthrough (2026-10-20), installed over Wi-Fi with both databases backed up first; **all PASS**:
- The Kiwix screen: Recommended, categories, Show all / Show fewer, search, scrolling during a download, Installed and Updates.
- A Stack Exchange site, a maps pack, two DevDocs packs and a community wiki downloaded and opened. Neal: the maps work "impressively well out of the box, full screen or no".

Raised in the walkthrough (planned in K2):
- The Kiwix list needs a category filter at the top.
- DevDocs packs: the pack's own left nav bar takes half the page in portrait (fine in landscape).
- The Library: every Kiwix pack goes in a Kiwix folder, so the top level stays clean. Maps get their own media type (Neal, 2026-10-20).

Still open:
- **Video:** the held families are in `catalog/kiwix-report.txt` (TED alone has 357 packs; also CrashCourse, Khan Academy, VOA, the YouTube channels). To list them:
  - remove their `hold`;
  - check on the Pixel that the WebView plays their HTML5 video (TED packs use video.js with `.webm`);
  - have `Filing.defaultMediaType` return the video type for them.
  
  Kiwix's `_videos:yes` tag can't be trusted (most packs carry it), so the family table decides.
- Kiwix's content server (library.kiwix.org) puts an anti-crawler confirmation in front of pages, so packs can't be inspected online. Download a pack and read it with python-libzim instead.
- The catalog has to be regenerated monthly (Kiwix retires snapshots). The build takes about 5 minutes.


## Carried forward from K2

Built and measured (2026-10-20, on the Mac Studio):
- **1620 JVM tests pass** (`./gradlew testDebugUnitTest` plus `./gradlew :core:research:test`).
- **Library schema v10:** `collections.parentId`, the built-in Maps type and the Kiwix folder (`MIGRATION_9_10`). Before installing, the migration's SQL was run on a copy of Neal's real database. Literature's top level became Archive.org, Granger Classics, My books and Kiwix, with nine collections in the folder. Maps → OpenStreetMap; no placement changed. Both databases were backed up before installing.
- Maps takes the next free sort place, because a type Neal made ("Reference") already held 4.
- Task 3 was built by an agent in a worktree (branch `k2-task3`, merged).

Pixel 6 walkthrough (2026-10-20), over Wi-Fi; **all PASS**:
- The Kiwix chips, and search within a chip.
- DevDocs in portrait: the Contents drawer, with the page starting below the button (the first build covered the title).
- The Library:
  - Literature, the Kiwix folder and its collections, Maps → OpenStreetMap;
  - reading places and bookmarks intact;
  - the indented move dialog; moving a collection out of the folder;
  - a new download filing into the folder.

Builder's calls (see the plan and the Task 3 report):
- The folder opens through `CollectionRoute` and lists its children. It has no menu: the folder can't be moved, renamed or deleted.
- Empty app-made Kiwix collections go in the folder too, so later packs don't land at the top level.
- A child moved out of the folder and back into Literature stays at the top level; filing never re-parents.
- Users can't make folders yet.

Still open:
- Some Kiwix packs are mostly PDFs (irp.fas.org military medicine). They open, but show little until the reader handles PDFs (done in P2: a tapped PDF opens in the e-book reader).
- ~~The DevDocs Contents button stays pinned over the page once you scroll.~~ Fixed 2026-11-02: it slides away scrolling down, back scrolling up, `cl-cleanup` (check on the phone).

## Carried forward from R0

Results: `docs/superpowers/spikes/2026-10-research-spike-results.md` (2026-10-21; working notes in `tools/eval/runs/checkpoints/r0/NOTES.md`).

**Project 2's starting point:** 57/126 answerable grounded (45%) and 69/76 unanswerable declined (91%), on the tuning split with
today's phone library, E2B and the app's ranking. This is a tuning number, not a pass. Of the 69 failed answerable questions,
49 fail in retrieval (35 never found, 14 found but not chosen); a perfect answerer would reach about 61%.

For the project 2 plan:
- **The core of "knowing your library" is a dense book index built ahead of time.** Offline it takes answer-in-top-4 from 3 to
  20 of 35 book questions.
  - Classics vectors are built at pack time and shipped (on the phone the build would take about 20 hours).
  - Books a user adds are embedded on the phone.
  - ZIMs stay keyword-only.
  - Open: dims and quantization against recall, how dense hits share the 4 slots with ZIM hits, and query text (rewrite or raw).
- **The project 2 plan must write a fresh held-out set** (a separate subagent writes and grades it) before any pass-bar claim; the old held-out split is used up.
- **Keep E2B as the answerer and E4B as Think deeper.** No Hugging Face candidate or frontier distill did better on the Pixel 6.
  A Google-built LiteRT-LM file of the E2B QAT checkpoint is worth watching for: equal quality at 0.5 GB less memory.
- **Fiction weighting** (0.7 on non-literature questions) turned 2 wrong answers into declines and changed nothing else. Carry it
  as a ranking default alongside the dense work; it's behind a debug flag now (`ResearchPipeline(sourceWeight =)`).
- **Ruled out:**
  - question-time EmbeddingGemma rerank (+5–7 points for 3–8 s);
  - rewrite alternates (E2B gives modern synonyms, not the source's words);
  - fine-tuning before retrieval is fixed.
- **Deep links** (open at the passage, track or section) go straight into the plan as engineering.

Still open:
- Search time grows with the library: median search went from 8.9 s to 10.9 s after the Hermeneutics Stack Exchange pack was
  added, and send to first words is now 17.4 s against the 9 s target.
- One unexplained replay mismatch (words-002 ranked unweighted on the phone); no outcome changed.
## Carried forward from R1 (dense retrieval, 2026-10-21 to 10-24)

No separate results write-up was made (Task 12's `2026-10-r1-dense-results.md`); the plan's Tasks 7–11 hold the tables, and
R5 and R2 scored on from them. Written here on 2026-11-05 from the plan.

What R1 built and handed on:
- One chunker for phone and Mac (`:core:text`); the vector set across the nine domains built on the Mac (`tools/vectors`,
  `set.json`, `BUILD.md`; release `vectors-2026-10-23`: 372 files, 1,480.5 MB, vectors on 380 catalog entries); int8 search
  on the phone (`:core:vectors`); `DensePassageFinder`, hybrid ranking, fiction weighting on by default, the parallel keyword
  search, vectors in the catalog. `DENSE_RETRIEVAL = true` since 2026-10-24.
- **Numbers** (tuning split, `r1-dense-1`, 2026-10-22): 86/126 grounded (68%), 67/76 declined (88%), recall@4 52%, send to
  first words 16.5 / 22.2 s. The dense scan with 420 MB of vectors was 2.2 s median (the 1 s gate failed); with the whole
  1.5 GB set `ms.dense` was 13.8–14.9 s, though it finished before the keyword search on every question that used it.
- **The embedder's input is capped at 2,048 tokens** (reverseengineering's 24k-token chunks crashed the build; 45 earlier
  chunks embedded past the cap were left). The unix pack was embedded on a RunPod 4090, within cosine 0.9945 of the Mac.
  Knots was left out of the vector set (built from 2026-07-20 against the catalog's 2026-10-18).
- **Neal's calls (2026-10-23):** a hedge on weak dense matches (best hit under 0.80) was built and reverted, since the
  replay showed no better experience and it cost a schema bump; no year/season mismatch trick; the dense gate can't tell an
  on-topic passage from one that answers (top cosines 0.75–0.83 overlap), which is the answer model's judgment.
- **The ranking sweep** (Task 11): only `cover` gained with no loss, one possible answer at best; no phone run, the ranking
  stayed. `cover` stays in `merge.py`.
- Handed to R2 and done there: books a user adds are embedded on the phone in `build.py`'s format (R2 Task 9,
  `BookVectors`); the held-out set covers every domain in `set.json` (R2 Task 1).

Still open:
- The dense scan's cost beside the model: on the Pixel 6 the scan took about 8 s instead of 0.9 s while the model loaded and
  rewrote (the GPU and CPU share memory bandwidth; run `ob-looking-1`, 2026-11-02), so the pipeline runs it before the model.
- The gitignored `tools/vectors/sources/` and the embedding caches stay on the Mac; `BUILD.md` is where their location goes.

## Carried forward from R4 (the answer model, 2026-10-23 to 10-26)

Results: the speed screen in the plan's Task 3 (and `docs/superpowers/spikes/2026-10-model-spike-results.md` for R0's).

- **Only E2B is fast enough on the Pixel 6.** First words 2.9 / 3.3 s on the speed set, prefill 451 tok/s, decode 14 tok/s,
  1.6 GB. The deciding number is prefill: the answer prompt is about 1,250 tokens, and the next-best model reads it at 107
  tok/s, so every other candidate is past 12 s before its first word. E4B: 14.9 s. MiniCPM5-2B: 15.3 s. Ministral-3-3B:
  47 s. LFM2.5-2.6B and SmolLM3-3B never produced a usable reply. Qwen3.5-2B, Qwen3.5-4B and Phi-4-mini were killed for
  memory while loading.
- **Speculative decoding (MTP) does nothing useful on this GPU:** replies byte-identical, E4B no faster, E2B slower (10.2
  against 14.0 tok/s). `enableSpeculativeDecoding` stays at its default.
- **No small rewrite model:** LFM2.5-350M and Qwen3-0.6B copy the prompt's worked example instead of rewriting; Qwen3.5-0.8B
  was killed for memory. E2B's rewrite (1.0 s to first words, about 2.3 s in all) stays; R5 Task 6 then tried no model at all.
- **Gotchas:** LiteRT-LM writes a compiled weight cache per model into the app's cache dir (1–2.4 GB each, never removed),
  so trying seven candidates filled the phone; the eval runner stops when the app dies or its process is replaced.
- Tasks 4–7 (quality, routing, finalists, feel test) were dropped with no candidate; Task 8 (Think deeper removed) went to R5.

Still open:
- A different answer model for newer phones (R4 decision 1: later). R2's verdict (2026-11-05) names the same door: a newer
  small model that reads better out of the box, or a run-time adapter, or a usable converter.
- A different embedder would invalidate every vector file (about two days of Mac GPU); not on the table.
- The E4B catalog entry: kept by R5 "until Neal says otherwise"; **removed 2026-11-05** (Neal), catalog re-signed. The LARGE
  role stays in the parser and the Sources row ("Not used") for an installed copy.

## Carried forward from R5 (Research built around E2B, 2026-10-26 to 10-27)

Results: the plan's Task 7 run (`r5-t7-all`) and feel test; merged with R4 and pushed (c2a52eb, 2026-10-27).

- **Where it ended** (tuning split): grounded 91/126 (72%), multi-step 11/20 (from 4), declined 63/76 (83%), medical flag
  recall 95%, recall@4 48%, first words 11.9 / 13.9 s without Think deeper's reloads. The bars (80% / 90% / 9 s) were not met;
  R2 took the bar to a fresh held-out set.
- **Kept:** keyword search 8.8 → 1.8 s (Task 1), entity passages and `YearFacts` (Task 4), E2B's rewrite, dense on, the
  auto best guess after a decline (Neal's idea from the feel test), `FollowUp.refersBack` (a question that stands alone is
  searched by meaning alone; the chat-prior bug declined 10 of Neal's 21 questions).
- **Dropped, with numbers:** the check pass (Task 5: +1 unanswerable declined of 12 for 2.9 s on every question; E2B can't
  tell an on-topic passage from one that answers any better when asked separately); plain keywords without the model (Task 6:
  saves 4.5 s to first words, the one route under 9 s, but recall −2.4 points: names split into words, E2B's added terms
  lost, filler kept); the medical flag on the embedder's vectors (apoplexy scores −0.012, too thin a margin); passage trim
  (its embed cost about 4 s a question to save 0.9 s); the ranking gate (Task 3).
- **Think deeper removed** (Task 8): one LLM, `InstalledModels` is `(llm, embedder)`, tiers LIBRARY_ONLY and ASK, the
  storage columns stay written false, the eval report still reads old deeper records.
- **Declines fell 4 with Task 1's search changes** (unanswerables 001, 035, 057, 058, 059 answered); R2's `DeclineCheck`
  took 8 more back by rule.

Still open:
- The latency target (9 s; 12 s median): plain keywords were the one route under 9 s found, and a second try needs names
  kept whole (capital runs, adjacent words that make a title), filler words dropped, and a medical flag with a real margin.
- Neal's feel test on the release build path with no debug flags (R5 Task 7, R2 Task 10): never run as written; the closed
  test's feedback takes its place.
- Quantities with units, chains, and general question parsing; fine-tuning E2B (tried outside R2's tasks 2026-11-04/05 and
  closed: `docs/ask/r2-findings-2026-11-04.md` §12).

## Carried forward from V0

Measured on the Pixel 6 (2026-10-21, `docs/superpowers/spikes/2026-10-voice-spike-results.md`): Piper through sherpa-onnx at 2 threads has a real-time factor of 0.11–0.14 (0.14–0.15 with E2B resident on the GPU, 2.3 GB peak), first audio 250–400 ms for ordinary sentences and up to 1.6 s for 190-character ones, +420 MB of process memory while speaking; the system engine (Google TTS, 29 offline English voices) is at 0.06 and ≤ 573 ms; Kokoro is 1.5–2.2× slower than real time and slower with more threads. 1638 JVM tests pass.

What V1 carries:
- **The screen-off run is V1's acceptance test.** With the screen dark and no foreground service the process is confined to the little cores and every number was five to ten times worse (Piper at RTF 0.6–2.3). Read-aloud must synthesize under `PlaybackService`'s foreground service and be measured there on the three spike passages before it is called done; if the restriction stays, the look-ahead grows from a sentence to a paragraph.
- **Engines:** system `TextToSpeech` default plus Piper via sherpa-onnx; **Kokoro dropped** for this device class. Threads fixed at 2. Look-ahead one sentence (two when memory allows), optional clause split for a read's first sentence.
- **sherpa-onnx callbacks must be object expressions**, not lambdas: the JNI looks up `invoke([F)Ljava/lang/Integer;` by reflection and Kotlin 2's invokedynamic lambdas lack it (the first run died with `SIGABRT`). `SherpaTts` does this; anything new handed to sherpa must too.
- **Memory:** ONNX Runtime's arena grows to about +420 MB during synthesis and stays until the engine is freed. Gate voice downloads by device tier like models; consider freeing the engine after a long pause; measure on a 4 GB phone when one is at hand.
- **Voices and licences:** the catalog voice is `ljspeech` (public domain). `libritts_r`, `arctic`, `ryan`, `amy` and `hfc_*` are fine-tuned from the non-commercial `lessac` and are out; the second voice is chosen in V1 after a licence check. Each Piper voice carries its own 18 MB `espeak-ng-data`; ship one shared copy. The voice download group is model, `tokens.txt` and the shared `espeak-ng-data`.
- **Listening (Neal, 2026-10-21):** system 2/4/4 (naturalness, names and numbers, pacing), ljspeech 4/2/5, libritts_r 5/3/2 (speaker 2 is male), Kokoro 2/3/3 with a high-pitched noise. So the downloadable Piper voice is the product and the system voice the fallback. Every Piper voice said "rossetter" for Rosetta: the shared espeak-ng phonemizer, so **V1 needs a pronunciation override path** (espeak-ng extra dictionary in the shipped `espeak-ng-data`, or word-level overrides before synthesis). libritts_r pauses at numbers; ljspeech's pacing suits Research answers. The best-sounding voice is the lessac-derived one we cannot ship, which raises the stakes on V1's second-voice licence search.
- **System engine:** `synthesizeToFile` to the cache dir plus `Wav.read` worked for every sentence and `onAudioAvailable` gave real first-audio times, so the file path stays; no need for the pipe variant.
- **Music under the voice** cost more CPU than E2B did (`MediaPlayer` decoding took the voice from RTF 0.11 to 0.18); the voice still has four times the headroom it needs. The mix is heard on the phone only (Task 5).
- **Tooling kept:** `VoiceSpikeActivity` takes intent extras for unattended runs, `tools/spike/voice/run-voice.sh` drives one run, `tabulate.py` makes the tables; the activity keeps the screen on and shows over the lock screen. The activity opens a new on-phone log file on every `onCreate`, so a recreated activity splits its log; logcat's ring buffer dropped the first lines of the eight-minute Kokoro runs. Listening session (Task 5) and Neal's confirmation of the decisions are open; the WAVs are at `/Users/s.nealthompson/Developer/Granger/voice-spike-2026-10-21/wav/`.

## Carried forward from V1

Built 2026-10-21/22 on `worktree-voice-v1` (`2026-10-21-plan-v1-voice.md`; 1730+ JVM tests pass). Neal's Pixel 6 walkthrough (2026-10-22) passed after three fix rounds, each found from the device log: a Kokoro spike build outranked the catalog voice (ranking fixed); the e-book stopped following after one page (the voice-move grace lived in the Compose screen and read zero; a reader opened onto an already-reading voice built no read source); and Read aloud restarted from the paragraph before the page or the chapter's start (Readium's `firstVisibleElementLocator()` is the first element that *touches* the page and its content iterator positions only by that element's selector; `FirstVisibleText` now asks the WebView for the first word inside the page). Neal's own finding: `libritts_r` at 0.8× reads books most naturally; it is the spike's unshippable copy on his phone, which keeps the second-voice licence search alive.

What V1 measured:
- **Screen-off run passed.** Under `PlaybackService`'s foreground service with the screen dozing for eight minutes, Piper ljspeech read 56 sentences at RTF 0.17 (worst 0.21) and the system voice 54 at 0.05 (worst 0.09), with no stall and one sentence of look-ahead. The foreground service lifts the little-core confinement V0 hit.
- **Audio focus from the background is refused** (Android 14+: the app must be on top or already hold a foreground service). The voice starts from a reader on screen, so the first play is safe; anything that starts it from the background (a restore then play, project 4's actions) must go through the media session's play.

What V2 carries:
- **The mix and the transport routing:** music under the voice at the remembered level, transport driving the voice in `SessionPlayer` while music plays, perhaps a notification provider of our own. In V1 starting the voice pauses music.
- **The full-view sheet, the rail entry for a live voice session, `ReadAloud.start` for project 4, spoken Research answers** (the `TextReadSource` is there; `AnswerText.segments` strips the markers).
- **The second catalog voice** after a licence check (from-scratch or permissively trained; `libritts_r` sounded best, reads books best at 0.8×, and cannot ship as is).
- **Text normalisation before Piper, years first:** espeak-ng reads "1799" as "one thousand seven hundred ninety nine" and "1962" as "nineteen hundred sixty-two"; a year pass ("seventeen ninety-nine", "nineteen sixty-two", "two thousand five") is the broad win for articles. `Pronunciations` (respellings) stays but its built-in table is empty: "Rosetta" and "Rozetta" phonemize identically (`espeak-ng -v en-us --ipa`), and every respelling Neal listened to kept the same hard final "ah", which is the ljspeech model, not the phonemes. The espeak-ng extra-dictionary route remains for names.
- ~~**The bottom bar's headphones button is stop, not pause:** Neal used it as pause and got a restart from the page. Worth a pause/stop pair or a label once the full-view sheet lands.~~ Overtaken: the Listen button shows only while idle; once this text is being read it leaves the bar for the mini player's controls.
- **Signing:** the ljspeech zip is on release `voices-v1` (2026-10-22, via `gh release create`); the catalog rebuild and re-sign (`tools/catalog-gen/catalog_gen.py build` then `sign`, committed on main where the app fetches it) is the last step for the Get button.
- **Small debts:** the section title of a book comes from the locator's title (the test publication has none); a restored book's `Publication` stays open for the process; the `recent` cache in `ReadAloudEngine` re-synthesizes after a speed change; `advanceUntilIdle` skips background-scope work in kotlinx-coroutines 1.11 (tests advance time explicitly); Readium parses on real threads, so its view-model tests poll; ICU is a stub off Robolectric, so `Sentences` falls back to a punctuation split.
- **Rail and widget:** a `voice:` recent play resumes through `PlayResumer`; the widget's resume ignores the voice (its saved state has no tab).

## Carried forward from V2

Built 2026-10-22 on `worktree-voice-v2` (`2026-10-22-plan-v2-voice.md`), merged the same day after Neal's walkthrough ("years sound better now"; music under the voice works; the Music tab's play button stuck on play and couldn't pause the music under the voice, fixed; "the rest is fine for now").

What V2 settled:
- **No `ForwardingSimpleBasePlayer`.** Its public `seekToNext()` is final and only reaches `handleSeek` when the reported playlist has a next item, so a one-item playlist (the voice's carrier, a single-file audiobook) would swallow next and previous from the notification and the headset. Music under the voice plays on a **second ExoPlayer** instead (`musicUnderFactory`, `musicUnder.volume = mix × duck × fade`); `SessionPlayer` is V1's. The queue moves between the players with its index and position (a short gap at the hand-over).
- **The second voice is not a Piper pick.** Licence check: `libritts-high` (CC BY 4.0, from scratch) is the only clean LibriTTS voice and is eight times too slow (RTF 0.99 screen on, 1.38 off; int8 slower; 4 threads no help); the four clean medium LibriVox voices (`norman`, `kusal`, `kristin`, `john`) sound no better than `ljspeech` to Neal. So V2's Task 3 (the catalog entry) waits for **V3**, a medium model fine-tuned from the `ljspeech` checkpoint on LibriTTS-R.
- **Never free the sherpa engine under a sentence in flight:** a voice switch mid-sentence crashed the process (SIGSEGV in `libsherpa-onnx-jni.so`); `ReadAloudEngine` retires an engine after its producer ends and `SherpaTts` gates generate and free on one lock.
- The text pass is **US spelling** ("kilometers"); bare four-digit numbers 1000–2099 are years unless a unit, a per-cent sign, an ordinal suffix, a currency sign, "#" or "No." says otherwise.

What V3 and later carry:
- **"Australiar", "Rosettar":** words ending in "a" come out with an "r" from `ljspeech`; the phonemes are right (V1), so it is the model. V3's listening check must include a sentence with Australia, Rosetta and area. Neal, 2026-11-05: gone on the three current voices (Owl, Nanny, Professor).
- **Music under the voice, the UX:** the mini-player is clunky when both play (Neal); on the Music tab the music under the voice has play/pause and next only (previous, seeking, shuffle, repeat and the queue sheet are inert in that state); the music is not saved on a tick while under the voice (only at the hand-over and the switch), so a crash loses its position since then; a restore after process death brings the voice back alone (Decision 4).
- **Spoken answers:** ~~the medical banner is spoken first only when the pipeline's Medical event came before the first Partial~~ (overtaken: the pipeline flags Medical before the reply streams, `medicalIsFlaggedBeforeTheReplyStreams`); the last sentence of a streaming answer is held until the text is complete (the spoken form is trimmed, so the trailing-space signal comes from the raw text).
- **Multi-speaker voices:** done in V3 (below).
- **A newer-engine spike** (KittenTTS v0.8, Pocket TTS) stays parked; Supertonic is out (OpenRAIL-M).
- **R3 (deep links, `r3-deep-links`)** touches `ResearchViewModel`, `ResearchScreen` and `GrangerNavHost` beside V2's hunks and adds the same `player: PlayerHub? = null` parameter; it rebases onto this merge.

## Carried forward from V3

Built 2026-10-22 to 2026-10-26 on `worktree-trained-voice` (`2026-10-22-plan-v3-trained-voice.md`; recipe and training story in `tools/voices/train/README.md`).

What V3 settled:
- **Speakers are named by the voice itself:** the model's `.onnx.json` `speaker_id_map` (`export_voice.py --speakers 3922=Maggie`). A voice whose speakers have names is listed once per speaker ("Granger voice (Maggie)"), saved as `granger:<dir>@<n>` (speaker 0 stays `granger:<dir>`, so V1's choices decode); reader numbers are not names, so a LibriTTS voice as trained is listed once. A saved speaker the voice lost falls back to the same voice. The catalog needs no speaker list.
- **The catalog was patched, not rebuilt:** the voice was copied from `curated.json` into the built `catalog.json` and re-signed, so the Kiwix snapshots and R1's vectors didn't move. The next full `build` picks it up from `curated.json`.
- **RunPod:** official PyTorch template with an empty start command; the network volume refuses chmod and Unix sockets (venv and data on the container disk, `runs/` on the volume); a read/write API key on the pod lets it remove itself. About $15 of credit is left.

What V3 carries:
- **A third fine-tune round (Neal, 2026-10-26: "plan for another fine-tune session later"):** the voice is short of `libritts` on inflection and flow. Not the phone: the same samples come out on any hardware. Candidates, cheapest first: a two-speaker stage from epoch 796 on Maggie and Martin alone (the 40 others were for timing and stress); more audio per speaker (the 29 and 19 minutes are all `train-clean-360` has of them; LibriTTS-R's `train-other-500` may hold more, or a reader with more audio takes Martin's place); a larger model would cost the phone speed it now has (0.16 against the 0.5 bar). A new round ships as a new voice id (a catalog asset never changes).
- **Default voice:** `ljspeech` stays first when nothing is chosen (`InstalledVoices.CATALOG_VOICES`); whether Maggie should be the default is Neal's call after living with it.

## Carried forward from H1

Built 2026-10-22 on `h1-readiness-model` (`2026-10-22-plan-h1-readiness-model.md`; spec `docs/superpowers/specs/2026-10-21-home-readiness-onboarding-design.md`). **1824 JVM tests pass** (after the rebase onto the V2 merge, 432dd3d) (`./gradlew testDebugUnitTest` plus `./gradlew :core:research:test`) and 40 catalog-gen tests (`~/.venvs/granger-catalog/bin/pytest tools/catalog-gen`). No schema change, no new dependency. Neal's Pixel 6 walkthrough passed the same day (below).

What landed:
- **The family table** (`tools/catalog-gen/kiwix_families.json`, now 203 rows) carries a `domain` on every row: the nine ids or `null` for storage-only families (games and fan wikis, comics). Sub-rows split Wikipedia's subject packs (medicine, the sciences, history → thought, geography → maps, computer → technology, knots → making, cinema → literature, sports → none), LibreTexts (med, eng, the social sciences) and the Stack Exchange sites (food, making, medicine, science, maps, thought, literature, reference, none; technology is the catch-all) before each family's catch-all. **ZIM names carry no flavour suffix**, so a sub-row regex ends in `$`, not `_` (the first build put every Wikipedia pack under reference).
- **The tiers** live in `curated.json` → `readiness` (spec §3.5) by pack id, with `@granger-classics` and `family:maps` tokens; `catalog_gen.py` validates every token against the built catalog, folds essential into comprehensive, writes `domain` on packs and books (Classics by section: Scripture & religion and Philosophy → thought) and generates the `efficient` (360 items) and `comprehensive` (431) presets. The Kiwix report gained "Listed, by readiness domain". The regenerated catalog: 927 packs (technology 357, maps 205, literature 82, reference 81, science 58, making 25, food 25, medicine 17, thought 17, storage-only 60), 347 books (literature 284, thought 63), 0.98 MB.
- **`:core:catalog`:** `PackEntry.domain`, `BookEntry.domain`, `Catalog.readiness` (`Readiness`, `Domain`); the parser drops tokens it can't resolve and folds essential into comprehensive. `PublishedCatalogTest` pins the nine ids and that no token was lost.
- **`ReadinessModel`** (pure, in `:app`): coverage per domain (None / Basic / Comprehensive; an installed pack resolves by `zimUuid` then `zimName`, so any flavour satisfies a tier item; only `PackStatus.OK` packs, OK Granger books and `INSTALLED` records count), the three signal kinds (empty domain with the smallest missing essential; a pack over a year old with a newer snapshot in the catalog; no full-text index), storage by source (Kiwix, Granger, Archive.org, LibriVox by the `media:librivox:` group, My books from imports, models, voices, and phone media as "not stored by Granger").
- **The Readiness screen:** This phone → What you hold offline (nine rows with `DomainBar`, tap → the Kiwix screen filtered to the domain) → signals (three, then Show all) → Storage (volumes, then By source) → Files (the integrity rows as before). An older cached catalog shows "Refresh the catalog to see your coverage." `ReadinessContent` is the testable composable; the list has the test tag `readiness-list`.
- **The Kiwix screen** takes `SourceRoute(scope, domain)`: one chip with the domain's title and ✕ in place of the category chips, Recommended = the domain's tier items (essential first, uninstalled before installed), the rest by category unfolded; an unknown domain id shows everything.

Builder's calls (spec §10 lists the design ones):
- A `family:` essential (the region's map) gives no "empty domain" signal: onboarding (H3) picks the region, so Readiness has nothing to name.
- A pack listed in two domains' tiers appears once in the generated presets; tier lists may name a pack of another domain (Wikipedia's best articles under thought), and the generator allows it.
- `Source` rows are all returned (eight, in order); the screen hides the empty ones and always shows phone media.
- The Readiness view model now calls `catalog.load()` (the cache; `MainActivity` does too) and takes `bookshelf` and `catalog`.

What the walkthrough measured (Neal's Pixel 6, 2026-10-22, 33 Kiwix packs, 347 Classics, 3 models):
- Eight domains Basic, Technology "No essentials yet · 2.2 GB held · the essentials are 910 MB". Medicine 2.3 GB of 5.5 GB, Reference 16 GB of 71 GB, Literature 82 MB of 21 GB (the Classics). Two signals: Technology's empty domain (Computer by Wikipedia, See → the Kiwix screen filtered) and Haiti and Dominican Republic unsearchable. By source summed to the 37 GB Granger uses (Kiwix 31 GB, models 5.1 GB, Archive.org 356 MB, LibriVox 216 MB, Granger 179 MB).
- Medicine's tap, the chip's ✕, Settings → Readiness and the Library top bar all behaved; a catalog refresh against `main` (older, no readiness block) kept the cached one with no message. No crash.
- Two copy fixes landed from the walkthrough: a domain with packs outside its tiers says "No essentials yet · X held" instead of "Nothing yet" while its bar shows a fill; the Settings entry's line describes the new screen.
- The catalog on the phone was seeded into `files/catalog/` from the branch (signed; newer than `main`'s), since the app fetches from `main`.

~~Neal's calibration notes, for a later session (with the catalog's target size, about 90 GB, "to reach good levels across the domains"):~~ Done in H4 (2026-10-23).
- ~~**Stack Overflow is in Technology's comprehensive tier at 115 GB**, so the bar barely moves at 2.2 GB held; and its topics run well outside technology. It should not count that way.~~
- ~~**Duplicated material inflates the sums.** The tier bytes add every listed flavour: Medicine's 5.5 GB counts WikiMed with and without pictures although installing either satisfies the item (satisfaction is by `zimName`; the bytes are not). The same for a mini pack whose content is inside a bigger one. The fix is to count one entry per `zimName` in the tier bytes (the listed flavour, or the largest) and to decide what a contained pack contributes.~~

Still open:
- The catalog on `main` is still the 2026-10-22 one without domains; the signed one on this branch goes live when the branch is merged and pushed (the app fetches from `main`). R1 Task 10 rebases its `vectors` edit onto this catalog-gen (the R1 session agreed, 2026-10-22; its vector set uses the same nine ids).
- A "Granger Classics" pack record (2026-10-16, 84 MB) shows as Missing under Files on Neal's phone: a leftover ledger row from before the Classics became books; it counts in the Granger source row until it is removed or re-downloaded.
- Signals are capped at three per kind order (empty, stale, unsearchable), not ranked by size; a phone with many unsearchable packs lists them all under Show all.
- Stale uses the download record's `snapshotDate`, else the ZIM's own date; a by-hand pack with a blank date is never stale.
- `DomainBar` isn't measured on the phone (6 dp, a 1 dp essential tick; the tick hides under 1 % or over 99 %).
- The `starter` preset stays beside `efficient` and `comprehensive` until H3 decides.
- The monthly Kiwix regeneration now carries the domains; a new family with no `domain` key is caught by `test_real_family_table_has_a_domain_on_every_row`, and a pack whose domain isn't one of the nine fails the build.

## Carried forward from R3

Built 2026-10-22 on `r3-deep-links` (`2026-10-22-plan-r3-deep-links.md`), rebased onto the V2 and H1 merges; **1871 JVM tests pass**. No schema change (library v11). Neal's Pixel 6 walkthrough the same day, with logs captured:
- **Passed:** an article citation opens at its section with the cited sentence highlighted; a book citation ("take no thought for the morrow") opens at the passage; a selection sent from a book opens back at it; a chapter citation ("the white seal jungle book") shows Play, plays from that chapter and opens the audiobook at it; old chats' citations still open; a removed book ("Ray C.") gives "That source is no longer in your library."
- **Passed, second round:** a song citation ("which song on the Holst album is about war?") shows Play, which starts Mars while Research stays on screen; a tap opens the album with Mars marked.
- **Not checked:** the moved-page note (hard to set up by hand; covered by `CitationOpenerTest.aMovedArticleOpensThePackMainPageWithTheNote`).

What R3 leaves for projects 3 and 4: `PassageAddress` (format/parse; `ChatTurn.addresses()`), `CitationOpener.open(address)` for a bare address, and the fallback chain (spec §7).

Neal's findings from the walkthrough, outside R3's scope:
- **Media needs a cue word to win.** A media card beats the articles only when the question has a media word (`MediaCues`, M3), so "holst mars" and "which movement of the planets is about war?" got wiki cards although the album is on the phone; "the white seal jungle book" reached its card. **In R2** (Neal, 2026-10-22): add "movement", "piece", "suite" and "chapter" to the cue words, with tuning-split questions for them.
- **"What do I have in my library on X?"** ("on medicine" → "not in your library"; "on philosophy" → a generic answer whose first card was a bash doc) is a question about the library, not a passage search. Research has no answer path for it yet; a decision for Neal (R2, H2 or project 4).
- **Vocabulary-gap questions still miss:** "what book has a marooned guy wanting a bit of cheese?" (Ben Gunn, *Treasure Island*) gives "not in your library", and Best guess calls it too vague; "a bit of toasted cheese" finds recipes. This is R1's dense retrieval, not merged yet; worth adding to R2's tuning or held-out set.
- **"Loading model" on nearly every question:** the model unloads after two quiet minutes (`ModelManager.releaseAfterMs = 120_000`); Neal's questions were 2½–6 minutes apart (10 loads in 33 minutes). A longer timer keeps about 2 GB resident longer: a trade-off to decide.
- **Think deeper (the larger model) has never added value for Neal**, as R0 found; whether it stays is open.
- ~~**Research UX:** + doesn't start a fresh, clean chat; Back leaves Research across the app instead of going to the chat list (today the list is reached only by deleting the current chat).~~ Fixed: + opens a fresh chat (a3fac579); Back returns to the earlier chat only when this one came from the Chats sheet (U3a Decision 9). (2026-11-02)
- **V2 follow-up:** with read-aloud on, a speaker icon for the Research chat does nothing when tapped (R3 doesn't touch those lines; the spoken-answer button or the rail's live entry, not yet narrowed down).
- **E-book reader:** copying and pasting a selection is sometimes jittery and buggy. Narrowed 2026-11-05 (Neal: dragging upwards): when the start handle enters a paragraph that began on the previous page, the selection flips on each move between the finger and a place far back on that page (logged over the debug bridge: start 11401, 9946, 11401, 9946…). The page doesn't move and hit-testing is clean (4,325 points, none off the page), so it is the WebView's handle logic on a paragraph split across columns; `flow-root`, `box-decoration-break` and `contain` didn't change it, and putting the last good selection back from script loses the handles and menu. **The flash stays.** Fixed, `reader-cleanup`: an action now clips the selection to the current column first (`OnPageSelection`: 1,929 characters down to 789, checked through Search on the Pixel 6), so Copy and Highlight don't take the page before; with the bars up the column still includes lines under the top bar. Back with a selection used to leave the book with the menu floating over the Library: Back now clears the selection first, and leaving closes the menu.
- ~~With the reader's theme opposite the app's, full screen showed the app's colours at the rail's and mini-player's edges.~~ Fixed 2026-11-05, `reader-cleanup`: both readers paint the page's colour behind the page (Neal checked on the Pixel 6). An error screen keeps the app's.
- In-book search stays in reading order, your highlights first (Neal, 2026-11-05): settled, not a defect.

## Carried forward from H2

Built 2026-10-22 on `h2-home` (`2026-10-22-plan-h2-home.md`; spec `docs/superpowers/specs/2026-10-21-home-readiness-onboarding-design.md` §5), rebased onto the R3 merge (cd3059f) before the walkthrough. **1914 JVM tests pass.** One migration: `library.db` is at **schema 12** (`home_feeds`, `home_draws`; only creates tables). Jsoup is now an `:app` dependency (the day article, page titles, lead images).

What landed:
- **Home is the first rail tool** (`RailTool.HOME`, `HomeRoute`), pushed over the Library root so Back from it lands on the Library, as Search does. `LaunchDecider` sends first run, a crash, a reboot and "nothing to resume" to Home; a last tab whose pack is gone still lands on the Library with its notice. Settings → Appearance → **Open to: Where I left off / Home** (`AppearancePrefs.openTo`, not a separate launch store).
- **The strip:** nine dots at three alphas (None, Basic, Comprehensive) and the first signal, or "Refresh the catalog to see your coverage." / "Ready."; the strip opens Readiness. **Continue** is the rail's tabs and plays (pins first, then newest, eight at most) as cards; no second query.
- **Feeds** are rows of `home_feeds`: `scope` (`library`, `pack:<zimName>`, `family:<family>`, `collection:<id>`, `music`, `audiobooks`) × `kind` (`RANDOM`, `ON_THIS_DAY`, `SEARCH`) × `query`. A feed whose scope names nothing on the phone is hidden, so the default **Quotes** feed sits dormant until a Wikiquote pack is installed. The four defaults are seeded once (`home.seeded`): On this day and Random over `family:wikipedia`, Random over `collection:c:granger-classics`, Random over `family:wikiquote`.
- **Drawn once a day:** `FeedDrawer` seeds its choices from `epochDay xor feedId` and the cards are kept in `home_draws` as JSON for the day; a resume after midnight redraws; a cached card whose pack or book is gone is dropped and the row redrawn. Random over a pack is `randomPath()` five times; over a book collection, poetry, scripture and philosophy get a random chapter (a `BookChunk`) and a novel or play opens at the start or where it was left (Neal); over music, five albums. **On this day** parses the day article (`October_22`, `A/October_22`) with Jsoup: three events, a birth and a death, each opening the article at its section (`ReaderRoute.fragment`); a pack without the article falls back to a search for the date. **Search** takes thirty hits and keeps five, rotating with the day. Kiwix cards carry the article's lead image (`ArticleThumbnails`: first usable `img`, read from the ZIM, kept as a JPEG under `cache/home-thumbs/`); book, album and audiobook cards their own cover.
- **Add feed** is an inline panel at the top of Home (an `AlertDialog` ran out of memory under Robolectric): From (the library, each whole pack, each collection, Music, Audiobooks) × Show (Random / On this day / Search) × a query. A long press on a feed's title offers Move up, Move down, Remove.

What the walkthrough showed (Neal's Pixel 6, 2026-10-22): Home first on the rail; the strip with the Technology signal; Continue with Neal's tabs and plays; On this day over "Best of Wikipedia" fell back to the date search (that pack has no day article; a full Wikipedia has); Random Wikipedia and Random Classics rows; force-stop and reopen kept the cards; a reboot and Open to: Home both landed on Home; adding, moving and removing feeds worked. Verdict: "Nice!", "Works" on every step.

Builder's calls:
- Home is pushed over the Library, not the root (Decision 1): Back from Home is the Library, and the resume stack stays Library → reader.
- The dip-in rule reads the book's `subjects` (the Classics' category is stored there): poetry, poem, scripture, religion, philosophy, quotation, aphorism, essay, proverb. An imported poetry book behaves the same.
- Day-list cards carry no picture (they are lines, not articles); Random, search and fallback cards do. Thumbnails are read for the five kept hits only.
- Scope resolution for `family:` uses the cached catalog's `family`, else the ZIM name's first word; the first whole pack of the family wins ("Best of Wikipedia" before a full Wikipedia, by library order).

Still open (for H3 and later):
- **The strip as a swipeable reader** (Neal): each dot a page you can swipe through for a quick read of that domain. H3's Welcome screen or a Home follow-up.
- **A cover-art scraper** for albums, e-books and audiobooks without art (Neal): Granger has none; a Plan 10-era item with its own licence questions.
- ~~A day feed over a pack without the day article says "October 22" over search hits; a "Mentions October 22" subtitle would be clearer.~~ Fixed 2026-11-02: titled "Mentions October 22", `cl-cleanup`.
- ~~`family:wikipedia` picks the first whole pack of the family; a preference for the fullest (by size) would favour a full Wikipedia over "Best of".~~ Fixed 2026-11-02: every pack is tried for the day page, `cl-cleanup`.
- H3 needs: Start → Home (`StartScreen.Home` exists), the default feeds for a fresh library (they seed on first Home with no packs and resolve as packs arrive), and the strip's first signal as the onboarding nudge.
- ~~The thumbnail cache lives under `cacheDir` and is never pruned by the app; the OS may clear it, and the card then shows its icon.~~ Fixed 2026-11-02: pruned to 50 MB at start, oldest shown first, `cl-cleanup`.
- Cached draws carry `Cards.VERSION` (1 since thumbnails); a draw from an older format is redrawn, so a feature that changes what a card carries bumps the version rather than waiting for midnight.

## Carried forward from H3

Built 2026-10-22 on `h3-onboarding` (`2026-10-22-plan-h3-onboarding.md`; spec `docs/superpowers/specs/2026-10-21-home-readiness-onboarding-design.md` §6). **1936 JVM tests pass**, 44 catalog-gen tests. No migration. The catalog is regenerated and signed on the branch (926 packs: Kiwix retired one since the morning; the `onboarding` block with seven use cases and ten larger areas); it goes live when the branch is merged and pushed. R1 Task 10 rebases its `vectors` edit onto it (the R1 session agreed, 2026-10-22).

What landed:
- **`curated.json` → `onboarding`:** `useCases` (id, title, blurb, `items` in the readiness token grammar) and `regions.larger`; `catalog_gen.py` validates every token with the same `check_token` the tiers use and every larger id as a maps pack; `:core:catalog` has `Catalog.onboarding` (`Onboarding`, `UseCase`) and drops what it can't resolve. `PublishedCatalogTest` pins the seven ids and that no token was lost.
- **`OnboardingModel`** (pure): the start choices from the `efficient` and `comprehensive` presets with a collection's books folded into one line; one line per ZIM (the larger flavour); regions as the maps family split by `larger`, searchable; each use case's additions beyond what is chosen or installed (`family:` contributes its smallest pack); the review with every item once and the total against free space.
- **`OnboardingViewModel` + `OnboardingScreen`:** one route, five steps (Welcome, This phone, Pick a start, Your situation, Review and start), Skip in the top bar, Back steps back and is Skip on Welcome; "Neither, I'll choose later"; the installed set is the Kiwix screen's rule plus every flavour of an installed ZIM; Start enqueues one `onboarding:<epoch>` group through `downloadSpecOf` (now public in `:core:downloads`, with a `groupId`) and a refusal stays with a notice; `BrandLockup` is the launcher icon's foreground layer and the name until Task 5.
- **Launch and Home:** `StartScreen.Onboarding` when `onboarding.done` is unset, before every other rule; the nav host opens Home then the flow (Decision 1); Home shows a "Setting up · n of m · x of y" strip for the newest onboarding group until it lands (failures say so; tap → the Kiwix screen); Settings → Readiness → "Set up suggestions again".

What the walkthrough showed (Neal's Pixel 6, 2026-10-22; the first-run path ran because the install carried no mark, the re-run from Settings): every step "good" or "works"; the placeholder lockup is fine "ahead of branding"; two things fixed on the spot: Pick a start listed WikiMed with and without pictures (the comprehensive preset carries both; now one line per ZIM, the larger flavour, and an installed flavour counts as holding the other); and **Puerto Rico was not in the region list**: Kiwix has no pack for it, but Neal found it inside the Central America pack with the rest of the Caribbean, so the catalog gained `regions.covered` (per larger pack, the places inside it with no pack of their own: Puerto Rico, Trinidad and Tobago, Barbados, the Lesser Antilles, Cayman, Aruba, Curaçao, Martinique, Guadeloupe, Turks and Caicos, Anguilla, Montserrat, "Caribbean"); searching one finds the pack under the place's name. Neal would like smaller areas partitioned off such packs, which is Kiwix's to do.

Builder's calls:
- The region list is Kiwix's maps family as published: no states, no territories without their own pack, except the places `regions.covered` names (a data table, so the next Caribbean or Pacific find is one line in `curated.json`). A blind "nearest larger area" fallback (Puerto Rico → North America, 20+ GB) would mislead; a named place → its real pack does not.
- `@collection` in a use case means the whole collection (all 347 Classics under Faith & philosophy), not the thought books only as the plan first said; with Efficient chosen it adds nothing, and the Classics are 179 MB.
- The "See" link maps use cases to readiness domains in the view model (`DOMAIN_OF`), not in the catalog: the Kiwix screen filters by domain, and seven fixed pairs don't need a schema.
- The first-run check ran on the phone by the missing mark rather than on an emulator: this Mac has no AVD, and clearing one preference file reproduces a first launch without touching data.

Still open:
- **Task 5, the brand on Welcome**, after Neal's decision (`BrandLockup` and its assets; the launcher icon if the decision includes it).
- Plan 10 slots billing and the telemetry opt-in into the flow (spec §6).
- ~~The readiness calibration session (from H1) also decides what the Comprehensive start should count: today it is the comprehensive preset as generated, with the flavour fold applied on the phone.~~ Done in H4: the presets carry one pack per ZIM and leave out a contained one (Comprehensive about 90 GB).
- A fresh install with no cached catalog shows "Refresh the catalog to see the choices" on Pick a start (tested in the JVM suite, not on a phone).

## Carried forward from H4

Built 2026-10-22/23 on `h4-readiness-calibration` (`2026-10-22-plan-h4-readiness-calibration.md`). **1949 JVM tests pass**, 50 catalog-gen tests. No migration. The catalog is regenerated and signed (926 packs; Efficient 359 items, 11.1 GB; Comprehensive 424 items, 90.3 GB, plus the region's map); it goes live with this merge. R1 Task 10 rebases its `vectors` edit onto it (granger-0d agreed, 2026-10-22).

What landed:
- **The tiers** (Neal's calls, 2026-10-22): Stack Overflow, Gutenberg LCC-PR and math/stats Stack Exchange leave the tiers (they stay in the catalog); Reference's comprehensive Wikipedia is Top 1M without pictures (17 GB), not the full one; Wiktionary moves to comprehensive. Per domain, essential / comprehensive: medicine 1.0 / 4.4 GB, food 0.1 / 4.9, making 3.6 / 12.4, science 2.3 / 13.7, technology 0.9 / 10.9, maps 0.3 / 4.0, reference 2.7 / 32.9, literature 0.1 / 4.6, thought 0.0 / 2.5. The Kiwix report prints these lines.
- **`readiness.contains`** (`curated.json`, `Readiness.contains`, `containers()`): full Wikipedia holds every `wikipedia_en_*`, Top 1M holds Top and the 100, Top holds the 100. A held pack counts as installed for its tier and onboarding, and its bytes count zero in a tier that lists its container. Measured on the WP1 lists: Top 1M holds all of Top but only 18–39 % of a subject pack's articles (83–94 % of their page views), so subject packs are not contained.
- **One pack per ZIM** in tier bytes (the largest listed flavour) and in the presets (the comprehensive flavour in Comprehensive).
- **From the walkthrough:** By source rows open to their own files with Check and Download again, and say "N need attention" in red; the Files header and the Packs, AI models, Voices and Music & audiobooks lists are gone (Neal: the Packs list named every e-book and download on one page). A domain whose bar holds packs outside its essentials says "No essentials yet for …" in its signal, not "Nothing yet".

What the walkthrough showed (Neal's Pixel 6, 2026-10-22/23): Technology reads against about 11 GB, Medicine counts WikiMed once, Reference's essentials 2.7 GB; Pick a start about 11 / 90 GB with Top 1M, WikiMed once and no Stack Overflow; no level fell. The files-under-source rework and the signal wording passed on a second install.

Still open:
- **No easy way to see what is downloading now** (Neal, 2026-10-23). Progress shows per item on the Kiwix and source screens and in the onboarding strip on Home, but nothing gathers the active and queued downloads in one place. A home for it (a Downloads screen off Readiness, a rail badge, the notification as the entry) is a decision for a later session.
- The H1 "Granger Classics" leftover pack record now shows under the Granger source as Missing (one tap opens it) rather than under Files.
- ~~A source with hundreds of files (Granger's 347 Classics) lists them all when opened; there is no search or paging inside a source.~~ Done on Android in GRA-166 (2026-12-22): a source with more than 20 files has a find field over them in Outfitting. The iPhone's is still to do.

## Carried forward from P2

Walkthrough on the Pixel 6, 2026-10-24 (both databases backed up to `files/db-backup-2026-10-24-p2/`). Passed: the 12→13 migration on Neal's library; `KiwixZimArchiveTest` on the phone (13/13, with the PDF copy-out); import of a real 318-page archive.org Text PDF, a scan and an owner-password copy (refused); place through rotation, process death and a cold start; Contents, bookmarks, Page by page and Scroll, Whole page and Width, Night on text and scan pages; Search "floodproofing" → "p. 12" → opens at p. 12; Research cites p. 128 and p. 204 and opens there; indexing 31 s for 318 pages (bar 60 s), 11 s for a 630-page archive.org PDF, and a kill mid-index resumes on the next launch; archive.org Get · 561 KB and Get PDF · 109 MB, the prompt, Don't ask again and the Settings switch, two books with "(PDF)", Remove takes both; an irp.fas.org pack PDF opens on the first tap after a cold start, Back returns to the article, History reopens it at its page.

Fixed during the walkthrough:
- archive.org OCR writes a line-end hyphen as `¬`; the text joiner now takes it (and soft and Unicode hyphens). "flood¬ / proofing" had been indexed as two words.
- An import wasn't indexed until the next launch (EPUBs too); an import now starts the indexer.
- A PDF bookmark read "Bookmark · 46%"; it is named by outline entry and page. Contents has no Highlights tab on a PDF.
- One foldout page (a 943 pt map in a 607 pt book) shrank every page under Whole page and pushed Width pages off to the right: Readium leaves AndroidPdfViewer's fit at "every page scaled by the widest". Each page is fitted on its own now.
- Research source cards for a PDF now name the page (spec §6.2 had it; the build missed it).
- The 100 MB prompt's "Don't ask again" label didn't tick the box; the whole row toggles.
- zimit packs title a PDF entry with its path; a pack PDF takes the PDF's own title ("Emergency Childbirth") then its file name.
- The archive.org Installed tab's row for an item with text and PDF showed the text's size only; it reads "561 KB + PDF 109 MB".
- Neal removed the Military Medicine pack: its PDF stayed in Home's Continue as "Removed book". A pack's documents now take their tabs, History rows, places and bookmarks with them, and a launch sweep clears any left from before.

Still open:
- ~~A PDF link tapped before its pack's archive is open loads in the WebView and shows nothing. Not reproduced on the phone (the article's own load opens the archive first); a `DownloadListener` fallback would close it.~~ Accepted 2026-11-05: the link is on a page the same archive just served, so the archive is open; never reproduced.
- Research answered "41,000 acres of saltwater wetlands" from a sentence about acres to be restricted (p. 204; the total is 40,000 on p. 12): an answer-quality case for R4, not a PDF bug.
- Not in this pass (spec §2, §7): read-aloud of PDFs, selection and highlights on PDF pages, in-book search in an open PDF, indexing pack PDFs, OCR, dense vectors for PDF chunks (R2 should take `PdfText` chunks).
- Night and Fit on a PDF rebuild the navigator (PDFium reads both only at layout); Sepia reads as Day on PDFs.
- Home cards now name EPUB chapters by their order among chapters with text ("Chapter n"); the old label used the chunk ordinal, which restarts per chapter.

## Carried forward from U3

Walkthroughs on the Pixel 6, 2026-10-28 and 2026-10-29: U3c on Neal's library, then the closing fresh install (uninstalled, nothing left on the phone, onboarding to Browse, Library, Listen, Ask). Passed after three rounds of fixes.

Fixed during the walkthroughs:
- Browse listed every pack under one heading; packs group by the catalog's readiness domain, then Other, then Maps, four to a section with Show all.
- Kiwix main pages (mwoffliner's picture grids) scroll in their own full-screen box that ignored the bars' padding; the padding reaches it, and its scrolling slides the chrome.
- A Contents, Bookmarks or Search jump in a book landed under the top bar; the jump hides the chrome. E-book text ran under the front camera with the bars away; the page keeps the cutout's inset.
- The rail's empty strip after it slid away in wikis: the rail stays in the wiki reader; e-books keep the slide.
- Main page out of the wiki's ⋯ into the top bar.
- Onboarding's region search: the keyboard covered the list and Next.
- Play/Pause twice in a reader read aloud: the mini player is the one place for playback; the bar keeps Listen only to start.
- The chosen voice didn't stick: a pick in the player only changed the current read, and a resumed text took its old voice. The pick is saved and used for every read.
- The player's Reader tab: the voice is a dropdown (Granger voices, then System voices); Stop and Open sit with the transport.
- Clear history and Remove from rail left items: a reader buried under the screen History opened over kept its tab; the live read-aloud row outlived its closed tab. Clear history keeps only the page under History and pins, takes closed readers off the back stack and stops a voice reading anything cleared; removing the open item goes Home and stops its voice.
- Opening a pack from Browse while it was open on the rail jumped to that tab; Browse opens a new tab at the main page.
- Pack PDFs: a junk metadata title ("file://C:\WINDOWS\...") gives way to the pack's own list (zimgit/nautilus `database.js`), the link's words or the file name; Contents falls back to PdfBox's outline; internal links jump (taps no longer turn the page over them).

Still open:
- The "Food for Preppers" PDFs are old web-page printouts: no outline, no links, the contents page is text. A contents list worked out from the text (and for old scans) is its own session. More broadly, making the Kiwix catalog friendlier to find things in is a big value add for the app (Neal, 2026-10-29).
- ~~On a Kiwix main page that scrolls in its own box, the saved place and read-aloud's follow-scroll still act on the window.~~ Fixed 2026-11-05, `reader-cleanup`: the place is saved and restored in the box. The follow-scroll already worked there (`scrollIntoView`); a citation's `scrollBy` doesn't, but main pages aren't cited.
- ~~`PlayerEngineTest.chapterChangeUpdatesTheTitleWithoutRepreparing` failed once in a full run and passed alone: a timing flake to settle.~~ Fixed 2026-11-02: it waits for the title, not a position (2 in 10 failed under load before, 12 in 12 passed after), `cl-cleanup`.
- Browse lists packs flat within a section; a pack family with many sizes could group further.

## Carried forward from L4 (Spanish vectors, 2026-11-01)

The Spanish vectors (194 files, 416 MB, release `vectors-es-2026-11-01`, descriptors on `l4-spanish-eval` and `l3-spanish-knowledge`) were built on the Mac on 2026-10-31 to 11-01. Two things for the next catalog build:
- ~~**English Python docs vectors are stale.** Kiwix published `devdocs_en_python` 2026-10-31; the vectors were built from 2026-08-02. Vectors fit one snapshot only, so the next catalog build reports them ("rebuild it") and leaves them out: that pack falls back to keyword search until its vectors are rebuilt (a few minutes on the Mac).~~ Done: the catalog carries vectors built from the 2026-10-31 snapshot (`devdocs_en_python_2026-10-31.gvec`; checked 2026-11-08).
- **The Spanish vectors can go stale the same way.** They match the Kiwix snapshots of 2026-10 (iFixit 2026-03). If Kiwix publishes a newer Spanish snapshot before L3's catalog is built and signed, that pack's vectors are left out; check the build's "Search vectors left out" report and rebuild any pack it names before signing.
- ~~**Spanish Ask isn't gated in code.** Ask is debug-only on main (`Features.RESEARCH`), so no release build reaches it. Before Ask goes on in release (F1 part 2, `f1-friend-build`), a Spanish-led question (`ResearchLanguage.main`) must stay off there until Spanish Ask's medical bar passes at the phone baseline (lexicon OR model flag on all three Spanish label sets; Plan L4).~~ Fixed: `Features.SPANISH_ASK` (debug only) — in release a Spanish-led question is declined as English only, with no search, model run or best guess, `ask-cleanup` 554a84dc. (2026-11-02)
- **From the Spanish walkthrough (2026-11-02, Pixel 6, build 1051):**
  - ~~Get more's search doesn't fold accents: "tranvia" doesn't find "La novela en el tranvía" (Clásicos; likely Kiwix too). Phones type without accents.~~ Fixed 2026-11-02: `getmore-accents` de70558b (books and Kiwix fold accents).
  - ~~Kiwix category names stay English in Spanish: the chips and section headings ("Medical", "Reference", "Literature & Drama"); likewise the Classics' English section names ("Scripture & religion") and the licence label "Public domain (US)".~~ Fixed 2026-11-08: `KiwixList.category` and `bookLicence` (Medicina, Escritura y religión, Dominio público (EE. UU.)), `es-timeindex`.
  - ~~The voice's name "Granger voice (Owl)" isn't translated (Settings, player).~~ Installed voices already read "Voz de Granger (Owl)"; Get more's catalog row now does too (2026-11-08, `es-timeindex`). Whether "Owl" itself becomes "Búho" is for the translation review.
  - ~~Saved shelf names stay English: "Granger Classics", "Music", "Audiobooks" (L1's "saved in the database" item).~~ Fixed 2026-12-22 (GRA-179): the built-in types (Música, Audiolibros, Literatura, Video, Mapas) and the app-made collections are named when shown, in Library, Listen, "Move to collection" and Search, on both phones. "Granger Classics" stays as it is on purpose (Plan L3: Clásicos Granger is the Spanish books' own collection).
  - Sizes print "1,0 GB": the app uses `es`, not `es-419` (L1 expected "1.0 GB" for neutral Latin American). A call for Neal or the reviewers.
  - Choosing Español as the app language also set the library's languages to Spanish only (English unticked). Per plan, but a bilingual user (Neal, learning Spanish) likely wants both; consider keeping English ticked when it was already the library's language.
  - ~~Kiwix's own titles and descriptions: "Equipo por Wikipedia" (the computer pack; override the title in curated.json), some descriptions in English ("An Offline Version of Wikivoyage in Spanish Language").~~ Fixed 2026-11-08: curated.json's `kiwix.copy` (a title or description for a ZIM name, not featured) gives Informática por Wikipedia and Cine por Wikipedia (was "Actores"); curated descriptions for WikiMed ("medical"), Wikipedia and Wikiviajes in Spanish, `es-timeindex`.
  - Wording for the review: "Los comienzos, Preparación y Conseguir más los usan."
  - Not walked: Define through English Wiktionary jumping to the Spanish entry (no Wiktionary on the phone; Define fell back to the system's apps, as designed).
  - Spanish Ask answered "cómo se purifica el agua hirviéndola" from Appropedia's Spanish pages but not about boiling: answer quality is the L4 baseline's to measure.
- **The owl speaks English only.** With the app in another language Ask shows the plain labels and declines (`owlSpeaks`). Spanish owl lines are copy for the translation review.

## Carried forward from the L4 baseline (2026-11-03 to 11-04)

The L4 baseline ran on the Pixel 6 (build 1083; grades in `tools/eval/grades/grades.jsonl`). Spanish Ask's medical bar passes with the pipeline flag (lexicon OR model) on all three Spanish label sets: 95/95 tuning, 100/100 held-out 1, 106/110 held-out 2 (the model flag alone 89/96/102). Answer quality is below the bar: tune-es grounded 41/63 (65%, bar 80%), unanswerable declined 36/41 (88%, bar 90%), mixed-es grounded 12/24. Spanish Ask stays off in release. The fixes since (`l4-baseline`, build 1109): a personal result as a number and "qué significa para mí" are personal medical questions; a word question answers from the word's Wiktionary entry first (dictionary form for an inflected word; senses without quotations); the rewrite asks for Spanish search words with a Spanish example, and drops a lone "word"/"palabra" keyword. Checked on the phone 2026-11-04: the medical bar is unchanged (95/95, 100/100, 106/110, `l4-medical-es-2`), English word questions 3/4 grounded (2/4 before: "betimes" now answers its meaning, `l4-words-en-3`). Neal (2026-11-04): Spanish answer-quality runs wait for the Ask R&D (R2) to settle, as it will likely change the design.
- **About one Spanish question in five got an English answer** when the passages were English. Two prompt fixes are built as replays of the baseline's own prompts (`tools/eval/answer_language.py`: `rule` adds "Write the answer in Spanish, even when the passages are in English" to the English instructions; `spanish` puts the whole prompt in Spanish), not yet run: the phone's eval folder lacked the E2B file on 2026-11-04. For whoever owns the answer prompt after R2; rebuild the variants from a fresh baseline if the prompt has changed.
- **The Spanish rewrite is about 0.8 s slower** (median 4.9 → 5.9 s over the 451 medical questions) from its longer prompt (the Spanish instruction and example). English prompts are unchanged. Trim if first words for Spanish matter before R2 reshapes the rewrite.
- **Still open from the baseline:** the four held-out 2 medical misses ("xq salen aftas en la boca", the grandmother who forgets things, "Que contiene el Alka-Seltzer", the parrot plucking its feathers; fix only by a general rule, never tuned on that set); multi-step arithmetic and invented answers on unanswerable Spanish questions; "wherefore" answers right but cites the play's line instead of the dictionary entry.
- **An English inflected form** ("cats") isn't followed to its lemma yet: the entry's first passage is its pronunciation, so the "plural of" line isn't checked (`DictionaryEntry.lemmaOf`).

## Carried forward from EX (Explore, 2026-11-16 to 11-18)

- **Internal candidate 1495 (2026-11-18):** release bundle from main `511dc010` (`~/Desktop/granger-play/granger-1495.aab`, 144 MB, mapping beside it), signed with the upload key; 3,176+ unit tests pass. R8 smoke on a fresh emulator (AVD `granger-release-check`): launch, Skip, Get Wikipedia 100 with its `.gqid`, Explore's landing, a topic page, Settings' adult switch, Kiwix search finding Military Medicine; no crash. Release notes (EN 476, es-419 474): `docs/friend-testing/release-notes-explore-build.md`. Neal uploads to internal; the Pixel 7 updates from 1309 there (the upgrade test).
- **O5 done; internal candidate 1545 (2026-11-19):** O5 (first run with How do you want to start?, the privacy line, Settings → Online with Never go online, updates for kept articles, `Features.ONLINE` on in release) merged to main `f4d1aeac`, not pushed. Release R8 smoke on a fresh emulator; Pixel 7 fresh install (Play 1309 uninstalled with Neal's OK) found 3 bugs, all fixed (search after Local only, Home timeline on a new install, Ready offline strip). Bundle `~/Desktop/granger-play/granger-1545.aab` + mapping; notes `docs/friend-testing/release-notes-online-build.md` (EN 492, es-419 488). Neal uploads to internal. The Pixel 7 has a locally signed build: uninstall before installing from Play. Next: O6 (remote big indexes).
- **OB onboarding refresh done; candidate 1553 replaces 1545 (2026-11-19):** merged main `84373cee`, pushed. Bundle `~/Desktop/granger-play/granger-1553.aab` + mapping; notes updated in `docs/friend-testing/release-notes-online-build.md`. Neal uploads to internal.
- **O6 done (topic records + room line); candidate 1561 replaces 1553 (2026-11-19):** merged + pushed main `58c789c6`; records on release `records-2026-11-19`, live in the catalog. Bundle `~/Desktop/granger-play/granger-1561.aab` + mapping. Neal uploads to internal.
- **O7 done (loose ends, 2026-11-23):** merged to main (fast-forward onto `fbc68437`), not pushed. Offline-greying for Related, "More in" and time-card items; privacy card title by install age; the timeline lens refetches pictures after the privacy line; en/es Wikipedia opens online outside the knowledge languages ("Wikipedia (Spanish)"); the online index set stays off Home's downloads card. Pixel 6 walkthrough (tile + Clear Saved for now) passed. Left: Pixel 7 release walkthrough (Spanish, Field, TalkBack by tree) and Neal's TalkBack-by-ear checklist `docs/friend-testing/talkback-by-ear-o7.md`. Findings in the plan doc.
- **Next big gap (Neal, 2026-11-18):** the app needs a way to work and be demoed **without a large download first**: today a fresh install is an empty Home and Explore until gigabytes arrive.
  **Answered by the online/offline design (Neal approved all six decisions, 2026-11-18):** `docs/superpowers/specs/2026-11-18-online-offline-design.md`, which supersedes readiness-as-the-measure (Outfitting replaces Readiness). Everything works online by default from public sources (no Granger server); offline is what you keep (three states: On this phone, Saved for now, Online); a Local only switch that behaves exactly like no signal. 1495 is on internal and ships as is; next is Plan O0 (spike: Wikimedia HTML in the reader, remote SQLite reads of a `.gqid`, network gate), then O1–O5. Mockups: https://claude.ai/artifact/SXH5nLhtUHj5L8DwzwesWX. Finding 2026-11-18: Kiwix's online library shows non-browsers an access-confirmation page, so other Kiwix packs stay download-only unless Kiwix agrees.
  **O0 done (2026-11-18), O1 done and merged (2026-11-19):** Wikipedia online across the app behind `Features.ONLINE` (debug only until O5): one network gate, Wikimedia client, online articles in the reader, which copy opens, topic pages, Search, the small index set, Availability. Results and what's left: `docs/superpowers/plans/2026-11-19-plan-o1-online-sources.md`. Next: O2 (marks, Keep, Saved for now).
  **O2 done and merged (2026-11-19):** Saved for now, kept articles (DB 17), marks, Keep on articles/rooms/books, Download becomes Keep, Settings → Online's first rows. Results: `docs/superpowers/plans/2026-11-19-plan-o2-marks-keeping.md`. Next: O3 (Local only switch, banner, grey-outs).
  **O3 done and merged (2026-11-19):** Local only (switch, tile, banner, real no-signal), grey-outs and the what-it-would-take sheet, volunteered screens keep to what opens; Home redesigned as your desk (A + B: Continue's lead plate, Ready offline, Timeline, two feeds). Canvas https://claude.ai/artifact/WwYDrBRKUzjb9Q1QQd27bD. Next: O4 (Outfitting + the reading shelf S1).
  **O4 done and merged (2026-11-19):** Outfitting replaces Readiness (Try Local only, your use with ranked suggestions, ready for anything, on this phone, files); the reading shelf (S1). Kept-article updates moved to O5. Next: O5 (first run, Settings → Online, online on in release).

- **The tester build turns Linked Library on in release (Neal, 2026-11-18):** `Features.LINKED_CLASSICS` is `true` in every build, with the topic page and Explore riding on it. Release phones now download each installed pack's `.gqid` (most are 2–17 MB; Spanish all mini's is 287 MB, Top 1M's 142 MB) and the Classics' `.glink` files, on Wi-Fi by default.
- **Topic page timings (Pixel 6, debug 1489, 2026-11-18, fresh from search):** the page fills in parts, header first. Header 67–96 ms (bar 300 ms); time section 0.28–0.45 s; a broad topic's parts 1.2 s, then where it hangs 0.5 s (Jazz); Related 1.9–2.9 s (London 2.9, Napoleon 2.2, Jazz 2.1, Jane Austen 1.9), so the whole page misses LL2's 1.5 s bar by Related alone. Not a blocker for the tester build (nothing waits on it); a speed pass on RelatedFinder stays open (GRA-061, 2026-12-22: the vector search behind it takes about a quarter of the time it did, same hits, on this phone's vector files under ART in an emulator on the Mac, 86 → 20 ms; the 1.5 s bar is still to be measured on the Pixel 6).
- **Fixed in the walkthrough (2026-11-18):** Zaragoza and Photosynthesis, opened from search, went straight to the article: a Best match with no sentence picked carried its section but no quote, which the reader takes as a jump into the article. `BestMatches.Match.quote()` falls back to the passage's first sentence (main `00876d76`); both now open at their topic pages with it under From your search. Read in Spanish (Zaragoza) passed. KB2 Task 5.2 passed (see its plan).
- **Fixed from the walkthrough:** Kiwix's search now finds book packs (main `511dc010`; browsing unchanged).

- **Adult topics and pictures on default screens (Neal, 2026-11-18: deal with it in later work).** Explore shows topics by rule (best known first), and nothing filters a topic by what it is. On the Pixel walkthrough, in the Spanish app, Cinematografía's kinds led with Anime and Hentai, the second with a suggestive picture, on its spread and on its quilt. The same can happen anywhere a plate is picked by rank: today's spread, a subject's opening plates, a room's wall, a family's plates, the quilt, Wander's start, Home's cards. To decide: what counts (the topic, its picture, or both), whether the rule lives in the index (a flag per item at build time, from Wikidata classes or categories) or in the app, whether it hides the plate or only its picture, and whether a setting turns it off. Kids and teens are among the people Explore is drawn for (the round-2 brief), so this comes before a wider release.
  - **Decided (Neal, 2026-11-18), before the next internal build.** The principle: Granger doesn't *volunteer* it, and never hides what someone searches for or opens. **Two tiers:** a topic that is sexual by nature (porn films, porn actors, hentai, sex acts, erotica) is kept off every screen that picks by rank; a fine topic with an explicit sexual or graphic gore picture (anatomy, nude art, lynching, skin disease) keeps its plate and loses the picture (text plate or emblem). **Built in the index:** flags from Wikidata classes and occupations plus a short hand list, in a new `.gqid` table (schema 1 kept); no image classifier, so pictures are judged by their topic's class. **Neal reviews every flagged article in this first pass** before anything is signed. **A Settings switch, on by default.** Flags are per Wikidata item, so Spanish follows. **Rules from the first count (Neal, 2026-11-18):** genre counts only for hard genres (pornographic film, hentai, eroge, porn magazines and sites), not erotic thrillers, sex comedies or erotic romance; a person is flagged only by occupation (pornographic actor or director), never by a genre tag, Playmate/glamour modelling or the nude art genre (artworks still count through nude); sexual-violence and sexual-behaviour *concepts* are kept off, *events* (My Lai, the Delhi case, comfort women as history) stay and only lose a graphic picture. **Review (Neal, 2026-11-18, `X10 granger-ll/af0`):** of the Top lists he kept 156 of 158 topics and 20 of 453 pictures (genitals, breasts, nudity, genital STIs, Electric chair, Concussion, Henoch–Schönlein purpura, My Lai); a topic untick in either language clears the item in both; pictures stay per language as marked. Outside Top, every topic rule stands and only the sexual-anatomy picture classes apply (sex organs, breast, nudity, genital STIs); gore, disease, atrocity and nude-art classes keep their pictures. **Done 2026-11-18:** `tools/adultflags` + `.gqid` flags table (builder 4) on release `sidecars-2026-11-18`, catalog signed; the app's ContentFilter (Settings → Explore switch, on by default) on every volunteered list and picture. Pixel 6 (debug 1489, flagged indexes pushed): Love's topic page drops Masturbation, Sexual intercourse and Adultery with the switch on and shows them off; Organ (biology)'s Penis plate has no picture while Vagina keeps its diagram; search still finds Hentai. Home's feed rows are drawn daily, so the switch shows there on the next draw.
