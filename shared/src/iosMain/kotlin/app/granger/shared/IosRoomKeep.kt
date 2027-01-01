package app.granger.shared

import app.granger.online.KeepProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/**
 * Keeps a room's articles one at a time, as Android's KeepWorker does: the ones already kept are passed over, and while
 * the network gate is shut or a page can't be had it waits and tries again. Each room's list is a file in [dir] until it's
 * done or cancelled, so a keep cut short by the app closing goes on at the next launch. It runs while the app does.
 */
internal class IosRoomKeep(
    private val dir: String,
    private val scope: CoroutineScope,
    private val open: () -> Boolean,
    private val isKept: (lang: String, title: String) -> Boolean,
    private val keep: suspend (lang: String, title: String) -> Boolean,
) {
    private val jobs = MutableStateFlow<Map<String, Job>>(emptyMap())
    private val progress = MutableStateFlow<Map<String, KeepProgress>>(emptyMap())
    private val oneAtATime = Mutex()

    fun progress(roomKey: String): KeepProgress? = progress.value[roomKey]

    /** Goes on with the keeps a closed app left. */
    fun resume() {
        if (!SystemFileSystem.exists(Path(dir))) return
        for (file in SystemFileSystem.list(Path(dir))) {
            val articles = runCatching { SystemFileSystem.source(file).buffered().use { it.readString() } }.getOrNull()
                ?.lines()?.mapNotNull { it.split('\t').takeIf { p -> p.size == 2 }?.let { p -> p[0] to p[1] } }.orEmpty()
            run(file.name, articles)
        }
    }

    /** Starts keeping [articles] (language and title); a room already being kept is left as it is. */
    fun start(roomKey: String, articles: List<Pair<String, String>>) {
        if (jobs.value[roomKey]?.isActive == true || articles.isEmpty()) return
        SystemFileSystem.createDirectories(Path(dir))
        SystemFileSystem.sink(Path(dir, roomKey)).buffered().use { out -> out.writeString(articles.joinToString("\n") { (l, t) -> "$l\t$t" }) }
        run(roomKey, articles)
    }

    fun cancel(roomKey: String) {
        jobs.value[roomKey]?.cancel()
        finish(roomKey)
    }

    private fun run(roomKey: String, articles: List<Pair<String, String>>) {
        var done = articles.count { (l, t) -> isKept(l, t) }
        progress.update { it + (roomKey to KeepProgress(done, articles.size, true)) }
        val job = scope.launch {
            for ((lang, title) in articles) {
                if (isKept(lang, title)) continue
                // One keep at a time across rooms.
                oneAtATime.withLock {
                    while (!open() || !runCatching { keep(lang, title) }.getOrDefault(false)) delay(RETRY_MS)
                }
                done++
                progress.update { it + (roomKey to KeepProgress(done, articles.size, true)) }
            }
            finish(roomKey)
        }
        jobs.update { it + (roomKey to job) }
    }

    private fun finish(roomKey: String) {
        SystemFileSystem.delete(Path(dir, roomKey), mustExist = false)
        jobs.update { it - roomKey }
        progress.update { it - roomKey }
    }

    private companion object {
        const val RETRY_MS = 30_000L
    }
}
