package app.granger.core.downloads

/**
 * One item to update: what to download, onto the volume its old version is on. [newBytes] is everything the update
 * brings (the file and what follows it) and [oldBytes] what goes once it's in.
 */
data class UpdateRequest(val spec: DownloadSpec, val volumeRoot: String, val newBytes: Long, val oldBytes: Long)

/** An update that won't fit: its volume is [neededBytes] short when its turn comes. */
data class SkippedUpdate(val request: UpdateRequest, val neededBytes: Long)

/** What of a set of updates fits, in the order it downloads, and what doesn't. */
data class UpdatePlan(val fits: List<UpdateRequest>, val skipped: List<SkippedUpdate>)

/**
 * The space check for updates, step by step (GRA-243): smallest first, each needing room for its new file beside the old
 * one, which then goes. Asking for room for them all at once would refuse sets that fit one at a time.
 * [availableBytes] gives a volume's free space less what is already queued on it; the reserve is kept here.
 */
fun planUpdates(requests: List<UpdateRequest>, availableBytes: (volumeRoot: String) -> Long): UpdatePlan {
    val left = mutableMapOf<String, Long>()
    val fits = mutableListOf<UpdateRequest>()
    val skipped = mutableListOf<SkippedUpdate>()
    for (request in requests.sortedBy { it.newBytes }) {
        val free = left.getOrPut(request.volumeRoot) { availableBytes(request.volumeRoot) }
        val verdict = QueuePolicy.check(request.newBytes, free, queuedOnVolumeBytes = 0)
        if (verdict is EnqueueResult.NoSpace) {
            skipped += SkippedUpdate(request, verdict.neededBytes)
        } else {
            fits += request
            left[request.volumeRoot] = free - request.newBytes + request.oldBytes
        }
    }
    return UpdatePlan(fits, skipped)
}
