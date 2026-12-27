package app.granger.core.speech

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flatMapConcat
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext

/**
 * A Granger voice: a Piper model through sherpa-onnx, two threads (V0: four add nothing). The text is written out
 * for the phonemizer first ([SpokenWords]: quote marks, titles, initials, Roman numerals; then [SpokenText]: years,
 * ranges, units) and respelled second ([Pronunciations]). A long sentence then goes to the engine in pieces ([TextPieces]).
 */
class SherpaSpeech internal constructor(
    override val voice: Voice,
    private val tts: SherpaTts,
    private val pronunciations: Map<String, String> = Pronunciations.builtIn,
    /** The speaker that reads quoted speech ([SherpaVoice.dialogueSpeaker]), or null to read everything as one. */
    private val dialogueSpeaker: Int? = null,
) : Speech {
    private val narrator: Int get() = (voice.id as? VoiceId.Granger)?.speaker ?: 0

    override fun synthesize(text: String, speed: Float): Flow<Pcm> = synthesize(text, speed, quoteOpen = false)

    /** With a dialogue speaker, each run in and out of quotes is its own call, joined with no pause (V4b). */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun synthesize(text: String, speed: Float, quoteOpen: Boolean): Flow<Pcm> {
        val dialogue = dialogueSpeaker
            ?: return inPieces(spoken(text), speaker = narrator, speed = speed).map { Pcm(it, tts.sampleRate) }
        val spans = QuoteSpans.split(text, quoteOpen).ifEmpty { listOf(QuoteSpans.Span(text, quoteOpen)) }
        return spans.asFlow().flatMapConcat { span ->
            inPieces(spoken(span.text), speaker = if (span.quoted) dialogue else narrator, speed = speed)
        }.map { Pcm(it, tts.sampleRate) }
    }

    /** The engine's audio for [spoken], a long one made a [TextPieces] piece at a time to keep its memory down. */
    private fun inPieces(spoken: String, speaker: Int, speed: Float): Flow<FloatArray> {
        val pieces = TextPieces.split(spoken)
        if (pieces.size <= 1) return tts.synthesize(spoken, speaker = speaker, speed = speed)
        return flow {
            pieces.forEachIndexed { i, piece ->
                val audio = Pcm.concat(tts.synthesize(piece.text, speaker = speaker, speed = speed).toList())
                if (audio.isNotEmpty()) emit(PieceAudio.fit(audio, tts.sampleRate, first = i == 0, cut = piece.cut))
            }
        }
    }

    /** What the engine is handed for [text]. */
    internal fun spoken(text: String): String = Pronunciations.apply(SpokenText.forPiper(SpokenWords.forPiper(text)), pronunciations)

    override fun close() = tts.close()

    /** Opens Granger voices found under any of [voicesDirs] (one `voices/` folder per volume). */
    class Factory(private val voicesDirs: () -> List<File>, private val threads: Int = 2) : SpeechFactory {
        override suspend fun open(voice: Voice): Speech {
            val id = voice.id as? VoiceId.Granger ?: throw SpeechException("Not a Granger voice: ${voice.id.encode()}")
            val found = withContext(Dispatchers.IO) { voicesDirs().firstNotNullOfOrNull { SherpaVoice.detect(File(it, id.dir)) } }
                ?: throw SpeechException("The voice ${id.dir} is not installed")
            // Loading reads the whole model; off the main thread.
            val tts = withContext(Dispatchers.Default) {
                runCatching { SherpaTts(found, threads) }.getOrElse { throw SpeechException("The voice ${id.dir} didn't load", it) }
            }
            return SherpaSpeech(voice, tts, dialogueSpeaker = SherpaVoice.dialogueSpeaker(found))
        }
    }

    companion object {
        /** "vits-piper-en_US-ljspeech-medium" → "ljspeech" ([PiperVoices.shortName]). */
        fun shortName(dir: String): String = PiperVoices.shortName(dir)

        /** "Granger voice (ljspeech)" ([PiperVoices.title]). */
        fun title(dir: String, titles: VoiceTitles): String = PiperVoices.title(dir, titles)

        /** A named speaker's title: "Granger voice (Maggie)". */
        fun speakerTitle(name: String, titles: VoiceTitles): String = PiperVoices.speakerTitle(name, titles)
    }
}
