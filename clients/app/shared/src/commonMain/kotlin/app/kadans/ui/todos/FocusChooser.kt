package app.kadans.ui.todos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import app.kadans.api.model.PomodoroTemplateResponse
import app.kadans.i18n.LocalStrings
import app.kadans.ui.ChoiceChip
import app.kadans.ui.Choices
import app.kadans.ui.FieldGroup
import app.kadans.ui.PickerField
import app.kadans.ui.PickerKind
import app.kadans.ui.SwitchCard
import app.kadans.ui.pomodoro.DefaultCycle

/**
 * Whether a todo is worked on in focus sessions, and with which cycle: the create and edit forms, so nobody has to find
 * the todo's page after saving to give it one (a closed tester did not). On, the todo has a cycle from the start and its
 * reminder offers "Start focus" instead of "Done".
 *
 * [selected]: the cycle shown as chosen ([CreateTodoUiState.shownCycleId]). With no [cycles] and none selected, the
 * chip is the classic cycle, which "Create" or "Save" makes ([DefaultCycle]); a selected cycle the list could not show
 * (it did not load) shows no chip and stays as it is. A few cycles are pills, all in sight; more than
 * [FocusChooser.PILLS_AT_MOST] are one field that opens their list, which scrolls.
 */
@Composable
internal fun FocusChooser(
    on: Boolean,
    cycles: List<PomodoroTemplateResponse>,
    selected: String?,
    onToggle: (Boolean) -> Unit,
    onSelect: (String) -> Unit,
) {
    val s = LocalStrings.current
    SwitchCard(s.todoForm.focusSessions, on, onChange = onToggle) {
        when {
            FocusChooser.asList(cycles) -> CycleList(cycles, selected, onSelect)
            cycles.isNotEmpty() || selected == null -> FieldGroup(s.cycleWord) {
                Choices {
                    if (cycles.isEmpty()) {
                        ChoiceChip(selected = true, onClick = {}, label = { Text(DefaultCycle.NAME) }, onCard = true)
                    }
                    cycles.forEach { cycle ->
                        ChoiceChip(
                            selected = cycle.id == selected,
                            onClick = { onSelect(cycle.id) },
                            label = { Text(cycle.name) },
                            onCard = true,
                        )
                    }
                }
            }
        }
        Text(s.todoForm.focusHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Many cycles: the one chosen in a field, the others in the list it opens (newest first, as the server gives them). */
@Composable
private fun CycleList(cycles: List<PomodoroTemplateResponse>, selected: String?, onSelect: (String) -> Unit) {
    val s = LocalStrings.current
    var open by remember { mutableStateOf(false) }
    Box {
        PickerField(
            value = cycles.firstOrNull { it.id == selected }?.name.orEmpty(),
            label = s.cycleWord,
            kind = PickerKind.List,
            onPick = { open = true },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            cycles.forEach { cycle ->
                DropdownMenuItem(
                    text = { Text(cycle.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        open = false
                        onSelect(cycle.id)
                    },
                )
            }
        }
    }
}

internal object FocusChooser {
    /** Five pills fit two lines of a phone; beyond, a list keeps the form short however many cycles there are. */
    const val PILLS_AT_MOST = 5

    fun asList(cycles: List<PomodoroTemplateResponse>): Boolean = cycles.size > PILLS_AT_MOST
}
