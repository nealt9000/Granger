package app.granger.core.player

import android.media.AudioManager
import androidx.media3.common.Player
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import app.granger.core.player.voice.SpeechOutput
import app.granger.core.speech.InstalledVoices
import app.granger.core.speech.Pcm
import app.granger.core.speech.ReadAddress
import app.granger.core.speech.ReadChapter
import app.granger.core.speech.ReadSource
import app.granger.core.speech.Speech
import app.granger.core.speech.SpeechFactory
import app.granger.core.speech.TextReadSource
import app.granger.core.speech.Voice
import app.granger.core.speech.VoiceId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The voice as the engine's third mode: the carrier item, focus, transport, the saved place and its restore. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerEngineVoiceTest {
    private val rig = PlayerTestRig()
    private val focus = FakeFocusRequester()

    @After fun tearDown() = rig.close()

    private class FakeSpeech(override val voice: Voice) : Speech {
        val spoken = mutableListOf<String>()
        var closed = 0
        override fun synthesize(text: String, speed: Float): Flow<Pcm> = flow {
            spoken += text
            emit(Pcm(FloatArray(2_205), 22_050))     // 100 ms per sentence
        }
        override fun close() { closed++ }
    }

    /** Each write (a sentence or a pause) waits for one [release], so the voice stays mid-read until the test lets it on. */
    private class FakeOutput : SpeechOutput {
        private val gate = Channel<Unit>(Channel.UNLIMITED)
        val events = mutableListOf<String>()
        var written = 0
        override var volume = 1f
        override var playedMs = 0L                  // heard as soon as written
        override fun open(sampleRate: Int) {}
        override suspend fun write(pcm: Pcm) { gate.receive(); written++; playedMs += pcm.durationMs }
        override fun play() { events += "play" }
        override fun pause() { events += "pause" }
        override fun flush() { events += "flush" }
        override fun close() { events += "close" }
        fun release(n: Int) = repeat(n) { gate.trySend(Unit) }
    }

    private val grangerVoice = Voice(VoiceId.Granger("vits-piper-en_US-ljspeech-medium"), "Granger voice (ljspeech)", "en-US")
    private val output = FakeOutput()
    private val speeches = mutableListOf<FakeSpeech>()
    private val factory = object : SpeechFactory {
        override suspend fun open(voice: Voice): Speech = FakeSpeech(voice).also { speeches += it }
    }
    private val voices = InstalledVoices({ emptyList() }, { listOf(grangerVoice) }, factory, factory)

    private val text = "One two. Three four five. Six.\n\nSeven eight. Nine.\n\nTen."     // six sentences, three paragraphs
    private val sources = mutableMapOf<String, ReadSource>()
    private fun source(key: String = "text:article", title: String = "Rosetta Stone", body: String = text): ReadSource =
        TextReadSource(key, title, body).also { sources[key] = it }

    /** The text with each paragraph a chapter, as a book's contents or an article's sections would make it. */
    private class ChapteredSource(private val text: TextReadSource) : ReadSource by text {
        override suspend fun chapters() = listOf(ReadChapter("First"), ReadChapter("Second"), ReadChapter("Third"))
        override suspend fun chapterStart(index: Int): ReadAddress? = if (index in 0..2) ReadAddress.Text(key, index, 0) else null
        override suspend fun chapterAt(at: ReadAddress): Int? = (at as? ReadAddress.Text)?.block
    }

    private fun chaptered(): ReadSource = ChapteredSource(TextReadSource("text:chaptered", "Chaptered", text)).also { sources[it.key] = it }

    private fun engine(): PlayerEngine = rig.engine(focus = focus, speechOutput = output, voices = voices, readSources = { key, _ -> sources[key] })

    private fun PlayerEngine.untilReady() { run(player).untilState(Player.STATE_READY) }

    /** Lets [writes] sentences-or-pauses through and runs the looper. */
    private fun speak(writes: Int) { output.release(writes); rig.idle() }

    @Test fun readAloudPausesMusicAndRequestsFocusAsSpeech() {
        val e = engine()
        val ids = rig.songs()
        e.playTracks(ids, 0, shuffle = false, source = PlaySource("songs", "Songs"))
        rig.idle(); e.untilReady()
        assertThat(e.ui.value.now).isInstanceOf(NowPlaying.Music::class.java)

        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(4)
        val now = e.ui.value.now
        assertThat(now).isInstanceOf(NowPlaying.Voice::class.java)
        now as NowPlaying.Voice
        assertThat(now.title).isEqualTo("Rosetta Stone")
        assertThat(now.voiceId).isEqualTo(grangerVoice.id)
        assertThat(now.ended).isFalse()
        assertThat(e.ui.value.playing).isTrue()
        assertThat(focus.held).isTrue()
        assertThat(focus.speech).isTrue()
        assertThat(e.player.currentMediaItem?.mediaMetadata?.title).isEqualTo("Reading · Rosetta Stone")
        assertThat(e.player.currentMediaItem?.mediaId).isEqualTo("voice:text:article")
        assertThat(e.queue.value).isEmpty()
        // The music queue was saved before the switch.
        assertThat(runBlocking { rig.playback.musicState() }).isNotNull()
        // The speech engine opened and is speaking in order.
        assertThat(speeches).hasSize(1)
        assertThat(speeches[0].spoken.take(2)).containsExactly("One two.", "Three four five.").inOrder()
        assertThat(output.events).contains("play")
        assertThat(e.chapterSteps).isTrue()
        assertThat(e.address()).startsWith("text:text:article#")
        assertThat(e.voiceProgress.value?.utterance?.text).isAnyOf("Three four five.", "Six.")
    }

    /** Plan G24: a Spanish text goes to the phone's Spanish voice, and the notification and the player say so. */
    @Test fun aSpanishTextIsReadByTheSpanishVoiceAndTheNotificationSaysSo() {
        val spanish = Voice(VoiceId.System("tts", "es-us-x-sfb-local"), "System voice sfb (es-US)", "es-US")
        val withSpanish = InstalledVoices({ emptyList() }, { listOf(grangerVoice, spanish) }, factory, factory)
        val e = rig.engine(focus = focus, speechOutput = output, voices = withSpanish, readSources = { key, _ -> sources[key] },
            voiceWord = { if (it == "es") "Spanish voice" else null })
        e.readAloud(source("text:es", "Sol", "El sol es una estrella. La luz del sol llega a la Tierra en ocho minutos."), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val now = e.ui.value.now as NowPlaying.Voice
        assertThat(now.voiceId).isEqualTo(spanish.id)
        assertThat(now.readsIn).isEqualTo("es")
        assertThat(speeches.last().voice).isEqualTo(spanish)
        assertThat(e.player.currentMediaItem?.mediaMetadata?.artist?.toString()).isEqualTo("Spanish voice")
        // An English text after it: the chosen voice again, nothing said.
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val english = e.ui.value.now as NowPlaying.Voice
        assertThat(english.voiceId).isEqualTo(grangerVoice.id)
        assertThat(english.readsIn).isNull()
        assertThat(e.player.currentMediaItem?.mediaMetadata?.artist).isNull()
    }

    /**
     * Plan GB walkthrough: Listen tapped twice while the voice was still loading. Each play queued its own opening of the
     * speech engine; the second reopened the voice paused under a carrier already playing, so nothing was heard until
     * play was pressed in the big player.
     */
    @Test fun twoListensBeforeTheVoiceOpensStillSpeak() {
        val e = engine()
        e.readAloud(source(), null, null)
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(4)
        assertThat(e.ui.value.playing).isTrue()
        assertThat(speeches.flatMap { it.spoken }).contains("One two.")
        assertThat(e.voiceProgress.value?.utterance?.text).isAnyOf("Three four five.", "Six.")
    }

    @Test fun endOfChapterStopsTheVoiceAtTheChaptersEndNotAtTheEstimate() {
        val e = engine()
        e.readAloud(chaptered(), null, null)
        rig.idle(); e.untilReady(); speak(2)            // "One two." heard; "Three four five." is being written
        e.startSleepTimer(SleepSetting.EndOfChapter)
        rig.idle()
        // The countdown is an estimate (two sentences left × a sentence's time): shown, but it isn't what stops the voice.
        assertThat(e.ui.value.sleepRemainingMs).isNotNull()
        speak(4)                                        // "Three four five.", "Six." and their pauses play out
        assertThat(e.ui.value.playing).isFalse()
        assertThat(output.written).isEqualTo(6)         // nothing of the next chapter was heard
        assertThat(speeches[0].spoken.take(3)).containsExactly("One two.", "Three four five.", "Six.").inOrder()
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("Seven eight.")
        assertThat(e.ui.value.sleepRemainingMs).isNull()
        // The place saved is the next chapter's start, and play goes on from it.
        val state = runBlocking { rig.playback.voiceState("text:chaptered") }!!
        assertThat(ReadAddress.decode(state.address)).isEqualTo(ReadAddress.Text("text:chaptered", 1, 0))
        e.playPause()
        rig.idle(); speak(2)
        assertThat(e.ui.value.playing).isTrue()
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("Nine.")
    }

    @Test fun aPickedChapterMovesEndOfChapterAndTheTextsEndIsTheLastOnesEnd() {
        val e = engine()
        e.readAloud(chaptered(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        assertThat(runBlocking { e.voiceChapters() }).isEqualTo(VoiceChapters(listOf(ReadChapter("First"), ReadChapter("Second"), ReadChapter("Third")), 0))
        e.startSleepTimer(SleepSetting.EndOfChapter)
        e.jumpToChapter(2)                              // → "Ten.", the last chapter: End of chapter now waits for it
        rig.idle()
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("Ten.")
        assertThat(runBlocking { e.voiceChapters() }?.current).isEqualTo(2)
        assertThat(e.ui.value.sleepRemainingMs).isNotNull()
        speak(2)
        assertThat(e.ui.value.playing).isFalse()
        assertThat((e.ui.value.now as NowPlaying.Voice).ended).isTrue()
        assertThat(e.ui.value.sleepRemainingMs).isNull()
    }

    @Test fun endOfChapterOnTextWithoutChaptersWaitsForTheEnd() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        assertThat(runBlocking { e.voiceChapters() }?.chapters).isEmpty()
        e.startSleepTimer(SleepSetting.EndOfChapter)
        rig.idle()
        speak(4)
        assertThat(e.ui.value.playing).isTrue()         // a paragraph's end is no chapter's
        speak(8)
        assertThat((e.ui.value.now as NowPlaying.Voice).ended).isTrue()
        assertThat(e.ui.value.sleepRemainingMs).isNull()
    }

    @Test fun theVoiceEndsPausedAndPlayReadsItAgainThenPausePauses() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(12)
        assertThat(speeches[0].spoken).hasSize(6)
        assertThat((e.ui.value.now as NowPlaying.Voice).ended).isTrue()
        assertThat(e.ui.value.playing).isFalse()

        e.playPause()                                   // play after the end: from the start again
        rig.idle(); e.untilReady(); speak(2)
        assertThat(speeches).hasSize(1)                 // the same engine, not a second one
        assertThat(speeches[0].spoken[6]).isEqualTo("One two.")        // synthesis runs a few sentences ahead of the output
        assertThat(speeches[0].spoken.size).isIn(7..10)
        assertThat(e.ui.value.playing).isTrue()

        e.playPause()                                   // pause
        rig.idle()
        assertThat(e.ui.value.playing).isFalse()
        assertThat(output.events.takeLast(2)).containsExactly("pause", "flush").inOrder()
    }

    @Test fun nextAndPreviousStepParagraphsAndSkipsStepSentences() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        e.next()                                        // → "Seven eight."
        rig.idle(); speak(0)
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("Seven eight.")
        e.skipForward()                                 // → "Nine."
        rig.idle()
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("Nine.")
        e.skipBack()                                    // → "Seven eight."
        rig.idle()
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("Seven eight.")
        e.previous()                                    // at the paragraph's first sentence → the previous paragraph
        rig.idle()
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("One two.")
    }

    @Test fun startingMusicStopsTheVoiceAndSavesItsPlace() {
        val e = engine()
        e.readAloud(source(), ReadAddress.Text("text:article", 1, 0), null)
        rig.idle(); e.untilReady(); speak(2)
        e.playTracks(rig.songs(), 0, shuffle = false, source = PlaySource("songs", "Songs"))
        rig.idle(); e.untilReady()
        assertThat(e.ui.value.now).isInstanceOf(NowPlaying.Music::class.java)
        val state = runBlocking { rig.playback.voiceState("text:article") }
        assertThat(state).isNotNull()
        assertThat(state!!.title).isEqualTo("Rosetta Stone")
        assertThat(ReadAddress.decode(state.address)).isEqualTo(ReadAddress.Text("text:article", 1, 1))   // "Nine." was being written
        assertThat(state.voiceId).isEqualTo(grangerVoice.id.encode())
        assertThat(rig.prefs.getString(PlayerSettingsKeys.LAST_MODE, null)).isEqualTo("music")
        assertThat(runBlocking { rig.playback.recentPlay("voice:text:article") }?.title).isEqualTo("Rosetta Stone")
    }

    @Test fun aSourceNotRememberedLeavesNoPlaceNoPlayAndNoRestore() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val reply = TextReadSource("text:answer:7", "Why tides?", text, remembered = false).also { sources[it.key] = it }
        e.readAloud(reply, null, null)
        rig.idle(); e.untilReady(); speak(2)
        assertThat(e.ui.value.now).isInstanceOf(NowPlaying.Voice::class.java)   // it still reads
        e.playTracks(rig.songs(), 0, shuffle = false, source = PlaySource("songs", "Songs"))
        rig.idle(); e.untilReady()
        assertThat(runBlocking { rig.playback.voiceState("text:answer:7") }).isNull()
        assertThat(runBlocking { rig.playback.recentPlay("voice:text:answer:7") }).isNull()
        // The article stays the voice a restart comes back to.
        assertThat(rig.prefs.getString(PlayerSettingsKeys.LAST_VOICE, null)).isEqualTo("text:article")
    }

    @Test fun restoreLoadsTheVoicePausedAtItsSentenceWithoutOpeningTheEngine() {
        val first = engine()
        first.readAloud(source(), null, null)
        rig.idle(); first.untilReady(); speak(4)      // "Six." is being written
        first.release(save = true)
        assertThat(rig.prefs.getString(PlayerSettingsKeys.LAST_MODE, null)).isEqualTo("voice")
        val saved = runBlocking { rig.playback.voiceState("text:article") }!!
        assertThat(ReadAddress.decode(saved.address)).isEqualTo(ReadAddress.Text("text:article", 0, 2))
        val speechesBefore = speeches.size

        val second = engine()
        second.restore()
        rig.idle()
        val now = second.ui.value.now
        assertThat(now).isInstanceOf(NowPlaying.Voice::class.java)
        assertThat((now as NowPlaying.Voice).title).isEqualTo("Rosetta Stone")
        assertThat(second.ui.value.playing).isFalse()
        assertThat(speeches.size).isEqualTo(speechesBefore)          // no engine opened for a paused restore
        assertThat(second.address()).isEqualTo(saved.address)

        second.playPause()
        rig.idle(); speak(2)                            // the carrier may still be buffering; the voice speaks regardless
        assertThat(speeches.size).isEqualTo(speechesBefore + 1)
        assertThat(speeches.last().spoken.first()).isEqualTo("Six.")
        assertThat(second.ui.value.playing).isTrue()
    }

    @Test fun aRestoreReadsWithTheChosenVoiceNotTheOneTheTextWasLastReadWith() {
        // The walkthrough's switch: a text read in one voice, then the professor chosen (in Reader, on another text),
        // and the first text's restore went back to the voice it was saved with.
        val professor = Voice(VoiceId.Granger("vits-piper-en_GB-granger_professor-medium"), "Granger voice (professor)", "en-GB")
        val two = InstalledVoices({ emptyList() }, { listOf(grangerVoice, professor) }, factory, factory)
        var chosen: VoiceId? = null
        val first = rig.engine(focus = focus, speechOutput = output, voices = two, readSources = { key, _ -> sources[key] }, preferredVoice = { chosen })
        first.readAloud(source(), null, null)
        rig.idle(); first.untilReady(); speak(2)
        first.release(save = true)
        assertThat(runBlocking { rig.playback.voiceState("text:article") }!!.voiceId).isEqualTo(grangerVoice.id.encode())

        chosen = professor.id
        val second = rig.engine(focus = focus, speechOutput = output, voices = two, readSources = { key, _ -> sources[key] }, preferredVoice = { chosen })
        second.restore()
        rig.idle()
        assertThat((second.ui.value.now as NowPlaying.Voice).voiceId).isEqualTo(professor.id)
    }

    @Test fun aChosenVoiceThatIsGoneFallsBackToTheSavedOneWithoutForgettingTheChoice() {
        val professor = Voice(VoiceId.Granger("vits-piper-en_GB-granger_professor-medium"), "Granger voice (professor)", "en-GB")
        val two = InstalledVoices({ emptyList() }, { listOf(grangerVoice, professor) }, factory, factory)
        var chosen: VoiceId? = professor.id
        val first = rig.engine(focus = focus, speechOutput = output, voices = two, readSources = { key, _ -> sources[key] }, preferredVoice = { chosen })
        first.readAloud(source(), null, null)
        rig.idle(); first.untilReady(); speak(2)
        first.release(save = true)

        val removed = VoiceId.Granger("vits-piper-en_GB-removed-medium")
        chosen = removed
        val second = rig.engine(focus = focus, speechOutput = output, voices = two, readSources = { key, _ -> sources[key] }, preferredVoice = { chosen })
        second.restore()
        rig.idle()
        assertThat((second.ui.value.now as NowPlaying.Voice).voiceId).isEqualTo(professor.id)
        assertThat(chosen).isEqualTo(removed)
    }

    @Test fun restoreWithAMissingSourceClearsTheStateOnce() {
        val first = engine()
        first.readAloud(source(), null, null)
        rig.idle(); first.untilReady(); speak(2)
        first.release(save = true)
        sources.clear()

        val second = engine()
        second.restore()
        rig.idle()
        assertThat(second.ui.value).isEqualTo(PlayerUi.IDLE)
        assertThat(runBlocking { rig.playback.voiceState("text:article") }).isNull()
        assertThat(rig.prefs.getString(PlayerSettingsKeys.LAST_VOICE, null)).isNull()
    }

    @Test fun transientFocusLossPausesTheVoiceAndGainResumesIt() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        focus.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        rig.idle()
        assertThat(e.player.playWhenReady).isFalse()
        assertThat(e.ui.value.playing).isFalse()
        focus.change(AudioManager.AUDIOFOCUS_GAIN)
        rig.idle()
        assertThat(e.player.playWhenReady).isTrue()
        assertThat(e.ui.value.playing).isTrue()
    }

    @Test fun stopVoiceEmptiesThePlayerAndSaves() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        e.stopVoice()
        rig.idle()
        assertThat(e.ui.value).isEqualTo(PlayerUi.IDLE)
        assertThat(e.player.mediaItemCount).isEqualTo(0)
        assertThat(runBlocking { rig.playback.voiceState("text:article") }).isNotNull()
        assertThat(e.voiceProgress.value).isNull()
    }

    @Test fun setSpeedIsClampedAndSaved() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        e.setSpeed(5f)
        rig.idle()
        assertThat((e.ui.value.now as NowPlaying.Voice).speed).isEqualTo(2f)
        assertThat(runBlocking { rig.playback.voiceState("text:article") }?.speed).isEqualTo(2f)
    }

    @Test fun noVoiceInstalledMeansNothingHappens() {
        val none = InstalledVoices({ emptyList() }, { emptyList() }, factory, factory)
        val e = rig.engine(focus = focus, speechOutput = output, voices = none, readSources = { key, _ -> sources[key] })
        e.readAloud(source(), null, null)
        rig.idle()
        assertThat(e.ui.value).isEqualTo(PlayerUi.IDLE)
        assertThat(speeches).isEmpty()
    }

    @Test fun setVoiceReopensTheNewEngineAtTheCurrentSentence() {
        val other = Voice(VoiceId.Granger("vits-piper-en_US-norman-medium"), "Granger voice (norman)", "en-US")
        val two = InstalledVoices({ emptyList() }, { listOf(grangerVoice, other) }, factory, factory)
        val e = rig.engine(focus = focus, speechOutput = output, voices = two, readSources = { key, _ -> sources[key] })
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val before = e.voiceProgress.value!!.utterance.text
        e.setVoice(other.id)
        rig.idle(); e.untilReady(); speak(2)
        assertThat(speeches).hasSize(2)
        assertThat(speeches[1].voice.id).isEqualTo(other.id)
        assertThat(speeches[1].spoken.first()).isEqualTo(before)
        assertThat(speeches[0].closed).isEqualTo(1)
        assertThat((e.ui.value.now as NowPlaying.Voice).voiceId).isEqualTo(other.id)
        assertThat(e.ui.value.playing).isTrue()
        e.setVoice(VoiceId.Granger("not-installed"))
        rig.idle()
        assertThat((e.ui.value.now as NowPlaying.Voice).voiceId).isEqualTo(other.id)
    }

    // ---- music under the voice (Plan V2) ----

    private fun mixEngine(): PlayerEngine =
        rig.engine(focus = focus, speechOutput = output, voices = voices, readSources = { key, _ -> sources[key] }, musicUnder = true)

    private fun musicUnder(e: PlayerEngine): NowPlaying.Music = (e.ui.value.now as NowPlaying.Voice).music!!

    /** Music playing, then the voice over it, two sentences in. */
    private fun PlayerEngine.readOverMusic(ids: List<String>) {
        playTracks(ids, 0, shuffle = false, source = PlaySource("songs", "Songs"))
        rig.idle(); untilReady()
        readAloud(source(), null, null)
        rig.idle(); untilReady(); speak(2)
    }

    @Test fun startingTheVoiceOverMusicKeepsTheMusicAtTheMixLevel() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        val now = e.ui.value.now as NowPlaying.Voice
        assertThat(now.music?.track?.id).isEqualTo(ids[0])
        assertThat(now.musicPlaying).isTrue()
        assertThat(now.musicDurationMs).isEqualTo(60_000L)              // the Music tab's bar
        assertThat(e.ui.value.playing).isTrue()
        val under = e.musicUnderPlayer!!
        assertThat(under.playWhenReady).isTrue()
        assertThat(under.volume).isWithin(0.001f).of(0.3f)
        assertThat(under.mediaItemCount).isEqualTo(5)
        assertThat(e.player.currentMediaItem?.mediaId).isEqualTo("voice:text:article")   // the carrier still drives the voice
        assertThat(e.queue.value.map { it.id }).isEqualTo(ids)
        assertThat(speeches[0].spoken.first()).isEqualTo("One two.")
        assertThat(focus.held).isTrue()
        assertThat(runBlocking { rig.playback.musicState() }).isNotNull()
    }

    @Test fun startingMusicWhileReadingPutsItUnderTheVoice() {
        val e = mixEngine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val ids = rig.songs()
        e.playTracks(ids, 1, shuffle = false, source = PlaySource("songs", "Songs"))
        rig.idle()
        val now = e.ui.value.now
        assertThat(now).isInstanceOf(NowPlaying.Voice::class.java)
        assertThat((now as NowPlaying.Voice).music?.track?.id).isEqualTo(ids[1])
        assertThat(e.ui.value.playing).isTrue()
        assertThat(e.musicUnderPlayer!!.playWhenReady).isTrue()
        assertThat(e.musicUnderPlayer!!.volume).isWithin(0.001f).of(0.3f)
    }

    /** GRA-140: the inactive Music tab's play, while the voice reads. */
    @Test fun startingTheSavedMusicUnderTheVoiceMovesItsRecentRowUp() {
        val e = mixEngine()
        val ids = rig.songs()
        e.playTracks(ids, 1, shuffle = false, source = PlaySource("album:artist|album", "Album"))
        rig.idle(); e.untilReady()
        e.playAudiobook(rig.fakeBook("between", 60_000).id)   // a book in between: the music is only saved
        rig.idle(); e.untilReady()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        runBlocking { rig.playback.deleteRecentPlays() }

        e.activate(PlayerMode.MUSIC)
        rig.idle()
        assertThat(musicUnder(e).track.id).isEqualTo(ids[1])
        assertThat(runBlocking { rig.playback.recentPlay("album:artist|album") }?.title).isEqualTo("Album")
    }

    /** GRA-140: the audiobook tab's speed while the voice reads is the saved book's, not the voice's. */
    @Test fun theBooksSpeedLeavesTheVoicesAlone() {
        val e = engine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val before = (e.ui.value.now as NowPlaying.Voice).speed
        e.setBookSpeed(1.7f)
        rig.idle()
        assertThat((e.ui.value.now as NowPlaying.Voice).speed).isEqualTo(before)
        assertThat(e.ui.value.playing).isTrue()
    }

    @Test fun transportDrivesTheVoiceAndTheMusicRowDrivesTheMusic() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        val under = e.musicUnderPlayer!!
        e.playPause()                                   // pauses the voice, not the music
        rig.idle()
        assertThat(e.ui.value.playing).isFalse()
        assertThat(under.playWhenReady).isTrue()
        e.playPauseMusic()                              // pauses the music, not the voice
        rig.idle()
        assertThat(under.playWhenReady).isFalse()
        assertThat((e.ui.value.now as NowPlaying.Voice).musicPlaying).isFalse()
        e.playPause()                                   // the voice plays again; music the user paused stays paused
        rig.idle(); speak(1)
        assertThat(e.ui.value.playing).isTrue()
        assertThat(under.playWhenReady).isFalse()
        e.playPauseMusic(); rig.idle()
        assertThat(under.playWhenReady).isTrue()
        e.nextMusic(); rig.idle()
        assertThat(under.currentMediaItemIndex).isEqualTo(1)
        assertThat((e.ui.value.now as NowPlaying.Voice).music?.track?.id).isEqualTo(ids[1])
        e.next()                                        // the transport's next is the voice's paragraph
        rig.idle(); speak(0)
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo("Seven eight.")
        assertThat(under.currentMediaItemIndex).isEqualTo(1)
    }

    @Test fun musicUnderAPausedVoiceKeepsItsBarMoving() {
        val e = mixEngine()
        e.readOverMusic(rig.songs())
        e.playPause()                                   // the voice pauses; the music plays on under it
        rig.idle()
        val before = (e.ui.value.now as NowPlaying.Voice).musicPositionMs
        run(e.musicUnderPlayer!!).untilPosition(0, before + 3_000)
        rig.idle()
        val now = e.ui.value.now as NowPlaying.Voice
        assertThat(now.musicPlaying).isTrue()
        assertThat(now.musicPositionMs).isGreaterThan(before)   // ticks, not only on the next play or pause
    }

    @Test fun theMusicTabsSeekMovesTheMusicUnderTheVoiceNotTheVoice() {
        val e = mixEngine()
        e.readOverMusic(rig.songs())
        e.playPause()
        rig.idle()
        val sentence = e.voiceProgress.value?.utterance?.text
        e.seekMusic(30_000L)
        rig.idle()
        assertThat(e.musicUnderPlayer!!.currentPosition).isAtLeast(30_000L)
        assertThat((e.ui.value.now as NowPlaying.Voice).musicPositionMs).isAtLeast(30_000L)
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo(sentence)
    }

    @Test fun previousMusicRestartsTheSongThenStepsBackAndLeavesTheVoice() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        e.playPause()                                   // the voice waits, so its sentence can be compared
        e.nextMusic(); rig.idle()
        val under = e.musicUnderPlayer!!
        val sentence = e.voiceProgress.value?.utterance?.text
        e.seekMusic(30_000L); rig.idle()
        e.previousMusic(); rig.idle()                   // well into the song: back to its start
        assertThat(under.currentMediaItemIndex).isEqualTo(1)
        assertThat(under.currentPosition).isLessThan(3_000L)
        e.previousMusic(); rig.idle()                   // at its start: the song before
        assertThat(under.currentMediaItemIndex).isEqualTo(0)
        assertThat(musicUnder(e).track.id).isEqualTo(ids[0])
        assertThat(e.voiceProgress.value?.utterance?.text).isEqualTo(sentence)
    }

    @Test fun shuffleAndRepeatWorkOnTheMusicUnderTheVoice() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        val under = e.musicUnderPlayer!!
        e.setShuffle(true); rig.idle()
        assertThat(musicUnder(e).shuffle).isTrue()
        assertThat(under.shuffleModeEnabled).isTrue()
        val order = e.queue.value.map { it.id }
        assertThat(order).isNotEqualTo(ids)
        assertThat(order.first()).isEqualTo(ids[0])     // the song that's on stays on
        assertThat(ids[under.nextMediaItemIndex]).isEqualTo(order[1])       // the player goes on in the shown order
        e.setShuffle(false); rig.idle()
        assertThat(e.queue.value.map { it.id }).isEqualTo(ids)

        e.cycleRepeat(); rig.idle()
        assertThat(musicUnder(e).repeat).isEqualTo(1)
        assertThat(under.repeatMode).isEqualTo(Player.REPEAT_MODE_ALL)
        e.cycleRepeat(); rig.idle()
        assertThat(musicUnder(e).repeat).isEqualTo(2)
        assertThat(under.repeatMode).isEqualTo(Player.REPEAT_MODE_ONE)
        assertThat(e.player.repeatMode).isEqualTo(Player.REPEAT_MODE_OFF)   // the voice's own player is left alone
        assertThat(runBlocking { rig.playback.musicState() }!!.repeatMode).isEqualTo(2)
    }

    @Test fun theQueueSheetEditsTheMusicUnderTheVoice() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        val under = e.musicUnderPlayer!!
        fun items() = (0 until under.mediaItemCount).map { under.getMediaItemAt(it).mediaId }

        e.moveInQueue(4, 1); rig.idle()
        val moved = listOf(ids[0], ids[4], ids[1], ids[2], ids[3])
        assertThat(e.queue.value.map { it.id }).isEqualTo(moved)
        assertThat(items()).isEqualTo(moved)

        e.removeFromQueue(0); rig.idle()                // the song that's on: the next one takes over
        assertThat(items()).isEqualTo(moved.drop(1))
        assertThat(musicUnder(e).track.id).isEqualTo(ids[4])
        assertThat(musicUnder(e).index).isEqualTo(0)

        e.playPauseMusic(); rig.idle()                  // paused: a tap on a row plays it
        e.playQueueItem(2); rig.idle()
        assertThat(musicUnder(e).track.id).isEqualTo(ids[2])
        assertThat(under.playWhenReady).isTrue()

        e.playNext(listOf(ids[0])); rig.idle()
        assertThat(items()).isEqualTo(listOf(ids[4], ids[1], ids[2], ids[0], ids[3]))
        e.addToQueue(listOf(ids[1])); rig.idle()
        assertThat(items().last()).isEqualTo(ids[1])
        assertThat(e.queue.value.map { it.id }).isEqualTo(items())

        assertThat(e.player.mediaItemCount).isEqualTo(1)                    // still only the voice's carrier
        assertThat(e.ui.value.now).isInstanceOf(NowPlaying.Voice::class.java)
        val saved = runBlocking { rig.playback.musicState() }!!
        assertThat(saved.queue.split("\n")).isEqualTo(items())
        assertThat(saved.index).isEqualTo(2)
    }

    @Test fun removingALaterRowOfAShuffledQueueKeepsTheSongUnderTheVoice() {
        val e = mixEngine()
        e.readOverMusic(rig.songs())
        e.setShuffle(true); rig.idle()
        e.nextMusic(); rig.idle()
        val playing = musicUnder(e).track.id
        e.removeFromQueue(0); rig.idle()
        assertThat(musicUnder(e).track.id).isEqualTo(playing)
        assertThat(musicUnder(e).index).isEqualTo(0)
        assertThat(e.musicUnderPlayer!!.currentMediaItem?.mediaId).isEqualTo(playing)
    }

    @Test fun theMusicUnderTheVoiceSavesItsPlaceEveryFifteenSeconds() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        e.playPause()                                   // even with the voice paused
        rig.idle()
        run(e.musicUnderPlayer!!).untilPosition(0, 20_000)
        rig.idle()
        val first = runBlocking { rig.playback.musicState() }!!
        assertThat(first.positionMs).isAtLeast(4_000L)
        run(e.musicUnderPlayer!!).untilPosition(0, 40_000)
        rig.idle()
        assertThat(runBlocking { rig.playback.musicState() }!!.positionMs).isAtLeast(20_000L)
        e.release(save = false)                         // killed: nothing more is written

        val second = mixEngine()
        second.activate(PlayerMode.MUSIC)
        rig.idle()
        assertThat((second.ui.value.now as NowPlaying.Music).track.id).isEqualTo(ids[0])
        assertThat(second.player.currentPosition).isAtLeast(20_000L)
    }

    @Test fun theMusicUnderTheVoiceSavesOnPauseSeekTrackAndStart() {
        val e = mixEngine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val ids = rig.songs()
        fun saved() = runBlocking { rig.playback.musicState() }!!
        e.playTracks(ids, 1, shuffle = false, source = PlaySource("songs", "Songs"))
        rig.idle()
        assertThat(saved().index).isEqualTo(1)          // the new queue, at once
        e.playPauseMusic(); rig.idle()
        assertThat(saved().positionMs).isEqualTo(e.musicUnderPlayer!!.currentPosition)
        e.seekMusic(30_000L); rig.idle()
        assertThat(saved().positionMs).isEqualTo(30_000L)
        e.nextMusic(); rig.idle()
        assertThat(saved().index).isEqualTo(2)
        assertThat(runBlocking { rig.playback.voiceState("text:article") }).isNotNull()
    }

    @Test fun clearingTheAppSavesTheMusicUnderTheVoice() {
        val e = mixEngine()
        e.readOverMusic(rig.songs())
        run(e.musicUnderPlayer!!).untilPosition(0, 9_000)
        e.saveNow()
        assertThat(runBlocking { rig.playback.musicState() }!!.positionMs).isAtLeast(8_500L)   // no tick is due before 15 s
    }

    @Test fun startingMusicWhileTheVoiceIsPausedPlaysItOnItsOwn() {
        val e = mixEngine()
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        e.playPause()
        rig.idle()
        val ids = rig.songs()
        e.playTracks(ids, 1, shuffle = false, source = PlaySource("songs", "Songs"))
        rig.idle()
        val now = e.ui.value.now
        assertThat(now).isInstanceOf(NowPlaying.Music::class.java)
        assertThat((now as NowPlaying.Music).track.id).isEqualTo(ids[1])
        assertThat(e.musicUnderPlayer).isNull()
        assertThat(e.player.volume).isWithin(0.001f).of(1f)
        assertThat(e.ui.value.playing).isTrue()
        assertThat(runBlocking { rig.playback.voiceState("text:article") }).isNotNull()   // the book keeps its place
    }

    @Test fun theVoiceEndingHandsTheModeBackToMusicAtFullVolume() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        assertThat(focus.speech).isTrue()               // music under the voice: the voice is what's heard
        speak(10)                                       // the rest of the six sentences and their pauses: the source ends
        rig.idle()
        val now = e.ui.value.now
        assertThat(now).isInstanceOf(NowPlaying.Music::class.java)
        assertThat((now as NowPlaying.Music).track.id).isEqualTo(ids[0])
        assertThat(e.musicUnderPlayer).isNull()
        assertThat(focus.speech).isFalse()              // focus asked for again, as music
        assertThat(e.player.volume).isWithin(0.001f).of(1f)
        assertThat(e.player.playWhenReady).isTrue()
        assertThat(e.player.currentMediaItem?.mediaId).isEqualTo(ids[0])
        assertThat(runBlocking { rig.playback.voiceState("text:article") }).isNotNull()
        assertThat(rig.prefs.getString(PlayerSettingsKeys.LAST_MODE, null)).isEqualTo("music")
    }

    @Test fun stopVoiceWithMusicUnderneathBecomesMusic() {
        val e = mixEngine()
        val ids = rig.songs()
        e.readOverMusic(ids)
        e.nextMusic(); rig.idle()
        e.stopVoice()
        rig.idle()
        val now = e.ui.value.now
        assertThat(now).isInstanceOf(NowPlaying.Music::class.java)
        assertThat((now as NowPlaying.Music).track.id).isEqualTo(ids[1])       // where the music under the voice was
        assertThat(e.musicUnderPlayer).isNull()
        assertThat(e.player.playWhenReady).isTrue()
        assertThat(e.voiceProgress.value).isNull()
        val state = runBlocking { rig.playback.voiceState("text:article") }
        assertThat(state).isNotNull()
    }

    @Test fun anAudiobookStopsTheVoiceAndTheMusicUnderIt() {
        val e = mixEngine()
        val book = rig.fakeBook("b", 5_000)
        val ids = rig.songs()
        e.readOverMusic(ids)
        e.nextMusic(); rig.idle()
        e.playAudiobook(book.id)
        rig.idle()
        assertThat(e.ui.value.now).isInstanceOf(NowPlaying.Book::class.java)
        assertThat(e.musicUnderPlayer).isNull()
        assertThat(runBlocking { rig.playback.voiceState("text:article") }).isNotNull()
        val music = runBlocking { rig.playback.musicState() }!!
        assertThat(music.index).isEqualTo(1)                                   // saved from under the voice
    }

    @Test fun theLastMediaModeOutlastsTheVoice() {
        val e = engine()
        e.saved                                         // read lazily: the first read starts it
        val book = rig.fakeBook("b", 5_000)
        e.playAudiobook(book.id)
        rig.idle()
        assertThat(e.saved.value.lastMedia).isEqualTo(PlayerMode.AUDIOBOOK)

        // The voice is now the last mode, but the media tab still names the audiobook (Plan U2).
        e.readAloud(source(), null, null)
        rig.idle(); e.untilReady(); speak(2)
        val saved = e.saved.value
        assertThat(saved.lastWasVoice).isTrue()
        assertThat(saved.lastMode).isNull()
        assertThat(saved.lastMedia).isEqualTo(PlayerMode.AUDIOBOOK)
    }

    @Test fun aCallPausesBothAndItsEndResumesBoth() {
        val e = mixEngine()
        e.readOverMusic(rig.songs())
        focus.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        rig.idle()
        assertThat(e.player.playWhenReady).isFalse()
        assertThat(e.musicUnderPlayer!!.playWhenReady).isFalse()
        focus.change(AudioManager.AUDIOFOCUS_GAIN)
        rig.idle()
        assertThat(e.player.playWhenReady).isTrue()
        assertThat(e.musicUnderPlayer!!.playWhenReady).isTrue()
        // Music the user had paused stays paused through a call.
        e.playPauseMusic(); rig.idle()
        focus.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT); rig.idle()
        focus.change(AudioManager.AUDIOFOCUS_GAIN); rig.idle()
        assertThat(e.player.playWhenReady).isTrue()
        assertThat(e.musicUnderPlayer!!.playWhenReady).isFalse()
    }

    @Test fun mixLevelIsRememberedAndDucksWithTheVoice() {
        val e = mixEngine()
        e.readOverMusic(rig.songs())
        e.setMixLevel(0.6f)
        rig.idle()
        assertThat(e.musicUnderPlayer!!.volume).isWithin(0.001f).of(0.6f)
        assertThat(rig.prefs.getFloat(PlayerSettingsKeys.MIX_LEVEL, 0f)).isWithin(0.001f).of(0.6f)
        assertThat(e.player.volume).isWithin(0.001f).of(1f)
        focus.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        rig.idle()
        assertThat(e.musicUnderPlayer!!.volume).isWithin(0.001f).of(0.6f * 0.2f)
        assertThat(output.volume).isWithin(0.001f).of(0.2f)
        focus.change(AudioManager.AUDIOFOCUS_GAIN)
        rig.idle()
        assertThat(e.musicUnderPlayer!!.volume).isWithin(0.001f).of(0.6f)
    }

    @Test fun restoreAfterDeathBringsTheVoiceBackAloneAndTheMusicTabPlaysTheQueueOnItsOwn() {
        val first = mixEngine()
        val ids = rig.songs()
        first.readOverMusic(ids)
        first.release(save = true)
        assertThat(runBlocking { rig.playback.musicState() }).isNotNull()
        assertThat(rig.prefs.getString(PlayerSettingsKeys.LAST_MODE, null)).isEqualTo("voice")

        val second = mixEngine()
        second.restore()
        rig.idle()
        val now = second.ui.value.now as NowPlaying.Voice
        assertThat(now.music).isNull()
        assertThat(second.musicUnderPlayer).isNull()
        assertThat(second.ui.value.playing).isFalse()

        // The voice is paused, so the Music tab's play doesn't go under it: the music is the mode, the book keeps its place.
        second.activate(PlayerMode.MUSIC)
        rig.idle()
        assertThat((second.ui.value.now as NowPlaying.Music).track.id).isEqualTo(ids[0])
        assertThat(second.musicUnderPlayer).isNull()
        assertThat(second.ui.value.playing).isTrue()
        assertThat(runBlocking { rig.playback.voiceState("text:article") }).isNotNull()
    }
}
