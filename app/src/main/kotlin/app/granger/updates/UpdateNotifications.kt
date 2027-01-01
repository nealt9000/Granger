package app.granger.updates

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import app.granger.MainActivity
import app.granger.R
import app.granger.formatBytes
import app.granger.sources.PackUpdate
import app.granger.sources.PackUpdates

/** The link the notice opens: the Updates screen. */
const val UPDATES_LINK = "granger://updates"

/** The same, with Update all pressed. */
const val UPDATE_ALL_LINK = "granger://updates?all=1"

/** The one notice that something the user has is newer now, on a quiet channel of its own. */
class UpdateNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** Notifications are allowed for the app and this channel isn't switched off. */
    fun allowed(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun show(updates: List<PackUpdate>, wifiOnly: Boolean) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.updates_channel), NotificationManager.IMPORTANCE_LOW),
        )
        manager.notify(NOTIFICATION_ID, build(updates, wifiOnly))
    }

    fun build(updates: List<PackUpdate>, wifiOnly: Boolean): Notification {
        val size = formatBytes(updates.sumOf { it.newBytes })
        val title = context.resources.getQuantityString(
            if (PackUpdates.allPacks(updates)) R.plurals.updates_packs else R.plurals.updates_items, updates.size, updates.size,
        )
        val text = context.getString(if (wifiOnly) R.string.updates_notice_wifi else R.string.updates_notice_size, size)
        val notNow = PendingIntent.getBroadcast(
            context, 0, Intent(context, UpdateNoticeReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open(UPDATES_LINK))
            .addAction(Notification.Action.Builder(null, context.getString(R.string.updates_all), open(UPDATE_ALL_LINK)).build())
            .addAction(Notification.Action.Builder(null, context.getString(R.string.updates_not_now), notNow).build())
            .setAutoCancel(true)
            .build()
    }

    fun cancel() = manager.cancel(NOTIFICATION_ID)

    /** Opens the activity, not a service: a short screen can say what doesn't fit, which a button can't. */
    private fun open(link: String): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).setData(link.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val CHANNEL = "updates"
        const val NOTIFICATION_ID = 0x75706474
    }
}

/** The notice's Not now: it goes; Home's card stays. */
class UpdateNoticeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = UpdateNotifications(context).cancel()
}
