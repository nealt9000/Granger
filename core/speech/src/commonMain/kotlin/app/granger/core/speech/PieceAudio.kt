package app.granger.core.speech

import kotlin.math.abs

/**
 * Joins the audio of a sentence's [TextPieces]. A Piper voice puts about 0.13–0.16 s of quiet at each end of what it
 * makes, so pieces laid end to end would rest 0.3 s wherever the text was cut. The quiet at each join is trimmed and
 * replaced by a rest of the length the voice itself leaves there.
 */
object PieceAudio {
    /** The rest at a comma or the like: what the owl voice leaves there inside an uncut sentence. */
    const val CLAUSE_REST_MS = 180
    /** Between two words: hardly any. */
    const val WORD_REST_MS = 30

    private const val QUIET = 0.01f
    /** Kept either side of the sound, so a soft consonant isn't clipped. */
    private const val MARGIN_MS = 10

    /**
     * [samples] of one piece, with the quiet trimmed from its start unless [first], and from its end unless it is the
     * sentence's last ([cut] is [TextPieces.Cut.END]), where the rest before the next piece is added instead.
     */
    fun fit(samples: FloatArray, sampleRate: Int, first: Boolean, cut: TextPieces.Cut): FloatArray {
        val margin = sampleRate * MARGIN_MS / 1000
        var from = 0
        var to = samples.size
        if (!first) {
            val sound = samples.indexOfFirst { abs(it) >= QUIET }
            from = if (sound < 0) samples.size else maxOf(0, sound - margin)
        }
        if (cut == TextPieces.Cut.END) return samples.copyOfRange(from, to)
        val sound = samples.indexOfLast { abs(it) >= QUIET }
        to = maxOf(from, if (sound < 0) 0 else minOf(samples.size, sound + 1 + margin))
        val restMs = if (cut == TextPieces.Cut.CLAUSE) CLAUSE_REST_MS else WORD_REST_MS
        // The two margins are part of the rest.
        val rest = sampleRate * (restMs - 2 * MARGIN_MS) / 1000
        return samples.copyOfRange(from, to).copyOf(to - from + rest)
    }
}
