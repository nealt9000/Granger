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
data class StartOffer(val voice: VoiceEntry?, val embedder: ModelEntry?, val language: String = app.granger.core.catalog.ENGLISH) {
    val voiceBytes: Long get() = voice?.sizeBytes ?: 0L
    val bothBytes: Long get() = voiceBytes + (embedder?.sizeBytes ?: 0L)

    /**
     * Plan GX, G20: there's no Granger voice in [language] (Spanish today), so this says plainly that the phone's own voice
     * reads aloud; it offers only search by meaning, if that.
     */
    val phoneVoiceOnly: Boolean get() = voice == null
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
    /** The main knowledge language (Plan GX, G20): a Spanish start is offered a Spanish voice, or told the phone's is used. */
    private val language: () -> String = { app.granger.core.catalog.ENGLISH },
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
        val lang = app.granger.core.catalog.Languages.normalise(language()).ifEmpty { app.granger.core.catalog.ENGLISH }
        val voice = pickFor(c.voices, records, lang)
        if (voice is VoicePick.None) return
        val embedder = if (!meaningSearch) null else c.models.firstOrNull { it.role == ModelRole.EMBEDDER }?.takeIf { !held(it.id, records) }
        _offer.value = StartOffer((voice as? VoicePick.Offer)?.voice, embedder, lang)
    }

    /** The answer: [voice] gets the Owl voice, [embedder] the search model with it; neither declines. Either way, once. */
    fun answer(voice: Boolean, embedder: Boolean) {
        val o = _offer.value ?: return
        prefs.voiceOffered = true
        _offer.value = null
        if (!voice && !embedder) return
        scope.launch {
            val r = root() ?: return@launch
            if (voice) o.voice?.let { runCatching { downloads.enqueue(it, r, wifiOnly()) } }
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

        /**
         * What to offer a start in [lang] (Plan GX, G20). English: the Owl ([pick]). Another language: the catalog's voice
         * in it (one of Granger's first), else [VoicePick.PhoneVoice], to say the phone's own voice reads; nothing when a
         * voice in that language is already here or coming.
         */
        fun pickFor(voices: List<VoiceEntry>, records: List<DownloadRecord>, lang: String): VoicePick {
            if (lang == app.granger.core.catalog.ENGLISH) return pick(voices, records)?.let { VoicePick.Offer(it) } ?: VoicePick.None
            val inLang = voices.filter { app.granger.core.catalog.Languages.codes(it.language).firstOrNull() == lang }
            if (inLang.any { held(it.id, records) }) return VoicePick.None
            val voice = inLang.firstOrNull { "granger" in it.id } ?: inLang.firstOrNull()
            return voice?.let { VoicePick.Offer(it) } ?: VoicePick.PhoneVoice
        }
    }

    /** [pickFor]'s answer. */
    sealed interface VoicePick {
        data class Offer(val voice: VoiceEntry) : VoicePick
        data object PhoneVoice : VoicePick
        data object None : VoicePick
    }
}
