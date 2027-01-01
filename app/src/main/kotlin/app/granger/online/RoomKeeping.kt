package app.granger.online

import app.granger.core.online.OnlineWikipediaArchive
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.annotation.StringRes
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.granger.R
import app.granger.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext


/** What the room page's Keep row works on; provided once at the top, null leaves the row out. */
interface RoomKeepSource {
    /** The offer for a room ([facetId]) or a whole subject (null); null when there's nothing online to keep. */
    suspend fun offer(subjectId: String, facetId: String?): RoomOffer?
    fun keep(roomKey: String, name: String, articles: List<Pair<String, String>>)
    fun cancel(roomKey: String)
    fun getPack(id: String)
    /** Free space where downloads go, or null when it isn't known. */
    suspend fun freeBytes(): Long? = null
    fun progress(roomKey: String): Flow<KeepProgress?>
}

val LocalRoomKeep = staticCompositionLocalOf<RoomKeepSource?> { null }

/**
 * A room's "Keep this room" (Plan O2 Task 6): opens a sheet of the packs that hold the room, each with about how much
 * of it (GRA-223; nothing ticked), then the room's articles with their count and estimated size; while they're kept it
 * says how far it has got, with Cancel. A whole subject's sheet offers one covering pack instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeepRoomRow(subjectId: String, facetId: String?, name: String, modifier: Modifier = Modifier) {
    val source = LocalRoomKeep.current ?: return
    val key = "$subjectId.${facetId ?: "*"}"
    var open by remember { mutableStateOf(false) }
    // Asked again each time the sheet opens: a pack got from it since is on the phone now, and isn't offered again.
    val offer by produceState<RoomOffer?>(null, key, open) { value = withContext(Dispatchers.IO) { runCatching { source.offer(subjectId, facetId) }.getOrNull() } }
    val progress by remember(key) { source.progress(key) }.collectAsState(null)
    val p = progress
    if (p != null && p.running) {
        Row(modifier.testTag(RoomKeepTags.PROGRESS), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.keep_room_progress, p.done, p.total))
            TextButton(onClick = { source.cancel(key) }) { Text(stringResource(R.string.common_cancel)) }
        }
        return
    }
    val o = offer ?: return
    if (o.articles.isEmpty() && o.pack == null && o.share == null) return
    OutlinedButton(onClick = { open = true }, modifier = modifier.heightIn(min = 48.dp).testTag(RoomKeepTags.KEEP)) { Text(stringResource(R.string.keep_room)) }
    if (open) {
        ModalBottomSheet(onDismissRequest = { open = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Text(stringResource(R.string.keep_room_title, name), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                o.pack?.let { pack ->
                    ListItem(
                        colors = rowColors(),
                        headlineContent = { Text(stringResource(R.string.keep_room_pack, pack.title, formatBytes(pack.sizeBytes))) },
                        supportingContent = { Text(stringResource(R.string.keep_room_pack_summary)) },
                        modifier = Modifier.testTag(RoomKeepTags.PACK).clickable { source.getPack(pack.id); open = false },
                    )
                }
                o.share?.let { share -> RoomPacks(share, source) { open = false } }
                if (o.articles.isNotEmpty()) ListItem(
                    colors = rowColors(),
                    headlineContent = { Text(stringResource(R.string.keep_room_articles, o.articles.size, formatBytes(o.estimateBytes))) },
                    supportingContent = { Text(stringResource(R.string.keep_room_articles_summary)) },
                    modifier = Modifier.testTag(RoomKeepTags.ARTICLES).clickable { source.keep(key, name, o.articles); open = false },
                )
                // Nothing of them left to keep: said, so the row doesn't just go missing (GRA-241).
                else if (o.onPhone > 0) Note(pluralStringResource(R.plurals.keep_room_on_phone, o.onPhone, o.onPhone))
            }
        }
    }
}

/** The room's packs, ticked to get together, and what they'd hold between them. */
@Composable
private fun RoomPacks(share: RoomShare, source: RoomKeepSource, onGot: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    val free by produceState<Long?>(null) { value = withContext(Dispatchers.IO) { runCatching { source.freeBytes() }.getOrNull() } }
    val toggle = { id: String -> chosen = if (id in chosen) chosen - id else chosen + id }
    if (share.have > 0) Note(stringResource(R.string.keep_room_have, share.have))
    val subject: @Composable () -> Unit = { PackGroup(R.string.keep_room_subject_packs, share.subject, chosen, toggle) }
    val general: @Composable () -> Unit = { PackGroup(R.string.keep_room_general_packs, share.general, chosen, toggle) }
    if (share.generalFirst) {
        Note(stringResource(R.string.keep_room_no_subject_pack))
        general()
        subject()
    } else {
        subject()
        general()
    }
    PackGroup(R.string.keep_room_also, share.also, chosen, toggle)
    val ticked = chosen.toSet()
    val size = share.sizeOf(ticked)
    if (size <= 0) return
    val together = share.together(ticked)
    // The hand-picked packs have no share to add.
    if ((share.subject + share.general).any { it.id in ticked }) Note(stringResource(R.string.keep_room_together, together, formatBytes(size)))
    val fits = free?.let { size <= it } ?: true
    if (!fits) Note(stringResource(R.string.keep_room_no_space, formatBytes(free ?: 0)))
    Button(
        onClick = { chosen.forEach(source::getPack); onGot() },
        enabled = fits,
        modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).testTag(RoomKeepTags.GET),
    ) { Text(stringResource(R.string.keep_room_get, formatBytes(size))) }
}

@Composable
private fun PackGroup(@StringRes title: Int, packs: List<RoomPack>, chosen: List<String>, toggle: (String) -> Unit) {
    if (packs.isEmpty()) return
    Text(stringResource(title), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    packs.forEach { pack ->
        ListItem(
            colors = rowColors(),
            headlineContent = { Text(stringResource(R.string.keep_room_pack, pack.title, formatBytes(pack.sizeBytes))) },
            supportingContent = pack.percent?.let { percent ->
                { Text(if (percent >= 100) stringResource(R.string.keep_room_all) else stringResource(R.string.keep_room_share, percent)) }
            },
            leadingContent = { Checkbox(checked = pack.id in chosen, onCheckedChange = null) },
            modifier = Modifier.testTag(RoomKeepTags.PACK).toggleable(value = pack.id in chosen, role = Role.Checkbox) { toggle(pack.id) },
        )
    }
}

/** The sheet's own colour, so rows don't show as paler bands across it. */
@Composable
private fun rowColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

object RoomKeepTags {
    const val GET = "keep_room_get"
    const val KEEP = "keep_room"
    const val PACK = "keep_room_pack"
    const val ARTICLES = "keep_room_articles"
    const val PROGRESS = "keep_room_progress"
}

/**
 * Keeps a room's articles one at a time (Plan O2 Task 6; builder's call 6), in the background, resuming after a restart:
 * the ones already kept are passed over. While the network gate is shut (Local only) it waits and tries again later.
 */
class KeepWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as? app.granger.GrangerApp)?.container ?: return Result.failure()
        val articles = inputData.getStringArray(ARTICLES).orEmpty().mapNotNull { it.split('\t').takeIf { p -> p.size == 2 }?.let { p -> p[0] to p[1] } }
        var done = articles.count { (l, t) -> container.keeper.isKept(l, t) != null }
        setProgress(workDataOf(DONE to done, TOTAL to articles.size))
        for ((lang, title) in articles) {
            if (container.keeper.isKept(lang, title) != null) continue
            if (!container.networkGate.open) return Result.retry()
            container.keeper.keep(lang, title) ?: return Result.retry()
            done++
            setProgress(workDataOf(DONE to done, TOTAL to articles.size))
        }
        return Result.success(workDataOf(DONE to done, TOTAL to articles.size))
    }

    companion object {
        const val ARTICLES = "articles"
        const val DONE = "done"
        const val TOTAL = "total"

        fun nameOf(roomKey: String) = "keep-room:$roomKey"

        fun start(context: Context, roomKey: String, articles: List<Pair<String, String>>) {
            val data = Data.Builder().putStringArray(ARTICLES, articles.map { (l, t) -> "$l\t$t" }.toTypedArray()).build()
            // Tried again soon after the internet is back, not on a growing backoff (Plan O3: a keep queued in Local only).
            val request = OneTimeWorkRequestBuilder<KeepWorker>().setInputData(data).addTag("keep-room")
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, java.util.concurrent.TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork(nameOf(roomKey), ExistingWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context, roomKey: String) = WorkManager.getInstance(context).cancelUniqueWork(nameOf(roomKey))

        fun progress(context: Context, roomKey: String): Flow<KeepProgress?> =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(nameOf(roomKey)).map { infos ->
                val info = infos.lastOrNull() ?: return@map null
                val d = if (info.state.isFinished) info.outputData else info.progress
                KeepProgress(d.getInt(DONE, 0), d.getInt(TOTAL, 0), !info.state.isFinished && info.state != WorkInfo.State.BLOCKED)
            }
    }
}
