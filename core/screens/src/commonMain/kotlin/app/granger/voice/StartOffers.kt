package app.granger.voice

import app.granger.core.catalog.CatalogSource
import app.granger.core.catalog.ModelEntry
import app.granger.core.catalog.ModelRole
import app.granger.core.catalog.VoiceEntry
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Downloads
import app.granger.core.speech.VoiceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Whether the first-read-aloud offer has been made (Plan LB F4b): Android keeps it in SharedPreferences, the iPhone in UserDefaults. */
interface StartOfferPrefs {
    var voiceOffered: Boolean
}

/**
 * The offer on the first read aloud of a start without Granger's voice (Plan LB F4b, builder's calls 4 and 6): the Owl
 * voice with its size, and, where search by meaning runs and its model isn't here, EmbeddingGemma with it (G5's
 * question). Null fields aren't offered.
 */
data class StartOffer(val voice: VoiceEntry, val embedder: ModelEntry?) {
    val voiceBytes: Long get() = voice.sizeBytes
    val bothBytes: Long get() = voice.sizeBytes + (embedder?.sizeBytes ?: 0L)
}

/**
 * Makes [StartOffer] once (Plan LB F4b): the first time the voice reads with a phone voice rather than one of Granger's
 * (an online-only start brings none) while the catalog's Owl voice isn't here or coming. Declining keeps the phone's
 * voice; Settings › Voices still offers it later. Either answer is the one time.
 */
class StartOffers(
    private val prefs: StartOfferPrefs,
    private val catalog: CatalogSource,
    private val downloads: Downloads,
    /** The voice reading now, null while none is: Android's hub's voice, the iPhone's VoicePlayer's. */
    reading: Flow<VoiceId?>,
    /** Search by meaning runs on this phone (each app's `meaningSearch`): then its model is offered too. */
    private val meaningSearch: Boolean,
    /** Where a voice or model downloads to; null with no storage. */
    private val root: suspend () -> String?,
    private val wifiOnly: () -> Boolean,
    private val scope: CoroutineScope,
) {
    private val _offer = MutableStateFlow<StartOffer?>(null)

    /** The offer to show now; null once answered, and while there's none. */
    val offer: StateFlow<StartOffer?> = _offer.asStateFlow()

    init {
        scope.launch {
            reading.distinctUntilChanged().collect { id -> if (id != null && id !is VoiceId.Granger) check() }
        }
    }

    private suspend fun check() {
        if (prefs.voiceOffered || _offer.value != null) return
        val c = catalog.state.value.catalog ?: return
        val records = downloads.records.first()
        val voice = pick(c.voices, records) ?: return
        val embedder = if (!meaningSearch) null else c.models.firstOrNull { it.role == ModelRole.EMBEDDER }?.takeIf { !held(it.id, records) }
        _offer.value = StartOffer(voice, embedder)
    }

    /** The answer: [voice] gets the Owl voice, [embedder] the search model with it; neither declines. Either way, once. */
    fun answer(voice: Boolean, embedder: Boolean) {
        val o = _offer.value ?: return
        prefs.voiceOffered = true
        _offer.value = null
        if (!voice && !embedder) return
        scope.launch {
            val r = root() ?: return@launch
            if (voice) runCatching { downloads.enqueue(o.voice, r, wifiOnly()) }
            if (embedder) o.embedder?.let { runCatching { downloads.enqueue(it, r, wifiOnly()) } }
        }
    }

    companion object {
        /** The default Granger voice (V5 Owl). */
        const val OWL_VOICE = "vits-piper-en_GB-granger_owl-medium"

        private fun held(id: String, records: List<DownloadRecord>) = records.any { it.itemId == id && it.state != DownloadState.FAILED }

        /** The voice to offer: the Owl when the catalog has it, else none; none when any Granger voice is here or coming. */
        fun pick(voices: List<VoiceEntry>, records: List<DownloadRecord>): VoiceEntry? {
            if (voices.any { held(it.id, records) }) return null
            return voices.firstOrNull { it.id == OWL_VOICE }
        }
    }
}
