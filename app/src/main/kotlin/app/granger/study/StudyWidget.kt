package app.granger.study

import androidx.core.content.edit
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.semantics.semantics
import androidx.glance.semantics.testTag
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.granger.GrangerApp
import app.granger.MainActivity
import app.granger.R
import app.granger.screens.CivilDate
import app.granger.theme.FieldColors
import app.granger.theme.NightColors
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One date as the widget draws it. */
@Serializable
data class SnapshotDay(val epochDay: Long, val number: Int, val done: Boolean, val passages: List<String>)

/** The small saved copy the widget reads: the coming weeks, so it turns over at midnight without reading the plan. */
@Serializable
data class StudySnapshot(
    val title: String = "",
    val total: Int = 0,
    val needsBible: Boolean = false,
    /** Empty: no plan started, or a sequence finished. */
    val days: List<SnapshotDay> = emptyList(),
    /** A plan at your own pace: [days] holds only the unit that is next, on whatever date it is read. */
    val sequence: Boolean = false,
    /** What a sequence's unit is called. */
    val unit: String = "",
    val finished: Boolean = false,
    /** A book the plan reads by chapter isn't on the phone. */
    val needsBooks: Boolean = false,
) {
    fun save(context: Context) {
        latest.value = this
        context.getSharedPreferences(StudyRepository.PREFS, Context.MODE_PRIVATE).edit { putString(KEY, Json.encodeToString(serializer(), this@StudySnapshot)) }
    }

    companion object {
        private const val KEY = "widget"
        const val DAYS = 60

        /** The last copy saved by this process: a widget already being drawn redraws from it. */
        val latest = MutableStateFlow<StudySnapshot?>(null)

        fun of(ui: StudyUi): StudySnapshot {
            val progress = ui.progress ?: return StudySnapshot()
            val count = if (ui.plan.sequence) 1 else DAYS
            val days = (0 until count).mapNotNull { PlanEngine.day(ui.plan, progress, ui.today.plusDays(it.toLong())) }
                .map { day -> SnapshotDay(day.date.epochDay, day.index + 1, day.done, day.unit.passages.map { it.label() }) }
            return StudySnapshot(
                ui.plan.title, ui.plan.units.size, ui.bible.missing, days,
                sequence = ui.plan.sequence, unit = ui.plan.unit, finished = ui.plan.sequence && days.isEmpty(),
                needsBooks = ui.books.any { it.missing },
            )
        }

        fun load(context: Context): StudySnapshot =
            context.getSharedPreferences(StudyRepository.PREFS, Context.MODE_PRIVATE).getString(KEY, null)
                ?.let { runCatching { Json.decodeFromString(serializer(), it) }.getOrNull() } ?: StudySnapshot()
    }
}

/** "Today's reading": the day's passages, or the next unit's; a tap opens the plan page. */
class StudyWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val saved = StudySnapshot.load(context)
        provideContent {
            val latest by StudySnapshot.latest.collectAsState()
            StudyWidgetContent(latest ?: saved, CivilDate.today())
        }
    }

    companion object {
        val SMALL = DpSize(150.dp, 50.dp)
        val MEDIUM = DpSize(200.dp, 110.dp)
    }
}

private const val LINES = 6

private val Background = ColorProvider(day = FieldColors.surfaceContainer, night = NightColors.surfaceContainer)
private val OnSurface = ColorProvider(day = FieldColors.onSurface, night = NightColors.onSurface)
private val Quiet = ColorProvider(day = FieldColors.onSurfaceVariant, night = NightColors.onSurfaceVariant)
private val Accent = ColorProvider(day = FieldColors.primary, night = NightColors.primary)

@Composable
fun StudyWidgetContent(snapshot: StudySnapshot, today: CivilDate) {
    val context = LocalContext.current
    val tall = LocalSize.current.height >= StudyWidget.MEDIUM.height
    Column(
        GlanceModifier.fillMaxSize().background(Background).cornerRadius(16.dp).padding(horizontal = 14.dp, vertical = 10.dp)
            .clickable(actionStartActivity(MainActivity.openStudyIntent(context)))
            .semantics { testTag = "study_widget" },
    ) {
        val day = if (snapshot.sequence) snapshot.days.firstOrNull() else snapshot.days.firstOrNull { it.epochDay == today.epochDay }
        val heading = TextStyle(color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val body = TextStyle(color = OnSurface, fontSize = 15.sp)
        val small = TextStyle(color = Quiet, fontSize = 12.sp)
        Row(GlanceModifier.fillMaxWidth()) {
            Text(context.getString(homeHeading(snapshot.sequence)), style = heading, maxLines = 1, modifier = GlanceModifier.defaultWeight())
            if (day != null && !snapshot.sequence) Text(if (day.done) "✓ " + context.getString(R.string.study_done) else today.medium(), style = small, maxLines = 1)
        }
        Spacer(GlanceModifier.height(4.dp))
        when {
            snapshot.days.isEmpty() && snapshot.title.isEmpty() -> Text(context.getString(R.string.study_widget_choose), style = body)
            snapshot.finished -> Text(context.getString(R.string.study_finished), style = body)
            // 29 February has no entry and neither does a copy too old to cover today.
            day == null -> Text(
                context.getString(if (today.month == 2 && today.day == 29) R.string.study_catch_up else R.string.study_widget_stale), style = body,
            )
            else -> {
                val needs = when {
                    snapshot.needsBooks -> R.string.study_widget_no_books
                    snapshot.needsBible -> R.string.study_widget_no_bible
                    else -> null
                }
                if (tall) {
                    // A Glance column holds ten children; a long day ends with how many more there are.
                    val shown = if (day.passages.size > LINES) day.passages.take(LINES - 1) else day.passages
                    for (passage in shown) Text(passage, style = body, maxLines = 1)
                    if (shown.size < day.passages.size) {
                        Text(context.resources.getQuantityString(R.plurals.study_widget_more, day.passages.size - shown.size, day.passages.size - shown.size), style = small, maxLines = 1)
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    if (needs != null) Text(context.getString(needs), style = small, maxLines = 2)
                    else {
                        val count = if (snapshot.sequence) unitCount(snapshot.unit) else R.string.study_day
                        Text(context.getString(count, day.number, snapshot.total), style = small, maxLines = 1)
                    }
                } else {
                    val line = needs?.let { context.getString(it) } ?: day.passages.joinToString(" · ")
                    Text(line, style = body, maxLines = 2)
                }
            }
        }
    }
}

/** The manifest's entry for [StudyWidget]; also turns it over at local midnight and when the clock or zone changes. */
class StudyWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StudyWidget()

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action !in TURN_OVER) return
        schedule(context)
        val app = context.applicationContext as GrangerApp
        val pending = goAsync()
        app.container.appScope.launch {
            try {
                app.container.study.publishWidget(app)
            } finally {
                pending?.finish()
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
    }

    companion object {
        private const val MIDNIGHT = "app.granger.study.MIDNIGHT"
        private val TURN_OVER = setOf(MIDNIGHT, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)

        private fun alarm(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, StudyWidgetReceiver::class.java).setAction(MIDNIGHT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Inexact and not waking: it runs within ten minutes of midnight, or when the phone next wakes. */
        fun schedule(context: Context) {
            val next = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 5)
            }
            context.getSystemService(AlarmManager::class.java).setWindow(AlarmManager.RTC, next.timeInMillis, 600_000L, alarm(context))
        }

        fun placed(context: Context): Boolean =
            AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, StudyWidgetReceiver::class.java))?.isNotEmpty() == true
    }
}

/** Saves the widget's copy and redraws it. */
suspend fun StudyRepository.publishWidget(context: Context) {
    refresh()
    StudySnapshot.of(ui.first()).save(context)
    StudyWidget().updateAll(context)
}

/** Keeps the widget's copy up to date while the app runs: a plan started, a day done, a Bible arriving. */
fun StudyRepository.keepWidget(context: Context, scope: CoroutineScope) {
    scope.launch {
        ui.collect { ui ->
            try {
                StudySnapshot.of(ui).save(context)
                StudyWidget().updateAll(context)
                if (StudyWidgetReceiver.placed(context)) StudyWidgetReceiver.schedule(context)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Granger", "Reading widget update failed", e)
            }
        }
    }
}
