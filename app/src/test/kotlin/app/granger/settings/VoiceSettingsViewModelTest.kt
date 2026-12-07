package app.granger.settings

import app.granger.invoke
import app.granger.FakeCatalogSource
import app.granger.FakeDownloads
import app.granger.FakeVolumes
import app.granger.MainDispatcherRule
import app.granger.core.catalog.Catalog
import app.granger.core.catalog.VoiceEntry
import app.granger.core.downloads.DownloadState
import app.granger.core.speech.InstalledVoices
import app.granger.core.speech.Speech
import app.granger.core.speech.SpeechException
import app.granger.core.speech.SpeechFactory
import app.granger.core.speech.Voice
import app.granger.core.speech.VoiceId
import app.granger.record
import app.granger.sources.DownloadPrefs
import app.granger.volume
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceSettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private class FakeVoicePrefs : VoicePrefs {
        override val voiceId = MutableStateFlow<VoiceId?>(null)
        override val speed = MutableStateFlow(1f)
        override val markSentence = MutableStateFlow(true)
        override val speakAnswers = MutableStateFlow(false)
        override val spanishVoiceId = MutableStateFlow<VoiceId?>(null)
        override fun setVoice(id: VoiceId?) { voiceId.value = id }
        override fun setSpeed(speed: Float) { this.speed.value = speed }
        override fun setMarkSentence(on: Boolean) { markSentence.value = on }
        override fun setSpeakAnswers(on: Boolean) { speakAnswers.value = on }
        override fun setSpanishVoice(id: VoiceId?) { spanishVoiceId.value = id }
    }

    private val entry = VoiceEntry(
        id = "vits-piper-en_US-ljspeech-medium", title = "Granger voice (ljspeech)", engine = "piper", language = "en-US",
        sizeBytes = 67_456_670, sha256 = "a".repeat(64), url = "https://github.com/nealt9000/Granger/releases/download/voices-v1/v.zip",
        license = "Public domain",
    )
    private val systemVoice = Voice(VoiceId.System("com.google.android.tts", "en-us-x-iom-local"), "en-us-x-iom-local (en-US)", "en-US")
    private val noFactory = object : SpeechFactory { override suspend fun open(voice: Voice): Speech = throw SpeechException("not here") }
    private val prefs = FakeVoicePrefs()
    private val downloads = FakeDownloads()
    private val catalog = FakeCatalogSource(Catalog(1, "2026-10-21T00:00:00Z", voices = listOf(entry)))
    private val downloadPrefs = object : DownloadPrefs {
        override var wifiOnly = true
        override var volumePath: String? = null
        override var askBeforeLarge = true
        override var paused = false
        override var batchStartedAt = 0L
    }

    private fun voiceDir(root: File, id: String) {
        val d = File(root, "voices/$id").also { it.mkdirs() }
        File(d, "$id.onnx").writeText("x"); File(d, "tokens.txt").writeText("x"); File(d, "espeak-ng-data").mkdirs()
    }

    @Test fun listsTheInstalledVoicesAndTheCatalogsAndGetsAndRemoves() = runTest(main.dispatcher) {
        val root = tmp.newFolder("internal")
        voiceDir(root, entry.id)
        val installed = InstalledVoices({ listOf(File(root, "voices").path) }, { listOf(systemVoice) }, noFactory, noFactory, main.dispatcher)
        val vm = VoiceSettingsViewModel(prefs, installed, catalog, downloads, FakeVolumes(listOf(volume(root.path, "Internal storage"))), downloadPrefs, this, main.dispatcher)
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()

        var ui = vm.ui.value
        assertThat(ui.voices.map { it.id }).containsExactly(VoiceId.Granger(entry.id), systemVoice.id).inOrder()
        assertThat(ui.chosen).isNull()
        assertThat(ui.catalog.single().installed).isFalse()      // on disk by hand, but not in the ledger

        vm.get(entry)
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued).containsExactly(entry.id to root)

        downloads.list.value = listOf(record(entry.id, DownloadState.RUNNING, sha256 = entry.sha256, kind = app.granger.core.downloads.ItemKind.VOICE, sizeBytes = 100, bytesDone = 25))
        testScheduler.advanceUntilIdle()
        ui = vm.ui.value
        assertThat(ui.catalog.single().progress).isEqualTo(0.25f)

        downloads.list.value = listOf(record(entry.id, DownloadState.INSTALLED, sha256 = entry.sha256, kind = app.granger.core.downloads.ItemKind.VOICE))
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.catalog.single().installed).isTrue()

        vm.choose(VoiceId.Granger(entry.id, speaker = 1))      // a second speaker of the voice: removing the voice clears it too
        assertThat(prefs.voiceId.value).isEqualTo(VoiceId.Granger(entry.id, speaker = 1))
        vm.setSpeed(1.3f)
        vm.setMarkSentence(false)
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.speed).isEqualTo(1.3f)
        assertThat(vm.ui.value.markSentence).isFalse()

        vm.remove(entry)
        testScheduler.advanceUntilIdle()
        assertThat(downloads.calls).contains("remove:${entry.id}")
        assertThat(File(root, "voices/${entry.id}").exists()).isFalse()
        assertThat(prefs.voiceId.value).isNull()                 // the chosen voice fell back
        assertThat(vm.ui.value.voices.map { it.id }).containsExactly(systemVoice.id)
    }

    @Test fun withNothingInstalledTheListIsEmptyAndGetNeedsAVolume() = runTest(main.dispatcher) {
        val installed = InstalledVoices({ emptyList() }, { emptyList() }, noFactory, noFactory, main.dispatcher)
        val vm = VoiceSettingsViewModel(prefs, installed, catalog, downloads, FakeVolumes(emptyList()), downloadPrefs, this, main.dispatcher)
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.voices).isEmpty()
        vm.get(entry)
        testScheduler.advanceUntilIdle()
        assertThat(downloads.enqueued).isEmpty()
        assertThat(vm.ui.value.notice).isEqualTo(app.granger.UiText.Res("settings_voice_no_storage"))
    }

    @Test fun underSixGigabytesTheVoicesCarryAWarning() = runTest(main.dispatcher) {
        val installed = InstalledVoices({ emptyList() }, { emptyList() }, noFactory, noFactory, main.dispatcher)
        fun mayStop(low: Boolean): Boolean {
            val vm = VoiceSettingsViewModel(prefs, installed, catalog, downloads, FakeVolumes(emptyList()), downloadPrefs, this, main.dispatcher, lowMemory = low)
            backgroundScope.launch { vm.ui.collect {} }
            testScheduler.advanceUntilIdle()
            return vm.ui.value.mayStop
        }
        assertThat(mayStop(low = true)).isTrue()
        assertThat(mayStop(low = false)).isFalse()
    }

    /** Plan G24: the Spanish text row: Automatic reads with the best Spanish voice, a pick reads with its own, none says so. */
    @Test fun theSpanishRowShowsTheVoiceThatReadsSpanish() = runTest(main.dispatcher) {
        val sfb = Voice(VoiceId.System("com.google.android.tts", "es-us-x-sfb-local"), "System voice sfb (es-US)", "es-US")
        val eea = Voice(VoiceId.System("com.google.android.tts", "es-es-x-eea-local"), "System voice eea (es-ES)", "es-ES")
        val installed = InstalledVoices({ emptyList() }, { listOf(systemVoice, sfb, eea) }, noFactory, noFactory, main.dispatcher)
        val vm = VoiceSettingsViewModel(prefs, installed, catalog, downloads, FakeVolumes(emptyList()), downloadPrefs, this, main.dispatcher)
        backgroundScope.launch { vm.ui.collect {} }
        testScheduler.advanceUntilIdle()
        var ui = vm.ui.value
        assertThat(ui.voices.map { it.id }).containsExactly(systemVoice.id)     // the main list stays English
        assertThat(ui.spanishVoices).containsExactly(sfb, eea).inOrder()
        assertThat(ui.spanishAutomatic).isTrue()
        assertThat(ui.spanishReads).isEqualTo(sfb)
        vm.chooseSpanish(eea.id)
        testScheduler.advanceUntilIdle()
        ui = vm.ui.value
        assertThat(prefs.spanishVoiceId.value).isEqualTo(eea.id)
        assertThat(ui.spanishAutomatic).isFalse()
        assertThat(ui.spanishReads).isEqualTo(eea)
        assertThat(prefs.voiceId.value).isNull()                                // English text keeps its choice
        vm.chooseSpanish(null)
        testScheduler.advanceUntilIdle()
        assertThat(vm.ui.value.spanishAutomatic).isTrue()

        val none = InstalledVoices({ emptyList() }, { listOf(systemVoice) }, noFactory, noFactory, main.dispatcher)
        val vm2 = VoiceSettingsViewModel(prefs, none, catalog, downloads, FakeVolumes(emptyList()), downloadPrefs, this, main.dispatcher)
        backgroundScope.launch { vm2.ui.collect {} }
        testScheduler.advanceUntilIdle()
        assertThat(vm2.ui.value.spanishVoices).isEmpty()
        assertThat(vm2.ui.value.spanishReads).isNull()
    }
}
