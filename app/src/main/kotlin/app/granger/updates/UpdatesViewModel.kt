package app.granger.updates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.granger.core.downloads.Companions
import app.granger.core.downloads.DownloadRecord
import app.granger.core.downloads.DownloadState
import app.granger.core.downloads.Downloads
import app.granger.sources.DownloadPrefs
import app.granger.sources.PackUpdate
import app.granger.sources.PackUpdates
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One waiting update. [moreNeeded] is set when it doesn't fit even after the smaller ones have gone in. */
data class UpdateRow(val update: PackUpdate, val moreNeeded: Long? = null)

/** One already on its way: the old version stays readable until it's in. */
data class UpdatingRow(val itemId: String, val title: String, val fraction: Float, val failed: Boolean)

data class UpdatesUi(
    val rows: List<UpdateRow> = emptyList(),
    val updating: List<UpdatingRow> = emptyList(),
    val wifiOnly: Boolean = true,
    /** Waiting for a yes before this many bytes go over mobile data. */
    val confirm: List<PackUpdate>? = null,
    /** Wi-Fi only is on and this network costs money, so what's queued is waiting, not moving. */
    val waiting: Boolean = false,
    val loaded: Boolean = false,
) {
    /** What Update all would queue. */
    val fitting: List<PackUpdate> get() = rows.filter { it.moreNeeded == null }.map { it.update }
}

class UpdatesViewModel(
    private val available: AvailableUpdates,
    private val downloads: Downloads,
    private val prefs: DownloadPrefs,
    private val freeBytes: (volumeRoot: String) -> Long,
    /** The network now costs money (mobile data, a hotspot). */
    private val metered: () -> Boolean,
    /** Set by the notice's Update all; taken once. */
    private val updateAllAsked: MutableStateFlow<Boolean> = MutableStateFlow(false),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val confirm = MutableStateFlow<List<PackUpdate>?>(null)

    val ui: StateFlow<UpdatesUi> = combine(available.flow, downloads.records, confirm) { updates, records, asking ->
        val plan = PackUpdates.plan(updates, records, freeBytes)
        val short = plan.skipped.associate { it.request.spec.itemId to it.neededBytes }
        UpdatesUi(
            rows = updates.map { UpdateRow(it, short[it.item.id]) },
            updating = updating(records),
            wifiOnly = prefs.wifiOnly,
            waiting = prefs.wifiOnly && metered(),
            confirm = asking,
            loaded = true,
        )
    }.flowOn(io).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UpdatesUi(wifiOnly = prefs.wifiOnly))

    init {
        viewModelScope.launch {
            updateAllAsked.collect { asked ->
                if (!asked) return@collect
                updateAllAsked.value = false
                update(available.now())
            }
        }
    }

    fun updateAll() {
        viewModelScope.launch { update(available.now()) }
    }

    fun update(row: UpdateRow) {
        viewModelScope.launch { update(listOf(row.update)) }
    }

    /** Yes to mobile data. */
    fun confirmed() {
        val updates = confirm.value ?: return
        confirm.value = null
        viewModelScope.launch { queue(updates) }
    }

    fun declined() {
        confirm.value = null
    }

    fun retry(row: UpdatingRow) {
        viewModelScope.launch { downloads.retry(row.itemId) }
    }

    /** With Wi-Fi only off, mobile data would be used at once, so the size is agreed first. */
    private suspend fun update(updates: List<PackUpdate>) {
        if (updates.isEmpty()) return
        if (!prefs.wifiOnly && metered()) {
            val current = downloads.records.first()
            val plan = withContext(io) { PackUpdates.plan(updates, current, freeBytes) }
            val ids = plan.fits.mapTo(HashSet()) { it.spec.itemId }
            confirm.value = updates.filter { it.item.id in ids }.ifEmpty { null }
        } else {
            queue(updates)
        }
    }

    // What doesn't fit stays in the list, saying what it needs.
    private suspend fun queue(updates: List<PackUpdate>) {
        downloads.enqueueUpdates(updates.map { it.request() }, prefs.wifiOnly)
    }

    companion object {
        /** Unfinished downloads of something that has an older version installed. */
        fun updating(records: List<DownloadRecord>): List<UpdatingRow> {
            val installed = records.filter { it.state == DownloadState.INSTALLED }.mapTo(HashSet()) { it.itemId }
            return records
                .filter { it.state != DownloadState.INSTALLED && it.itemId in installed && Companions.parentOf(it.itemId) == null }
                .map {
                    UpdatingRow(
                        it.itemId, it.title, if (it.sizeBytes > 0) it.bytesDone.toFloat() / it.sizeBytes else 0f,
                        it.state == DownloadState.FAILED,
                    )
                }
        }
    }
}
