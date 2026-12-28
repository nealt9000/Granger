package app.granger.study

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.granger.R
import app.granger.screens.bytesText
import kotlinx.coroutines.launch

/** What the Today card and the plan page do. */
class StudyActions(
    val onOpen: (String) -> Unit = {},
    val onDone: (unitId: String, done: Boolean) -> Unit = { _, _ -> },
    /** Gets the Bible; false when the download couldn't be started. */
    val onGet: suspend (String) -> Boolean = { false },
    val onStart: (fromDayOne: Boolean) -> Unit = {},
    val onShift: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onPlan: () -> Unit = {},
)

internal fun bibleName(id: String?): Int = when (id) {
    "gc-berean-standard-bible" -> R.string.study_bible_bsb
    "gc-king-james-bible" -> R.string.study_bible_kjv
    else -> R.string.study_bible_web
}

/** "Genesis 1", as the page, the card and the widget list it. */
internal fun Passage.label(): String = bible?.let { BibleRef.parse(it)?.label() } ?: target.orEmpty()

/** Home's card: today's passages and Done; with no plan, the way to choose one. */
@Composable
fun TodayCard(ui: StudyUi, actions: StudyActions, localOnly: Boolean = false) {
    Column(Modifier.fillMaxWidth().testTag("today-card")) {
        if (!ui.active) {
            Text(stringResource(R.string.study_choose_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp))
            Text(
                stringResource(R.string.study_choose_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            TextButton(onClick = actions.onPlan, modifier = Modifier.padding(horizontal = 4.dp).testTag("today-choose")) {
                Text(stringResource(R.string.study_choose))
            }
            return@Column
        }
        Column(Modifier.fillMaxWidth().clickable(onClick = actions.onPlan).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).testTag("today-header")) {
            Text(stringResource(R.string.study_home), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(ui.plan.title, style = MaterialTheme.typography.titleMedium)
            ui.day?.let { DayLine(ui, it) }
        }
        TodayBody(ui, actions, localOnly)
        if (ui.missed.isNotEmpty()) {
            TextButton(onClick = actions.onPlan, modifier = Modifier.padding(horizontal = 4.dp).testTag("today-missed")) {
                Text(stringResource(R.string.study_missed, ui.missed.size))
            }
        }
    }
}

@Composable
private fun DayLine(ui: StudyUi, day: PlanDay) {
    Text(
        stringResource(R.string.study_day, day.index + 1, ui.plan.units.size) + " · " + day.date.medium(),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The day's passages, the Bible to get if there is none, and Done. */
@Composable
private fun TodayBody(ui: StudyUi, actions: StudyActions, localOnly: Boolean) {
    if (ui.bible.missing) GetBible(ui.bible, actions, localOnly)
    val day = ui.day
    if (day == null) {
        Text(stringResource(R.string.study_catch_up), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        return
    }
    Passages(day.unit.passages, enabled = !ui.bible.missing, onOpen = actions.onOpen)
    if (ui.active) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (day.done) {
                Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.study_done_today), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { actions.onDone(day.unit.id, false) }, modifier = Modifier.testTag("today-undo")) { Text(stringResource(R.string.study_undo)) }
            } else {
                Button(onClick = { actions.onDone(day.unit.id, true) }, modifier = Modifier.testTag("today-done")) { Text(stringResource(R.string.study_done)) }
            }
        }
    }
}

@Composable
private fun Passages(passages: List<Passage>, enabled: Boolean, onOpen: (String) -> Unit) {
    var group = ""
    for (passage in passages) {
        if (passage.group != group) {
            group = passage.group
            val name = when (group) {
                "family" -> stringResource(R.string.study_family)
                "secret" -> stringResource(R.string.study_secret)
                else -> group
            }
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
        }
        val reference = passage.bible
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = enabled && reference != null) { reference?.let(onOpen) }
                .heightIn(min = 44.dp).padding(start = 16.dp, end = 12.dp)
                .testTag("passage-${reference.orEmpty()}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(passage.label(), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (enabled) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GetBible(bible: BibleNeed, actions: StudyActions, localOnly: Boolean) {
    val id = bible.getId ?: return
    var asked by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("study-get")) {
        Text(
            bible.getBytes?.let { stringResource(R.string.study_get_line_sized, bytesText(it)) } ?: stringResource(R.string.study_get_line),
            style = MaterialTheme.typography.bodyMedium,
        )
        when {
            asked -> {
                Text(stringResource(R.string.study_getting), style = MaterialTheme.typography.bodySmall)
                if (localOnly) Text(stringResource(R.string.study_local_only), style = MaterialTheme.typography.bodySmall)
            }
            else -> OutlinedButton(
                onClick = { scope.launch { asked = actions.onGet(id); failed = !asked } },
                modifier = Modifier.padding(top = 4.dp).testTag("study-get-button"),
            ) { Text(stringResource(R.string.study_get, stringResource(bibleName(id)))) }
        }
        if (failed) Text(stringResource(R.string.study_get_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

/** The plan's page: what it is and needs, starting it, today, and the days behind. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanScreen(ui: StudyUi?, actions: StudyActions, onBack: () -> Unit, localOnly: Boolean = false) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.study_home)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) } },
            )
        },
    ) { padding ->
        if (ui == null) return@Scaffold
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).testTag("plan-page")) {
            val plan = ui.plan
            val side = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            Text(plan.title, style = MaterialTheme.typography.headlineSmall, modifier = side)
            Text(stringResource(R.string.study_by, plan.author) + " · " + stringResource(R.string.study_length), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = side)
            Text(plan.throughLine, style = MaterialTheme.typography.bodyLarge, modifier = side)
            if (ui.bible.missing) {
                Text(stringResource(R.string.study_needs), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = side)
            } else {
                Text(stringResource(R.string.study_reading_from, ui.bible.useTitle), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = side)
                ui.bible.suggestId?.let { Text(stringResource(R.string.study_suggest, stringResource(bibleName(it))), style = MaterialTheme.typography.bodySmall, modifier = side) }
            }
            if (!ui.active) {
                Column(side.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { actions.onStart(false) }, modifier = Modifier.fillMaxWidth().testTag("plan-start")) { Text(stringResource(R.string.study_start)) }
                    OutlinedButton(onClick = { actions.onStart(true) }, modifier = Modifier.fillMaxWidth().testTag("plan-start-one")) { Text(stringResource(R.string.study_start_one)) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            ui.day?.let { day ->
                Column(side) {
                    Text(stringResource(R.string.study_home), style = MaterialTheme.typography.titleMedium)
                    DayLine(ui, day)
                }
            }
            TodayBody(ui, actions, localOnly)
            if (ui.missed.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(stringResource(R.string.study_missed_heading), style = MaterialTheme.typography.titleMedium, modifier = side)
                OutlinedButton(onClick = actions.onShift, modifier = side.testTag("plan-shift")) { Text(stringResource(R.string.study_shift)) }
                // The latest week; shifting is the way back from further.
                for (day in ui.missed.takeLast(7).asReversed()) {
                    Row(side.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(day.date.medium(), style = MaterialTheme.typography.labelLarge)
                            Text(day.unit.passages.joinToString(", ") { it.label() }, style = MaterialTheme.typography.bodySmall, color = quiet)
                        }
                        TextButton(onClick = { actions.onDone(day.unit.id, true) }) { Text(stringResource(R.string.study_done)) }
                    }
                }
                if (ui.missed.size > 7) Text(stringResource(R.string.study_missed_more, ui.missed.size - 7), style = MaterialTheme.typography.bodySmall, color = quiet, modifier = side)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.study_source, plan.source, plan.rights), style = MaterialTheme.typography.bodySmall, color = quiet, modifier = side)
            if (ui.active) {
                TextButton(onClick = actions.onStop, modifier = Modifier.padding(horizontal = 4.dp).testTag("plan-stop")) { Text(stringResource(R.string.study_stop)) }
                Text(stringResource(R.string.study_stop_note), style = MaterialTheme.typography.bodySmall, color = quiet, modifier = side)
            }
            Spacer(Modifier.padding(16.dp))
        }
    }
}
