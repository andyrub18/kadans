package app.kadans.ui.todos

import app.kadans.ui.BackButton
import app.kadans.ui.KadansField
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import app.kadans.ui.BigButton
import app.kadans.ui.CircleButton
import app.kadans.ui.KadansCard
import app.kadans.ui.LocalKadansColors
import app.kadans.ui.SectionHeader
import app.kadans.ui.Tag
import app.kadans.ui.WideWindow
import app.kadans.ui.shell.KadansIcons
import app.kadans.ui.softShadow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.kadans.ui.LinkedText
import app.kadans.api.model.OccurrenceStatus
import app.kadans.api.model.TodoOccurrenceResponse
import app.kadans.i18n.LocalStrings
import app.kadans.ui.LocalDates
import app.kadans.ui.ReadableList
import app.kadans.ui.pomodoro.PomodoroPreference
import app.kadans.ui.pomodoro.EndTimeDialog
import app.kadans.ui.pomodoro.SessionEnd
import kotlinx.coroutines.launch
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun TodoDetailScreen(
    todoId: String,
    onOpenPomodoro: (loop: Boolean, handsFree: Boolean, finishAt: kotlin.time.Instant?) -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    viewModel: TodoDetailViewModel = koinViewModel(key = "todo-$todoId") { parametersOf(todoId) },
) {
    val state by viewModel.state.collectAsState()
    val s = LocalStrings.current
    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(viewModel) { viewModel.deleted.collect { onBack() } }

    when (val current = state) {
        is TodoDetailUiState.Loading ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is TodoDetailUiState.Error ->
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.errorFor(current.code, current.message), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onBack) { Text(s.back) }
            }
        is TodoDetailUiState.Content -> Detail(current, viewModel, onOpenPomodoro, onEdit, onBack)
    }
}

@Composable
private fun Detail(
    content: TodoDetailUiState.Content,
    viewModel: TodoDetailViewModel,
    onOpenPomodoro: (loop: Boolean, handsFree: Boolean, finishAt: kotlin.time.Instant?) -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    var loop by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    val pomodoroPreference = koinInject<PomodoroPreference>()
    var handsFree by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(pomodoroPreference.handsFree) }
    // When a looping session ends by itself: null is the default, 12 hours after it starts.
    var endTime by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<kotlinx.datetime.LocalTime?>(null) }
    var choosingEnd by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var deleting by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var pickingTemplate by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var rescheduling by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<TodoOccurrenceResponse?>(null) }
    var noting by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<TodoOccurrenceResponse?>(null) }
    val zone = kotlinx.datetime.TimeZone.currentSystemDefault()

    // The screen's parts, put one under the other on a phone and in two columns in a wide window.
    val head: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BackButton(onBack)
            Spacer(Modifier.weight(1f))
            Tag(s.statusName(content.todo.status))
            Surface(
                onClick = onEdit,
                modifier = Modifier.softShadow(CircleShape, 8.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Text(s.editTodo, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 13.dp))
            }
        }
    }
    val about: LazyListScope.() -> Unit = {
        item(key = "title") { Text(content.todo.title, style = MaterialTheme.typography.headlineMedium) }
        if (content.todo.description.isNotBlank()) {
            // A link in it (a page shared to Kadans) opens from here.
            item(key = "description") {
                LinkedText(content.todo.description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content.todo.recurrenceRule?.let { rule ->
            item(key = "rule") {
                Row(
                    Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.extraSmall).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        if (rule.isOneTime) KadansIcons.Calendar else KadansIcons.Repeat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        RuleSummary.describe(rule, s, zone, clock = LocalDates.current.clock),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }
    }
    val focus: LazyListScope.() -> Unit = {
        item(key = "focus") {
            KadansCard(Modifier.fillMaxWidth().padding(top = 4.dp), padding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.cycleWord + ": " + (content.templates.firstOrNull { it.id == content.todo.pomodoroTemplateId }?.name
                            ?: s.cycleDefault),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    TextButton(onClick = { pickingTemplate = true }) { Text(s.change) }
                }
                if (!content.hasActiveRun) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Wraps rather than run under its switch on a narrow phone.
                        Text(s.repeatUntilFinish, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        androidx.compose.material3.Switch(checked = loop, onCheckedChange = { loop = it })
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.handsFree, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        androidx.compose.material3.Switch(
                            checked = handsFree,
                            onCheckedChange = {
                                handsFree = it
                                pomodoroPreference.handsFree = it // the next session on this device starts the same way
                            },
                        )
                    }
                    if (loop) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val now = kotlin.time.Clock.System.now()
                        val end = endTime?.let { SessionEnd.next(it, now, zone) } ?: (now + SessionEnd.DEFAULT)
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(SessionEnd.label(end, now, zone, s.pomodoro, clockFormat = LocalDates.current.clock), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    if (content.todo.recurrenceRule?.isOneTime == false) s.pomodoro.endHintRepeating else s.pomodoro.endHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { choosingEnd = true }) { Text(s.change) }
                        }
                        if (choosingEnd) {
                            EndTimeDialog(
                                initial = end.toLocalDateTime(zone).time,
                                onPick = { picked ->
                                    endTime = picked
                                    choosingEnd = false
                                },
                                onDismiss = { choosingEnd = false },
                            )
                        }
                    }
                }
                BigButton(
                    if (content.hasActiveRun) s.openFocus else s.startFocus,
                    onClick = {
                        val end = endTime?.takeIf { loop }?.let { SessionEnd.next(it, kotlin.time.Clock.System.now(), zone) }
                        onOpenPomodoro(loop, handsFree, end)
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    icon = KadansIcons.Focus,
                )
            }
        }
        if (content.actionError != null || content.actionErrorCode != null) {
            item(key = "error") { Text(s.errorFor(content.actionErrorCode, content.actionError), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
    val occurrences: LazyListScope.() -> Unit = {
        item(key = "occurrences") {
            SectionHeader(
                if (content.showHistory) s.history else s.pendingOccurrences,
                action = if (content.showHistory) s.showPending else s.showHistory,
                onAction = viewModel::toggleHistory,
            )
        }
        if (content.occurrences.isEmpty()) {
            item(key = "none") { Text(s.nothingHere, style = MaterialTheme.typography.bodyMedium) }
        }
        items(content.occurrences, key = { it.id ?: it.scheduledAt.toString() }) { occurrence ->
            OccurrenceRow(occurrence, viewModel, onMove = { rescheduling = it }, onNote = { noting = it })
        }
    }
    val rest: LazyListScope.() -> Unit = {
        if (content.runs.isNotEmpty()) {
            item(key = "runs") { SectionHeader(s.focusStats.focusSessions, Modifier.padding(top = 4.dp)) }
            items(content.runs, key = { "run-" + it.id }) { run ->
                val laps = app.kadans.ui.stats.StatsViewModel.lapsOf(run)
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            LocalDates.current.moment(run.startedAt, zone) +
                                (if (laps > 1) " · ×$laps" else ""),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            s.focusStats.runStatusName(run.status) + " · " + s.focus + " " +
                                app.kadans.ui.stats.StatsViewModel.formatMinutes(app.kadans.ui.stats.StatsViewModel.focusMinutesOf(run)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (content.todo.status.name == "Scheduled" || content.todo.status.name == "Started") {
            item(key = "cancel") {
                TextButton(onClick = viewModel::cancelTodo, modifier = Modifier.fillMaxWidth()) {
                    Text(s.cancelThisTodo, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        item(key = "delete") {
            TextButton(onClick = { deleting = true }, modifier = Modifier.fillMaxWidth()) {
                Text(s.deletion.deleteTodo, color = MaterialTheme.colorScheme.error)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= WideWindow) {
            // A computer: the todo and its cycle on the left, its times on the right, each scrolling by itself.
            val side = maxOf(32.dp, (maxWidth - 1080.dp) / 2)
            Column(Modifier.fillMaxSize().padding(start = side, end = side, top = 20.dp)) {
                head()
                Row(Modifier.fillMaxSize().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        about()
                        focus()
                        rest()
                    }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        occurrences()
                    }
                }
            }
        } else {
            // A readable width, in the middle of the window: never a row of toggles at the far right.
            ReadableList(Modifier.fillMaxSize(), readable = 560.dp) { padding ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = padding,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "head") { head() }
                    about()
                    focus()
                    occurrences()
                    rest()
                }
            }
        }
    }

    if (deleting) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(s.deletion.deleteTodoTitle) },
            text = { Text(s.deletion.deleteTodoText) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    viewModel.deleteTodo()
                }) { Text(s.deletion.deleteTodo, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(s.cancel) } },
        )
    }

    if (pickingTemplate) {
        TemplatePickerDialog(
            content = content,
            onPick = { templateId -> viewModel.attachTemplate(templateId); pickingTemplate = false },
            onDismiss = { pickingTemplate = false },
        )
    }

    noting?.let { occurrence ->
        val id = occurrence.id ?: return@let
        NoteDialog(occurrence, save = { note -> viewModel.saveNote(id, note) }, onDone = { noting = null })
    }

    rescheduling?.let { occurrence ->
        RescheduleDialog(
            occurrence = occurrence,
            onConfirm = { newDate, reason ->
                occurrence.id?.let { viewModel.rescheduleOccurrence(it, newDate, reason) }
                rescheduling = null
            },
            onDismiss = { rescheduling = null },
        )
    }
}

@Composable
private fun OccurrenceRow(
    occurrence: TodoOccurrenceResponse,
    viewModel: TodoDetailViewModel,
    onMove: (TodoOccurrenceResponse) -> Unit,
    onNote: (TodoOccurrenceResponse) -> Unit,
) {
    val s = LocalStrings.current
    val k = LocalKadansColors.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    LocalDates.current.moment(occurrence.scheduledAt, kotlinx.datetime.TimeZone.currentSystemDefault()),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                // Waiting, done or dropped: said by the word and by its colour.
                val word = s.occurrenceStatusName(occurrence.status) + if (occurrence.isRescheduled) " · " + s.moved else ""
                when (occurrence.status) {
                    OccurrenceStatus.Pending -> Tag(word, container = k.waiting, content = k.onWaiting)
                    OccurrenceStatus.Completed ->
                        Tag(word, container = MaterialTheme.colorScheme.tertiaryContainer, content = MaterialTheme.colorScheme.onTertiaryContainer)
                    else -> Tag(word, container = MaterialTheme.colorScheme.surfaceVariant, content = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // The note on this time, "how it went": under it, in the history too.
            occurrence.remarks?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            // A computed one beyond the horizon (no id) has nothing to act on yet.
            if (occurrence.id != null) {
                FlowRow(Modifier.offset(x = (-12).dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (occurrence.status == OccurrenceStatus.Pending) {
                        TextButton(
                            onClick = { viewModel.completeOccurrence(occurrence.id) },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.tertiary),
                        ) {
                            Icon(KadansIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(s.complete)
                        }
                        TextButton(onClick = { viewModel.cancelOccurrence(occurrence.id) }) { Text(s.skip) }
                        TextButton(onClick = { onMove(occurrence) }) { Text(s.move) }
                    }
                    TextButton(onClick = { onNote(occurrence) }) { Text(if (occurrence.remarks == null) s.notes.add else s.notes.edit) }
                }
            }
        }
    }
}

/**
 * The note on one occurrence: written, changed or removed. It stays open until the server has it, keeping the text
 * when it could not be saved (offline): a few lines of "how it went" are not typed twice.
 */
@Composable
private fun NoteDialog(
    occurrence: TodoOccurrenceResponse,
    save: suspend (String?) -> NoteFailure?,
    onDone: () -> Unit,
) {
    val s = LocalStrings.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(occurrence.remarks.orEmpty()) }
    var saving by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var failure by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<NoteFailure?>(null) }
    val tooLong = text.trim().length > app.kadans.api.TodosApi.NOTE_LENGTH
    fun send(note: String?) {
        saving = true
        failure = null
        scope.launch {
            failure = save(note)
            saving = false
            if (failure == null) onDone()
        }
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!saving) onDone() },
        title = { Text(s.notes.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    LocalDates.current.moment(occurrence.scheduledAt, kotlinx.datetime.TimeZone.currentSystemDefault()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                KadansField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(s.notes.placeholder) },
                    minLines = 3,
                    maxLines = 8,
                    isError = tooLong,
                    supportingText = if (tooLong) ({ Text(s.notes.tooLong) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                failure?.let {
                    Text(s.errorFor(it.code, it.message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { send(text) }, enabled = !saving && !tooLong && text.trim() != occurrence.remarks.orEmpty()) { Text(s.save) }
        },
        dismissButton = {
            Row {
                if (occurrence.remarks != null) {
                    TextButton(onClick = { send(null) }, enabled = !saving) { Text(s.notes.remove, color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDone, enabled = !saving) { Text(s.cancel) }
            }
        },
    )
}

@Composable
private fun RescheduleDialog(
    occurrence: TodoOccurrenceResponse,
    onConfirm: (kotlin.time.Instant, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    val timeZone = kotlinx.datetime.TimeZone.currentSystemDefault()
    val initial = occurrence.scheduledAt.toLocalDateTime(timeZone)
    var date by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initial.date) }
    var time by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initial.time) }
    var reason by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var pickingDate by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var pickingTime by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.rescheduleTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                app.kadans.ui.PickerField(
                    value = LocalDates.current.short(date, app.kadans.ui.Dates.today(timeZone)),
                    label = s.dueDate,
                    kind = app.kadans.ui.PickerKind.Date,
                    onPick = { pickingDate = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                app.kadans.ui.PickerField(
                    value = LocalDates.current.time(time),
                    label = s.timeLabel,
                    kind = app.kadans.ui.PickerKind.Time,
                    onPick = { pickingTime = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                KadansField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text(s.reasonOptional) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val instant = kotlinx.datetime.LocalDateTime(date, time).toInstant(timeZone)
                onConfirm(instant, reason.ifBlank { null })
            }) { Text(s.ok) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )

    if (pickingDate) {
        val pickerState = androidx.compose.material3.rememberDatePickerState()
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        date = kotlinx.datetime.LocalDate.fromEpochDays((millis / 86_400_000L).toInt())
                    }
                    pickingDate = false
                }) { Text(s.ok) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(s.cancel) } },
        ) { androidx.compose.material3.DatePicker(state = pickerState) }
    }

    if (pickingTime) {
        val timeState = androidx.compose.material3.rememberTimePickerState(
            initialHour = time.hour, initialMinute = time.minute, is24Hour = !LocalDates.current.twelveHour,
        )
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pickingTime = false },
            confirmButton = {
                TextButton(onClick = {
                    time = kotlinx.datetime.LocalTime(timeState.hour, timeState.minute)
                    pickingTime = false
                }) { Text(s.ok) }
            },
            dismissButton = { TextButton(onClick = { pickingTime = false }) { Text(s.cancel) } },
            text = { androidx.compose.material3.TimePicker(state = timeState) },
        )
    }
}

@Composable
private fun TemplatePickerDialog(
    content: TodoDetailUiState.Content,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.close) } },
        title = { Text(s.cycleDialogTitle) },
        text = {
            // However many cycles there are: the list scrolls inside the dialog instead of running off the screen.
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                TextButton(onClick = { onPick(null) }) { Text(s.cycleNone) }
                content.templates.forEach { template ->
                    TextButton(onClick = { onPick(template.id) }) { Text(template.name) }
                }
            }
        },
    )
}
