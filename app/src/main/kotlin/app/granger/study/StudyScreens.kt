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
import androidx.compose.ui.res.pluralStringResource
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
    /** The list of plans. */
    val onPlans: () -> Unit = {},
    /** Opens a reading of a book's chapters. */
    val onRead: (Passage) -> Unit = {},
)

internal fun bibleName(id: String?): Int = when (id) {
    "gc-berean-standard-bible" -> R.string.study_bible_bsb
    "gc-king-james-bible" -> R.string.study_bible_kjv
    else -> R.string.study_bible_web
}

/** "Genesis 1" or "Book 1, chapter 8", as the page, the card and the widget list it. */
internal fun Passage.label(): String =
    bible?.let { BibleRef.parse(it)?.label() } ?: target?.let { ChapterRef.parse(it)?.label() ?: it }.orEmpty()

/** Home's card: the reading that is next and Done; with no plan, the way to choose one. */
@Composable
fun TodayCard(ui: StudyUi, actions: StudyActions, localOnly: Boolean = false) {
    Column(Modifier.fillMaxWidth().testTag("today-card")) {
        if (!ui.active) {
            Text(stringResource(R.string.study_choose_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp))
            Text(
                stringResource(R.string.study_choose_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            TextButton(onClick = actions.onPlans, modifier = Modifier.padding(horizontal = 4.dp).testTag("today-choose")) {
                Text(stringResource(R.string.study_choose))
            }
            return@Column
        }
        Column(Modifier.fillMaxWidth().clickable(onClick = actions.onPlan).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).testTag("today-header")) {
            Text(stringResource(homeHeading(ui.plan.sequence)), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(ui.plan.title, style = MaterialTheme.typography.titleMedium)
            ui.day?.let { DayLine(ui, it) }
        }
        TodayBody(ui, actions, localOnly, questions = false)
        if (ui.missed.isNotEmpty()) {
            TextButton(onClick = actions.onPlan, modifier = Modifier.padding(horizontal = 4.dp).testTag("today-missed")) {
                Text(stringResource(R.string.study_missed, ui.missed.size))
            }
        }
    }
}

internal fun homeHeading(sequence: Boolean): Int = if (sequence) R.string.study_home_pace else R.string.study_home

internal fun unitCount(unit: String): Int = if (unit == StudyPlan.WEEK) R.string.study_week else R.string.study_session

@Composable
private fun DayLine(ui: StudyUi, day: PlanDay) {
    val text = if (ui.plan.sequence) {
        stringResource(unitCount(ui.plan.unit), day.index + 1, ui.plan.units.size) + " · " + day.unit.title
    } else {
        stringResource(R.string.study_day, day.index + 1, ui.plan.units.size) + " · " + day.date.medium()
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What a unit is for, and what to say plainly before reading it. */
@Composable
private fun UnitNotes(unit: PlanUnit) {
    if (unit.note.isNotEmpty()) {
        Text(unit.note, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    if (unit.care.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("unit-care")) {
            Text(stringResource(R.string.study_care), style = MaterialTheme.typography.labelLarge)
            unit.care.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp)) }
        }
    }
}

@Composable
private fun UnitQuestions(unit: PlanUnit) {
    if (unit.questions.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("unit-questions")) {
        Text(stringResource(R.string.study_questions), style = MaterialTheme.typography.labelLarge)
        unit.questions.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/** The unit's passages, the Bible to get if there is none, and Done. */
@Composable
private fun TodayBody(ui: StudyUi, actions: StudyActions, localOnly: Boolean, questions: Boolean) {
    if (ui.bible.missing) GetBible(ui.bible, actions, localOnly)
    GetBooks(ui.books.filter { it.missing }, actions, localOnly)
    val day = ui.day
    if (day == null) {
        Text(
            stringResource(if (ui.plan.sequence) R.string.study_finished else R.string.study_catch_up),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LastDone(ui, actions)
        return
    }
    UnitNotes(day.unit)
    Passages(ui, day.unit.passages, actions)
    if (questions) UnitQuestions(day.unit)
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
        LastDone(ui, actions)
    }
}

/** A sequence moves on at once, so the unit just marked stays one tap from undone for the rest of the day. */
@Composable
private fun LastDone(ui: StudyUi, actions: StudyActions) {
    val progress = ui.progress ?: return
    if (!ui.plan.sequence) return
    val last = PlanEngine.lastDone(ui.plan, progress)?.takeIf { progress.done[it.id] == ui.today.epochDay } ?: return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.study_done_unit, last.title), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = { actions.onDone(last.id, false) }, modifier = Modifier.testTag("today-undo")) { Text(stringResource(R.string.study_undo)) }
    }
}

@Composable
private fun Passages(ui: StudyUi, passages: List<Passage>, actions: StudyActions) {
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
        val enabled = ui.ready(passage)
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = enabled) { if (reference != null) actions.onOpen(reference) else actions.onRead(passage) }
                .heightIn(min = 44.dp).padding(start = 16.dp, end = 12.dp)
                .testTag("passage-${reference ?: "${passage.book}:${passage.target}"}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(passage.label(), style = MaterialTheme.typography.bodyLarge)
                if (passage.until.isNotEmpty()) {
                    Text(
                        stringResource(R.string.study_stop_before, passage.until),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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

/** The plan's books that aren't on the phone, all got with one tap. */
@Composable
private fun GetBooks(missing: List<BookNeed>, actions: StudyActions, localOnly: Boolean) {
    if (missing.isEmpty()) return
    var asked by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("study-get-books")) {
        val titles = missing.joinToString("; ") { it.title }
        val sizes = missing.mapNotNull { it.getBytes }
        Text(
            if (sizes.size == missing.size) stringResource(R.string.study_get_books_line_sized, titles, bytesText(sizes.sum()))
            else stringResource(R.string.study_get_books_line, titles),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (asked) {
            Text(stringResource(R.string.study_getting), style = MaterialTheme.typography.bodySmall)
            if (localOnly) Text(stringResource(R.string.study_local_only), style = MaterialTheme.typography.bodySmall)
        } else {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        // Every one is asked for, even after one fails.
                        asked = missing.mapNotNull { it.getId }.map { actions.onGet(it) }.all { it }
                        failed = !asked
                    }
                },
                modifier = Modifier.padding(top = 4.dp).testTag("study-get-books-button"),
            ) { Text(pluralStringResource(R.plurals.study_get_books, missing.size)) }
        }
        if (failed) Text(stringResource(R.string.study_get_books_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

/** "365 days", "8 weeks", "6 sessions". */
@Composable
private fun planLength(plan: StudyPlan): String = when {
    !plan.sequence -> stringResource(R.string.study_length)
    plan.unit == StudyPlan.WEEK -> pluralStringResource(R.plurals.study_weeks, plan.units.size, plan.units.size)
    else -> pluralStringResource(R.plurals.study_sessions, plan.units.size, plan.units.size)
}

/** Every bundled plan; a tap opens its page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlansScreen(plans: List<StudyPlan>, activeId: String?, onPick: (String) -> Unit, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.study_plans_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).testTag("plans-page")) {
            for (plan in plans) {
                Column(Modifier.fillMaxWidth().clickable { onPick(plan.id) }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("plan-row-${plan.id}")) {
                    Text(plan.title, style = MaterialTheme.typography.titleMedium)
                    val length = planLength(plan)
                    Text(
                        if (plan.id == activeId) stringResource(R.string.study_reading_now) + " · " + length else length,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    )
                    Text(plan.throughLine, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
    }
}

/** A sequence's units, each opening to its passages, notes and questions. */
@Composable
private fun AllUnits(ui: StudyUi, actions: StudyActions) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val done = (ui.progress ?: ui.kept)?.done.orEmpty()
    Text(
        stringResource(if (ui.plan.unit == StudyPlan.WEEK) R.string.study_all_weeks else R.string.study_all_sessions),
        style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    ui.plan.units.forEachIndexed { index, unit ->
        Row(
            Modifier.fillMaxWidth().clickable { open = unit.id.takeIf { it != open } }
                .heightIn(min = 48.dp).padding(horizontal = 16.dp).testTag("unit-${unit.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${index + 1}. ${unit.title}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (unit.id in done) Icon(Icons.Filled.CheckCircle, stringResource(R.string.study_done), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
        if (open == unit.id) {
            UnitNotes(unit)
            Passages(ui, unit.passages, actions)
            UnitQuestions(unit)
            if (ui.active) {
                val marked = unit.id in done
                TextButton(onClick = { actions.onDone(unit.id, !marked) }, modifier = Modifier.padding(horizontal = 4.dp).testTag("unit-mark")) {
                    Text(stringResource(if (marked) R.string.study_undo else R.string.study_done))
                }
            }
        }
    }
}

/** The plan's page: what it is and needs, starting it, the reading that is next, and the days behind. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanScreen(ui: StudyUi?, actions: StudyActions, onBack: () -> Unit, localOnly: Boolean = false) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(homeHeading(ui?.plan?.sequence == true))) },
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
            val credit = plan.credit.ifEmpty { stringResource(R.string.study_by, plan.author) }
            Text(credit + " · " + planLength(plan), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = side)
            Text(plan.throughLine, style = MaterialTheme.typography.bodyLarge, modifier = side)
            val books = plan.requirements.filter { it.kind == Requirement.BOOK }
            if (books.isNotEmpty() && (ui.bible.missing || ui.books.any { it.missing })) {
                Text(stringResource(R.string.study_needs_books, books.joinToString("; ") { it.title }), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = side)
            } else if (ui.bible.missing) {
                Text(stringResource(R.string.study_needs), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = side)
            } else {
                Text(stringResource(R.string.study_reading_from, ui.bible.useTitle), style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = side)
                ui.bible.suggestId?.let { Text(stringResource(R.string.study_suggest, stringResource(bibleName(it))), style = MaterialTheme.typography.bodySmall, modifier = side) }
            }
            if (!ui.active) {
                Column(side.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val begun = plan.sequence && ui.kept?.done?.isNotEmpty() == true
                    val first = when {
                        !plan.sequence -> R.string.study_start
                        begun -> R.string.study_resume
                        else -> R.string.study_start_pace
                    }
                    Button(onClick = { actions.onStart(false) }, modifier = Modifier.fillMaxWidth().testTag("plan-start")) { Text(stringResource(first)) }
                    if (!plan.sequence || begun) {
                        OutlinedButton(onClick = { actions.onStart(true) }, modifier = Modifier.fillMaxWidth().testTag("plan-start-one")) {
                            Text(stringResource(if (plan.sequence) R.string.study_restart else R.string.study_start_one))
                        }
                    }
                }
            } else if (plan.sequence && ui.day == null) {
                OutlinedButton(onClick = { actions.onStart(true) }, modifier = side.testTag("plan-restart")) { Text(stringResource(R.string.study_restart)) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            ui.day?.let { day ->
                Column(side) {
                    if (!plan.sequence) Text(stringResource(R.string.study_home), style = MaterialTheme.typography.titleMedium)
                    DayLine(ui, day)
                }
            }
            TodayBody(ui, actions, localOnly, questions = true)
            if (plan.sequence) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                AllUnits(ui, actions)
            }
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
            if (plan.source.isNotEmpty()) {
                Text(stringResource(R.string.study_source, plan.source, plan.rights), style = MaterialTheme.typography.bodySmall, color = quiet, modifier = side)
            }
            TextButton(onClick = actions.onPlans, modifier = Modifier.padding(horizontal = 4.dp).testTag("plan-all")) { Text(stringResource(R.string.study_all_plans)) }
            if (ui.active) {
                TextButton(onClick = actions.onStop, modifier = Modifier.padding(horizontal = 4.dp).testTag("plan-stop")) { Text(stringResource(R.string.study_stop)) }
                Text(stringResource(R.string.study_stop_note), style = MaterialTheme.typography.bodySmall, color = quiet, modifier = side)
            }
            Spacer(Modifier.padding(16.dp))
        }
    }
}
