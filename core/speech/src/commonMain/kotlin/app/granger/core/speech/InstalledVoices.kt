package app.granger.core.speech

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * What can speak now, offline: the Granger voices unpacked under each volume's `voices/`, then the system engine's
 * offline English voices ([voices]); the phone's voices in other languages are kept apart in [others] (Plan G24), for
 * texts in those languages ([forText]). [refresh] after a voice is downloaded or removed. The preferred voice is the one Settings
 * names if it is still here, else the first Granger voice by [rank], else the first system voice.
 *
 * Shared by both phones (Plan I5 Task 3): [voicesDirs] are absolute paths, read with [PiperVoices.list].
 */
class InstalledVoices(
    private val voicesDirs: () -> List<String>,
    private val systemVoices: suspend () -> List<Voice>,
    private val granger: SpeechFactory,
    private val system: SpeechFactory,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** How the Granger voices are named: Android passes `VoiceTitles.of(context)`. */
    private val titles: VoiceTitles = VoiceTitles.BARE,
    /** Plan G24: the phone's voice picked in Settings for text in a language (Spanish); null for Automatic. */
    private val textVoice: (language: String) -> VoiceId? = { null },
    /** Plan G24: the one-time note when a Spanish text has no Spanish voice to read it; null for none. */
    val noVoiceNotes: NoVoiceNotes? = null,
) {
    private val _voices = MutableStateFlow<List<Voice>>(emptyList())
    val voices: StateFlow<List<Voice>> = _voices.asStateFlow()

    private val _others = MutableStateFlow<List<Voice>>(emptyList())
    /** The phone's offline voices in languages other than English, best first (Plan G24); not in [voices]' list. */
    val others: StateFlow<List<Voice>> = _others.asStateFlow()

    /** [voices], then [others]. */
    val all: List<Voice> get() = _voices.value + _others.value

    /** The voice with [id], in any language; null when it isn't here. */
    fun find(id: VoiceId?): Voice? = id?.let { i -> all.firstOrNull { it.id == i } }

    /** The phone's voices for [language] (a primary subtag), best first: what Settings › Voice's Spanish row lists. */
    fun phoneVoicesIn(language: String): List<Voice> =
        all.filter { it.id is VoiceId.System && TextLanguage.primary(it.language) == language }

    /**
     * The voice for [source] ([VoiceForText]), with [chosen] the voice the player would read with: its language from the
     * source or the guess ([TextLanguage.of]). [notify] lets a Spanish text with no Spanish voice show the one-time note
     * (when reading starts, not for a restore that only loads the place).
     */
    suspend fun forText(chosen: Voice?, source: ReadSource, from: ReadAddress? = null, notify: Boolean = true): VoiceForText.Pick? {
        val language = TextLanguage.of(source, from)
        val pick = VoiceForText.pick(chosen, language, all, language?.let(textVoice))
        if (notify && pick != null) noVoiceNotes?.picked(pick)
        return pick
    }

    suspend fun refresh(): List<Voice> {
        val local = withContext(io) {
            voicesDirs().flatMap { PiperVoices.list(it) }
                .distinctBy { it.id }
                .sortedWith(compareBy<PiperVoices.Found> { rank(it.id) }.thenBy { it.id })
                .map { it to PiperVoices.speakerNames(it) }
        }.flatMap { (voice, names) ->
            if (names.isEmpty()) listOf(Voice(VoiceId.Granger(voice.id), PiperVoices.title(voice.id, titles), "en-US"))
            else names.mapIndexed { i, name -> Voice(VoiceId.Granger(voice.id, i), PiperVoices.speakerTitle(name, titles), "en-US", speakers = names.size) }
        }
        val (english, other) = runCatching { systemVoices() }.getOrDefault(emptyList())
            .partition { TextLanguage.primary(it.language) == TextLanguage.ENGLISH }
        _others.value = other
        return (local + english).also { _voices.value = it }
    }

    /** The [wanted] voice; else, for a speaker the voice no longer has, the same voice's first speaker; else the first. */
    fun preferred(wanted: VoiceId?): Voice? = installed(wanted) ?: voices.value.firstOrNull()

    /** The [wanted] voice, or the same voice's first speaker for a speaker it no longer has; null when it isn't installed. */
    fun installed(wanted: VoiceId?): Voice? = voices.value.firstOrNull { it.id == wanted }
        ?: (wanted as? VoiceId.Granger)?.let { w -> voices.value.firstOrNull { (it.id as? VoiceId.Granger)?.dir == w.dir } }

    /**
     * The voice to go on reading a text with: the one the user [chosen] while it is installed, so a choice holds for
     * every read until another is made; else the voice the text was [saved] with. The choice itself is never changed
     * here, so it comes back once its voice is installed again.
     */
    suspend fun forResume(chosen: VoiceId?, saved: VoiceId?): VoiceId? {
        if (voices.value.isEmpty()) refresh()
        return installed(chosen)?.id ?: saved
    }

    fun factoryFor(id: VoiceId): SpeechFactory = when (id) {
        is VoiceId.Granger -> granger
        is VoiceId.System -> system
    }

    suspend fun open(voice: Voice): Speech = factoryFor(voice.id).open(voice)

    companion object {
        /**
         * The order Granger voices are offered in when nothing is chosen: the catalog's voices in catalog order, then
         * any other Piper voice, then the rest (a Kokoro build is too slow to read with on the phone: V0, RTF 1.5–2.2).
         */
        fun rank(id: String): Int = when {
            id in CATALOG_VOICES -> CATALOG_VOICES.indexOf(id)
            id.startsWith("vits-piper-") -> CATALOG_VOICES.size
            else -> CATALOG_VOICES.size + 1
        }

        /** The catalog's voices, best first: the Owl (V5, Neal's pick 2026-10-30) leads, so with no choice made it reads (U3a). */
        val CATALOG_VOICES = listOf(
            "vits-piper-en_GB-granger_owl-medium", "vits-piper-en_GB-granger_nanny-medium", "vits-piper-en_GB-granger_professor-medium",
            "vits-piper-en_US-granger_libritts-medium", "vits-piper-en_US-ljspeech-medium",
        )
    }
}
