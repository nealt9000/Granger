package app.granger.core.downloads

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What [WorkManagerScheduler] books with WorkManager. No run here has its network, so none starts by itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkManagerSchedulerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = inMemoryDownloads()
    private val started = CompletableDeferred<Unit>()
    private val hold = CompletableDeferred<Unit>()

    /** Holds the one file it is given, until it is stopped. */
    private val runner = object : RecordRunner {
        override suspend fun run(itemId: String, hash: String, onProgress: (Long, Long) -> Unit): RunOutcome {
            started.complete(Unit)
            hold.await()
            db.downloadDao().markInstalled(itemId, hash, 1L)
            return RunOutcome.INSTALLED
        }

        override suspend fun giveUp(itemId: String, hash: String) = Unit
    }
    private val prefs = MemoryQueuePrefs()
    private val queue = DownloadQueue(db.downloadDao(), runner, prefs, unmetered = { true }, now = { 1_000L }, networkCheckMillis = Long.MAX_VALUE, progressEveryMillis = Long.MAX_VALUE)
    private lateinit var work: WorkManager
    private lateinit var scheduler: WorkManagerScheduler

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        work = WorkManager.getInstance(context)
        scheduler = WorkManagerScheduler(context) { queue }
    }

    @After fun close() {
        db.close()
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    private fun booked(): List<WorkInfo> = work.getWorkInfosForUniqueWork(WorkManagerScheduler.QUEUE_WORK).get()
    private fun waiting(): WorkInfo = booked().single { !it.state.isFinished }

    @Test fun aRunWaitsForTheNetworkItsFilesNeed() {
        scheduler.ensure(unmeteredOnly = false, offline = false)
        assertThat(waiting().state).isEqualTo(WorkInfo.State.ENQUEUED)
        assertThat(waiting().constraints.requiredNetworkType).isEqualTo(NetworkType.CONNECTED)

        scheduler.ensure(unmeteredOnly = true, offline = false)
        assertThat(waiting().constraints.requiredNetworkType).isEqualTo(NetworkType.UNMETERED)
    }

    @Test fun aLocalCopyWaitsForNoNetwork() {
        WorkManagerScheduler.later(work, 60_000, unmeteredOnly = true, offline = true)
        assertThat(waiting().constraints.requiredNetworkType).isEqualTo(NetworkType.NOT_REQUIRED)
    }

    @Test fun aNewRunReplacesTheOneWaitingForItsRetryTime() {
        WorkManagerScheduler.later(work, 3_600_000, unmeteredOnly = true)
        val delayed = waiting()
        assertThat(delayed.initialDelayMillis).isEqualTo(3_600_000)
        assertThat(delayed.constraints.requiredNetworkType).isEqualTo(NetworkType.UNMETERED)

        scheduler.ensure(unmeteredOnly = false, offline = false)
        assertThat(waiting().id).isNotEqualTo(delayed.id)
        assertThat(waiting().initialDelayMillis).isEqualTo(0)
    }

    @Test fun aQueueAtWorkIsOnlyToldToLookAgain() = runTest {
        enqueueOne()
        val drain = launch { queue.drain() }
        started.await()
        scheduler.ensure(unmeteredOnly = false, offline = false)
        assertThat(booked()).isEmpty()
        assertThat(scheduler.isRunning("a")).isTrue()
        hold.complete(Unit)
        drain.join()
        assertThat(scheduler.isRunning("a")).isFalse()
        scheduler.ensure(unmeteredOnly = false, offline = false)
        assertThat(booked()).hasSize(1)
    }

    @Test fun stoppingTheQueueCancelsItsBookedRunAndTheFileUnderWay() = runTest {
        enqueueOne()
        val drain = launch { queue.drain() }
        started.await()
        WorkManagerScheduler.later(work, 60_000, unmeteredOnly = false)
        prefs.paused = true
        scheduler.stopQueue()
        drain.join()
        assertThat(booked().map { it.state }).containsExactly(WorkInfo.State.CANCELLED)
        assertThat(scheduler.isRunning("a")).isFalse()
        assertThat(db.downloadDao().getAll().single().state).isNotEqualTo(DownloadState.INSTALLED)
    }

    @Test fun forgettingOldWorkLeavesTheQueuesOwnRun() {
        val old = OneTimeWorkRequestBuilder<DownloadWorker>().setInitialDelay(1, java.util.concurrent.TimeUnit.HOURS).build()
        work.enqueueUniqueWork("download-med", ExistingWorkPolicy.KEEP, old).result.get()
        scheduler.ensure(unmeteredOnly = false, offline = false)
        scheduler.forgetLegacyWork()
        assertThat(work.getWorkInfoById(old.id).get()!!.state).isEqualTo(WorkInfo.State.CANCELLED)
        assertThat(waiting().state).isEqualTo(WorkInfo.State.ENQUEUED)
    }

    /** Queues one file through the manager, with a scheduler that books nothing. */
    private suspend fun enqueueOne() {
        val manager = DownloadManager(db.downloadDao(), FakeScheduler(), prefs, freeBytes = { Long.MAX_VALUE / 2 }, io = Dispatchers.Unconfined, now = { 1_000L })
        manager.enqueue(
            DownloadSpec("a", ItemKind.PACK, "A", listOf("https://a.test/a.zim"), 100, SHA_1, HashAlgorithm.SHA256, "packs/a.zim", ""),
            tmp.root, false,
        )
    }
}
