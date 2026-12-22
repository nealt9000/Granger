package app.granger.launch

import android.os.StrictMode
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Debug builds only (Plan TD Phase 1 item 4): logs disk and network use on the main thread, the cause of the Pixel 7
 * freeze. Each place in the code is logged once per process, with its stack: `adb logcat -s MainThreadWatch`.
 */
class MainThreadWatch(
    private val executor: Executor = Executors.newSingleThreadExecutor { Thread(it, "main-thread-watch").apply { isDaemon = true } },
    private val report: (String, Throwable) -> Unit = { message, violation -> Log.w(TAG, message, violation) },
) {
    private val seen = ConcurrentHashMap.newKeySet<String>()

    /** Watches the calling thread. In `Application.onCreate` the policy outlives the start (targetSdk 27 and up). */
    fun start() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyListener(executor) { note(it) }
                .build(),
        )
    }

    private fun note(violation: Throwable) {
        val kind = violation.javaClass.simpleName.removeSuffix("Violation")
        val message = "$kind on the main thread at ${siteOf(violation.stackTrace)}"
        if (seen.add(message)) report(message, violation)
    }

    companion object {
        const val TAG = "MainThreadWatch"

        /** Granger's innermost frame, or for a library's or Android's own work the innermost one past the reporting. */
        fun siteOf(stack: Array<StackTraceElement>): String {
            val frame = stack.firstOrNull { it.className.startsWith("app.granger.") }
                ?: stack.firstOrNull { f -> PLUMBING.none { f.className.startsWith(it) } }
                ?: return "an unknown place"
            return "${frame.className}.${frame.methodName}(${frame.fileName}:${frame.lineNumber})"
        }

        private val PLUMBING = listOf("android.os.StrictMode", "dalvik.system.BlockGuard", "libcore.", "java.")
    }
}
