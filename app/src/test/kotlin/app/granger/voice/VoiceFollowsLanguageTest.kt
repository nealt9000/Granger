package app.granger.voice

import android.speech.tts.TextToSpeech
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.granger.FakeCatalogSource
import app.granger.FakeDownloads
import app.granger.FakeVolumes
import app.granger.core.catalog.Catalog
import app.granger.core.speech.InstalledVoices
import app.granger.core.speech.NoVoiceNotePrefs
import app.granger.core.speech.NoVoiceNotes
import app.granger.core.speech.Speech
import app.granger.core.speech.SpeechException
import app.granger.core.speech.SpeechFactory
import app.granger.core.speech.Voice
import app.granger.core.speech.VoiceForText
import app.granger.core.speech.VoiceId
import app.granger.settings.VoicePrefs
import app.granger.settings.VoiceSettingsScreen
import app.granger.settings.VoiceSettingsTags
import app.granger.settings.VoiceSettingsViewModel
import app.granger.sources.DownloadPrefs
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Plan G24 on Android: Settings › Voice's Spanish text row and its list, and the one-time no-Spanish-voice note. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class VoiceFollowsLanguageTest {
    @get:Rule val compose = createComposeRule()

    private class Prefs : VoicePrefs {
        override val voiceId = MutableStateFlow<VoiceId?>(null)
        override val speed = MutableStateFlow(1f)
        override val markSentence = MutableStateFlow(true)
        override val speakAnswers = MutableStateFlow(false)
        override val spanishVoiceId = MutableStateFlow<VoiceId?>(null)
        override fun setVoice(id: VoiceId?) { voiceId.value = id }
        override fun setSpeed(speed: Float) {}
        override fun setMarkSentence(on: Boolean) {}
        override fun setSpeakAnswers(on: Boolean) {}
        override fun setSpanishVoice(id: VoiceId?) { spanishVoiceId.value = id }
    }

    private val noFactory = object : SpeechFactory { override suspend fun open(voice: Voice): Speech = throw SpeechException("not here") }
    private val english = Voice(VoiceId.System("tts", "en-us-x-iom-local"), "System voice iom (en-US)", "en-US")
    private val sfb = Voice(VoiceId.System("tts", "es-us-x-sfb-local"), "System voice sfb (es-US)", "es-US")
    private val eea = Voice(VoiceId.System("tts", "es-es-x-eea-local"), "System voice eea (es-ES)", "es-ES")
    private val downloadPrefs = object : DownloadPrefs {
        override var wifiOnly = true
        override var volumePath: String? = null
        override var askBeforeLarge = true
        override var paused = false
        override var batchStartedAt = 0L
    }

    private fun settings(prefs: Prefs, voices: List<Voice>): VoiceSettingsViewModel {
        val installed = InstalledVoices({ emptyList() }, { voices }, noFactory, noFactory, Dispatchers.Unconfined)
        runBlocking { installed.refresh() }
        return VoiceSettingsViewModel(
            prefs, installed, FakeCatalogSource(Catalog(1, "2026-12-07T00:00:00Z")), FakeDownloads(), FakeVolumes(emptyList()), downloadPrefs,
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined,
        )
    }

    @Test fun theSpanishRowSaysAutomaticAndItsListPicksAVoice() {
        val prefs = Prefs()
        val vm = settings(prefs, listOf(english, sfb, eea))
        compose.setContent { VoiceSettingsScreen(vm, onBack = {}) }
        compose.onNodeWithText("Spanish text").assertIsDisplayed()
        compose.onNodeWithText("Automatic · System voice sfb (es-US)").assertIsDisplayed()
        compose.onNodeWithTag(VoiceSettingsTags.SPANISH).performClick()
        compose.onNodeWithText("Voice for Spanish text").assertIsDisplayed()
        compose.onNodeWithText("System voice eea (es-ES)").performClick()
        compose.waitForIdle()
        assertThat(prefs.spanishVoiceId.value).isEqualTo(eea.id)
        assertThat(prefs.voiceId.value).isNull()
        compose.onNodeWithText("Voice for Spanish text").assertDoesNotExist()
        compose.onNodeWithTag(VoiceSettingsTags.SPANISH).assertIsDisplayed()
        compose.onNodeWithText("System voice eea (es-ES)").assertIsDisplayed()
    }

    @Test fun withNoSpanishVoiceTheRowSaysSo() {
        val vm = settings(Prefs(), listOf(english))
        compose.setContent { VoiceSettingsScreen(vm, onBack = {}) }
        compose.onNodeWithText("No Spanish voice on this phone").assertIsDisplayed()
    }

    private fun notes(): Pair<NoVoiceNotes, () -> Boolean> {
        var noted = false
        return NoVoiceNotes(object : NoVoiceNotePrefs { override var noted: Boolean get() = noted; set(v) { noted = v } }) to { noted }
    }

    private fun offers() = StartOffers(
        object : StartOfferPrefs { override var voiceOffered = true }, FakeCatalogSource(Catalog(1, "2026-12-07T00:00:00Z")), FakeDownloads(),
        MutableStateFlow(null), meaningSearch = false, root = { null }, wifiOnly = { false },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    @Test fun theNoteNamesTheVoiceAndGetAVoiceOpensThePhonesVoiceData() {
        val (notes, noted) = notes()
        compose.setContent { NoVoiceNoteDialog(notes, offers()) }
        notes.picked(VoiceForText.Pick(english, VoiceForText.Why.NO_VOICE, "es"))
        compose.onNodeWithText("No Spanish voice").assertIsDisplayed()
        compose.onNodeWithText("This phone has no Spanish voice, so System voice iom (en-US) reads it. Add one in the phone's settings.").assertIsDisplayed()
        compose.onNodeWithTag(NoVoiceNoteTags.GET).performClick()
        compose.waitForIdle()
        assertThat(noted()).isTrue()
        assertThat(notes.note.value).isNull()
        val started = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertThat(started.action).isEqualTo(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
        compose.onNodeWithTag(NoVoiceNoteTags.NOTE).assertDoesNotExist()
    }

    @Test fun okAnswersTheNoteOnce() {
        val (notes, noted) = notes()
        compose.setContent { NoVoiceNoteDialog(notes, offers()) }
        notes.picked(VoiceForText.Pick(english, VoiceForText.Why.NO_VOICE, "es"))
        compose.onNodeWithTag(NoVoiceNoteTags.OK).performClick()
        compose.waitForIdle()
        assertThat(noted()).isTrue()
        notes.picked(VoiceForText.Pick(english, VoiceForText.Why.NO_VOICE, "es"))
        compose.waitForIdle()
        compose.onNodeWithTag(NoVoiceNoteTags.NOTE).assertDoesNotExist()
    }
}
