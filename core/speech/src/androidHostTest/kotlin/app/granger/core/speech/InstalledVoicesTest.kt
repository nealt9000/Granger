package app.granger.core.speech

import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstalledVoicesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val systemVoice = Voice(VoiceId.System("com.google.android.tts", "en-us-x-iom-local"), "en-us-x-iom-local (en-US)", "en-US")
    private val noFactory = object : SpeechFactory { override suspend fun open(voice: Voice): Speech = throw SpeechException("not in this test") }

    private fun voiceDir(root: File, name: String, config: String? = null) {
        val d = File(root, name).also { it.mkdirs() }
        File(d, "$name.onnx").writeText("x"); File(d, "tokens.txt").writeText("x"); File(d, "espeak-ng-data").mkdirs()
        if (config != null) File(d, "$name.onnx.json").writeText(config)
    }

    @Test
    fun installedVoicesListsGrangerVoicesBeforeSystemOnes() = runTest {
        val volumeA = tmp.newFolder("a"); val volumeB = tmp.newFolder("b")
        voiceDir(File(volumeA, "voices"), "vits-piper-en_US-ljspeech-medium")
        voiceDir(File(volumeB, "voices"), "vits-piper-en_US-ljspeech-medium")   // the same voice on two volumes counts once
        val voices = InstalledVoices({ listOf(File(volumeA, "voices").path, File(volumeB, "voices").path, File(tmp.root, "missing").path) }, { listOf(systemVoice) }, noFactory, noFactory, titles = ENGLISH)
        assertThat(voices.voices.value).isEmpty()
        val list = voices.refresh()
        assertThat(list.map { it.id }).containsExactly(VoiceId.Granger("vits-piper-en_US-ljspeech-medium"), systemVoice.id).inOrder()
        assertThat(list.first().title).isEqualTo("Granger voice (ljspeech)")
        assertThat(voices.voices.value).isEqualTo(list)
    }

    @Test
    fun aResumeReadsInTheChosenVoiceWhileItIsInstalledElseTheSavedOne() = runTest {
        val volume = tmp.newFolder("r")
        voiceDir(File(volume, "voices"), "vits-piper-en_US-ljspeech-medium")
        val voices = InstalledVoices({ listOf(File(volume, "voices").path) }, { listOf(systemVoice) }, noFactory, noFactory)
        val professor = VoiceId.Granger("vits-piper-en_GB-granger_professor-medium")
        val ljspeech = VoiceId.Granger("vits-piper-en_US-ljspeech-medium")
        assertThat(voices.forResume(systemVoice.id, ljspeech)).isEqualTo(systemVoice.id)      // lists the voices first
        assertThat(voices.forResume(professor, ljspeech)).isEqualTo(ljspeech)                 // not installed: the text's own
        assertThat(voices.forResume(null, ljspeech)).isEqualTo(ljspeech)
        assertThat(voices.forResume(null, null)).isNull()
    }

    @Test
    fun grangerVoicesAreRankedCatalogThenPiperThenTheRest() = runTest {
        val volume = tmp.newFolder("v")
        voiceDir(File(volume, "voices"), "kokoro-int8-multi-lang-v1_1")       // first by name, last by rank
        voiceDir(File(volume, "voices"), "vits-piper-en_US-libritts_r-medium")
        voiceDir(File(volume, "voices"), "vits-piper-en_US-ljspeech-medium")
        voiceDir(File(volume, "voices"), "vits-piper-en_US-granger_libritts-medium")
        voiceDir(File(volume, "voices"), "vits-piper-en_GB-granger_nanny-medium")
        voiceDir(File(volume, "voices"), "vits-piper-en_GB-granger_owl-medium")
        val voices = InstalledVoices({ listOf(File(volume, "voices").path) }, { listOf(systemVoice) }, noFactory, noFactory, titles = ENGLISH)
        voices.refresh()
        assertThat(voices.voices.value.map { (it.id as? VoiceId.Granger)?.dir ?: "system" }.distinct())
            .containsExactly(
                "vits-piper-en_GB-granger_owl-medium", "vits-piper-en_GB-granger_nanny-medium", "vits-piper-en_US-granger_libritts-medium",
                "vits-piper-en_US-ljspeech-medium",
                "vits-piper-en_US-libritts_r-medium",
                "kokoro-int8-multi-lang-v1_1", "system",
            ).inOrder()
        // The Owl leads when nothing is chosen (U3a, V5); a voice dir with no speaker names is one voice.
        assertThat((voices.preferred(null)?.id as VoiceId.Granger).dir).isEqualTo("vits-piper-en_GB-granger_owl-medium")
        assertThat(voices.voices.value.first().title).isEqualTo("Granger voice (Owl)")
    }

    @Test
    fun preferredIsTheWantedVoiceElseTheFirst() = runTest {
        val voices = InstalledVoices({ emptyList() }, { listOf(systemVoice) }, noFactory, noFactory)
        voices.refresh()
        assertThat(voices.preferred(VoiceId.Granger("gone"))).isEqualTo(systemVoice)
        assertThat(voices.preferred(systemVoice.id)).isEqualTo(systemVoice)
        assertThat(voices.preferred(null)).isEqualTo(systemVoice)
    }

    @Test
    fun aSystemEngineThatFailsLeavesTheGrangerVoices() = runTest {
        val volume = tmp.newFolder("v")
        voiceDir(File(volume, "voices"), "vits-piper-en_US-ljspeech-medium")
        val voices = InstalledVoices({ listOf(File(volume, "voices").path) }, { throw SpeechException("no engine") }, noFactory, noFactory)
        assertThat(voices.refresh().map { it.id }).containsExactly(VoiceId.Granger("vits-piper-en_US-ljspeech-medium"))
    }

    @Test
    fun aVoiceWithNamedSpeakersListsEachSpeaker() = runTest {
        val volume = tmp.newFolder("v")
        val dir = "vits-piper-en_US-granger_libritts-medium"
        voiceDir(File(volume, "voices"), dir, """{"num_speakers": 2, "speaker_id_map": {"Martin": 1, "Maggie": 0}, "audio": {}}""")
        val voices = InstalledVoices({ listOf(File(volume, "voices").path) }, { emptyList() }, noFactory, noFactory, titles = ENGLISH)
        val list = voices.refresh()
        assertThat(list.map { it.id }).containsExactly(VoiceId.Granger(dir, 0), VoiceId.Granger(dir, 1)).inOrder()
        assertThat(list.map { it.title }).containsExactly("Granger voice (Maggie)", "Granger voice (Martin)").inOrder()
        assertThat(list.map { it.speakers }).containsExactly(2, 2)
        // A saved speaker the voice no longer has falls back to the same voice, not to another one.
        assertThat(voices.preferred(VoiceId.Granger(dir, 7))?.id).isEqualTo(VoiceId.Granger(dir, 0))
        assertThat(voices.preferred(VoiceId.Granger(dir, 1))?.id).isEqualTo(VoiceId.Granger(dir, 1))
    }

    @Test
    fun readerNumbersAreNotNamesSoTheVoiceIsListedOnce() = runTest {
        val volume = tmp.newFolder("v")
        voiceDir(File(volume, "voices"), "vits-piper-en_US-libritts-high", """{"num_speakers": 3, "speaker_id_map": {"3922": 0, "4535": 1, "14": 2}}""")
        voiceDir(File(volume, "voices"), "vits-piper-en_US-ljspeech-medium", """{"num_speakers": 1, "speaker_id_map": {}}""")
        val voices = InstalledVoices({ listOf(File(volume, "voices").path) }, { emptyList() }, noFactory, noFactory)
        assertThat(voices.refresh().map { it.id }).containsExactly(
            VoiceId.Granger("vits-piper-en_US-ljspeech-medium"), VoiceId.Granger("vits-piper-en_US-libritts-high"),
        ).inOrder()
    }

    @Test
    fun voiceIdsRoundTripAndRejectJunk() {
        for (id in listOf(systemVoice.id, VoiceId.Granger("vits-piper-en_US-ljspeech-medium"), VoiceId.Granger("vits-piper-en_US-granger_libritts-medium", 1))) {
            assertThat(VoiceId.decode(id.encode())).isEqualTo(id)
        }
        // Speaker 0 is written as V1 wrote every Granger voice, so V1's saved choices still decode.
        assertThat(VoiceId.Granger("d", 0).encode()).isEqualTo("granger:d")
        assertThat(VoiceId.Granger("d", 1).encode()).isEqualTo("granger:d@1")
        assertThat(VoiceId.decode("granger:d@x")).isEqualTo(VoiceId.Granger("d@x"))
        assertThat(VoiceId.decode("system:only-engine")).isNull()
        assertThat(VoiceId.decode("granger:")).isNull()
        assertThat(VoiceId.decode("kokoro:x")).isNull()
    }

    @Test
    fun otherLanguagesAreKeptApartAndReadTheirOwnTexts() = runTest {
        // Plan G24: the main list stays English; a Spanish text goes to the picked Spanish voice, else the best one.
        val volume = tmp.newFolder("g24")
        voiceDir(File(volume, "voices"), "vits-piper-en_GB-granger_owl-medium")
        val spanish = Voice(VoiceId.System("com.google.android.tts", "es-us-x-sfb-local"), "sfb", "es-US")
        val mexican = Voice(VoiceId.System("com.google.android.tts", "es-mx-x-mxa-local"), "mxa", "es-MX")
        var picked: VoiceId? = null
        var noted = false
        val notes = NoVoiceNotes(object : NoVoiceNotePrefs {
            override var noted: Boolean get() = noted; set(v) { noted = v }
        })
        val voices = InstalledVoices(
            { listOf(File(volume, "voices").path) }, { listOf(systemVoice, spanish, mexican) }, noFactory, noFactory,
            titles = ENGLISH, textVoice = { if (it == "es") picked else null }, noVoiceNotes = notes,
        )
        voices.refresh()
        assertThat(voices.voices.value.map { it.id }).containsExactly(VoiceId.Granger("vits-piper-en_GB-granger_owl-medium"), systemVoice.id).inOrder()
        assertThat(voices.others.value).containsExactly(spanish, mexican).inOrder()
        assertThat(voices.phoneVoicesIn("es")).containsExactly(spanish, mexican).inOrder()
        assertThat(voices.find(mexican.id)).isEqualTo(mexican)
        val owl = voices.voices.value.first()
        val text = TextReadSource("text:es", "Sol", "El sol es una estrella. La luz del sol llega a la Tierra en ocho minutos.")
        assertThat(voices.forText(owl, text)!!.voice).isEqualTo(spanish)
        picked = mexican.id
        assertThat(voices.forText(owl, text)!!.voice).isEqualTo(mexican)
        assertThat(voices.forText(owl, TextReadSource("text:en", "Sun", "The Sun is a star.", language = "en"))!!.voice).isEqualTo(owl)
        assertThat(notes.note.value).isNull()
    }

    @Test
    fun aSpanishTextWithNoSpanishVoiceIsReadByTheChosenOneWithTheNote() = runTest {
        var noted = false
        val notes = NoVoiceNotes(object : NoVoiceNotePrefs {
            override var noted: Boolean get() = noted; set(v) { noted = v }
        })
        val voices = InstalledVoices({ emptyList() }, { listOf(systemVoice) }, noFactory, noFactory, noVoiceNotes = notes)
        voices.refresh()
        val text = TextReadSource("text:es", "Sol", "Hola.", language = "es")
        // A restore only loads the place: no note.
        assertThat(voices.forText(systemVoice, text, notify = false)!!.why).isEqualTo(VoiceForText.Why.NO_VOICE)
        assertThat(notes.note.value).isNull()
        assertThat(voices.forText(systemVoice, text)!!.voice).isEqualTo(systemVoice)
        assertThat(notes.note.value).isEqualTo(NoVoiceNote("es", systemVoice.title))
    }

    @Test
    fun shortNamesComeFromTheDirectoryName() {
        assertThat(SherpaSpeech.shortName("vits-piper-en_US-ljspeech-medium")).isEqualTo("ljspeech")
        assertThat(SherpaSpeech.shortName("vits-piper-en_GB-alan-low")).isEqualTo("alan")
        assertThat(SherpaSpeech.shortName("kokoro-en-v0_19")).isEqualTo("kokoro-en-v0_19")
        assertThat(SherpaSpeech.title("vits-piper-en_US-ljspeech-medium", ENGLISH)).isEqualTo("Granger voice (ljspeech)")
        assertThat(SherpaSpeech.title("vits-piper-en_GB-granger_professor-medium", ENGLISH)).isEqualTo("Granger voice (Professor)")
    }
}
