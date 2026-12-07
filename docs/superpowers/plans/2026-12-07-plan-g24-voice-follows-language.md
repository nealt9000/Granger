# Plan G24: the voice follows the text's language (both phones)

**Goal:** read Spanish text in a Spanish voice. Today the chosen voice reads every text. The Owl and the other Granger voices are English, so a Spanish article comes out in English phonetics. Neal found this on 2026-12-04 while checking G20 ("The owl reads in spanish, though I'm sure it's not fantastic spanish").

**From:**
- Plan I8, G24, logged 2026-12-06.
- Neal OK'd the build 2026-12-07 ("go ahead with G24").
- Not a design round: the only new screen is a row in Settings › Voice.

## Where things stand (code survey 2026-12-07)

**Nothing knows a text's language.**
- `ReadSource` (core/speech `ReadSource.kt`) has a key, a title and utterances, but no language.
- The `ReadSource`s:
  - `ArticleReadSource` (core/screens reader): pack articles and online Wikipedia;
  - `EpubReadSource` (core/screens readaloud);
  - Android `BookReadSource` (app ebook);
  - `StreamingTextReadSource` (Ask replies, plain text);
  - the iPhone's sources in `IosVoice.kt` / `IosPlayer.kt` (shared iosMain).

**Voices.**
- `Voice` (core/speech `Speech.kt`) carries a `language`.
- The Granger voices (Piper/Kokoro, `PiperVoices`, catalog `VoiceEntry.language`) are all English: en-US, en-GB.
- **Android:** `SystemSpeech.Factory.voices()` lists only the phone's offline voices in English (`SystemSpeech.kt:129`). A Spanish phone voice can never be chosen.
- **iPhone:** `VoiceCenter.swift` / `PiperEngine.swift` handle AVSpeechSynthesizer and Piper.
- The chosen voice is in `VoicePrefs` (Android) and `VoiceSettings` (shared); `VoicePlayer` (core/screens readaloud) opens it through a `SpeechFactory`.

**Language sources that already exist.**
- A pack's language: catalog `PackEntry.language`, or the ZIM's `Language` metadata (ISO 639-3, e.g. `spa`). `Languages.normalise` (core catalog) maps both to `es` / `en`.
- An online Wikipedia article: its host (`es.wikipedia.org`). Plan L3's "Leer en español" opens the Spanish article.
- A book: the EPUB's `dc:language`; a Granger catalog book's `language`.
- An Ask reply: the app's language.

## Design

1. **`ReadSource.language: String?`**, the primary subtag (`es`, `en`), with null meaning not known. Each source fills it from what it already has:
   - a pack article from its pack (catalog first, then the ZIM metadata);
   - an online article from its wiki's language;
   - a book from its EPUB or catalog entry;
   - an Ask reply from the app language;
   - plain text from nothing (null).
2. **When the language isn't known**, a shared guess, `TextLanguage.guess` (core/speech), runs over the first utterances (about 60 words). It counts common function words for `es` against `en` and answers only when one side clearly wins; otherwise it returns null. Pure and tested.
3. **`VoiceForText`** (core/speech, pure) picks the voice for a source:
   1. the chosen voice, when its language matches the text's (by primary subtag) or the text's language is null;
   2. else a Granger voice in that language (none yet, but the rule is ready for a Spanish Piper voice);
   3. else the phone's voice for that language: the one picked in Settings › Voice (call 4), otherwise the best offline one (highest quality, then name), and on the iPhone the enhanced or premium voice first;
   4. else the chosen voice, with a one-time note (call 6).
   The choice is made per source, when reading starts or the source changes, never in the middle of a sentence. The chosen voice in Settings stays as it is.
4. **Settings › Voice** gains a row under the voice list: **"Spanish text"**, showing the voice that reads it ("Automatic · ⟨name⟩", or "No Spanish voice on this phone"). Tapping it lists the phone's offline Spanish voices plus Automatic. English text keeps today's choice. The row appears in both app languages.
5. **Android:** `SystemSpeech.Factory.voices()` lists offline voices for the text languages Granger has (`en`, `es`). The main voice list still shows English only (as today); the Spanish ones appear in the Spanish row. **iPhone:** the same, through `AVSpeechSynthesisVoice.speechVoices()`, filtered to `es-*`.
6. **No Spanish voice on the phone:** the first time a Spanish text is read and the phone has no Spanish voice, a short note appears once.
   - Wording: "This phone has no Spanish voice, so ⟨chosen voice⟩ reads it. Add one in the phone's settings."
   - **Android:** a "Get a voice" button that opens the system's install-voice-data screen (`TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA`, falling back to the TTS settings).
   - **iPhone:** iOS has no deep link to voices, so the note names the path instead: Settings › Accessibility › Read & Speak › Voices.
   - It's remembered like the other one-time offers.
7. **The mini player and the notification** say which voice reads when it isn't the chosen one, e.g. "Reading · ⟨section⟩ · Spanish voice". This applies only where the player already shows a subtitle line; no new UI otherwise.
8. **G20's Spanish-start line** ("Granger has no Spanish voice yet, so the phone's own voice reads aloud") becomes true as written. No change.

## Builder's calls (decided; Neal can overrule any)

1. **Per source, not per sentence.** A Spanish quote inside an English article stays in the English voice. Splitting by sentence would need language detection on each sentence, and the voice would keep switching.
2. **Spanish and English only.** The rule is general, but `TextLanguage.guess` and the Settings row cover `es`, the one other language Granger has. Packs in other languages work too when their metadata says the language: the phone's voice for that language is used if there is one, and no note is shown.
3. **Metadata wins over the guess.** The guess runs only when the source doesn't know its language.
4. **The Spanish row defaults to Automatic.** Automatic means the best offline voice, and a voice that needs the network is never picked, keeping Granger offline-first.
5. **Speed:** the reader's speed carries over to the phone's voice through the existing rate mapping.
6. **Highlighting and the saved place** don't change: the player tracks utterances, not voices.
7. **Settings' Voice "test" button** (if one exists) plays the chosen voice, as now.
8. **Tests inject the voice lists.** The Simulator may have no Spanish voices, so the iPhone tests inject a voice list. XCUITests run only on the builder's Simulator (99BD10EF…).

## Tasks

1. [ ] **Shared:**
   - `ReadSource.language` and each shared source filling it;
   - `TextLanguage.guess`;
   - `VoiceForText`;
   - `VoicePlayer` choosing per source;
   - the "Spanish text" preference in `VoiceSettings`;
   - the one-time note's flag;
   - commonTest.
2. [ ] **Android:**
   - `SystemSpeech` lists `es` voices;
   - `BookReadSource.language`;
   - the Settings row and picker;
   - the one-time note with Get a voice;
   - the player's subtitle line;
   - strings in English and Spanish;
   - Robolectric tests.
3. [ ] **iPhone:**
   - the Spanish voices from AVSpeechSynthesisVoice;
   - the iPhone sources' language;
   - the Settings row and picker;
   - the one-time note;
   - the mini player's line;
   - XCUITests.
4. [ ] **Check:**
   - the full JVM and iPhone suites;
   - `make_text_ids.py --check`;
   - a Pixel 6 debug check: a Spanish Wikipedia article and a Clásicos book read in the phone's Spanish voice; an English article in the Owl.
   - Then Neal's check, push, and release the core.
