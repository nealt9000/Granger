package app.granger.core.media

import app.granger.core.library.CHOSEN_COVERS
import java.io.File

/** Deletes phone covers no row names any more (they'd otherwise pile up in `media-covers` forever). */
object CoverSweep {
    /** Deletes every `*.jpg` directly in [coversDir] whose path isn't in [referenced]; returns how many were deleted. */
    fun sweep(coversDir: File, referenced: Set<String>): Int {
        val names = referenced.mapTo(HashSet()) { File(it).absolutePath }
        val files = coversDir.listFiles() ?: return 0
        return files.count { f -> f.isFile && f.name.endsWith(".jpg") && f.absolutePath !in names && f.delete() }
    }

    /**
     * The same for the covers users chose, in [CHOSEN_COVERS] beside them: one is left behind when its audiobook's
     * download is removed. A file under an hour old stays, since its row may be about to name it.
     */
    fun sweepChosen(coversDir: File, referenced: Set<String>, now: Long): Int {
        val names = referenced.mapTo(HashSet()) { File(it).absolutePath }
        val files = File(coversDir, File(CHOSEN_COVERS).name).listFiles() ?: return 0
        return files.count { f -> f.isFile && f.absolutePath !in names && now - f.lastModified() > HOUR_MS && f.delete() }
    }

    private const val HOUR_MS = 3_600_000L
}
