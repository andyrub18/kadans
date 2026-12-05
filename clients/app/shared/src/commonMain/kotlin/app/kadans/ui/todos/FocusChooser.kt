package app.kadans.ui.todos

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.kadans.api.model.PomodoroTemplateResponse
import app.kadans.i18n.LocalStrings
import app.kadans.ui.ChoiceChip
import app.kadans.ui.Choices
import app.kadans.ui.FieldGroup
import app.kadans.ui.SwitchCard
import app.kadans.ui.pomodoro.DefaultCycle

/**
 * Whether a todo is worked on in focus sessions, and with which cycle: the create and edit forms, so nobody has to find
 * the todo's page after saving to give it one (a closed tester did not). On, the todo has a cycle from the start and its
 * reminder offers "Start focus" instead of "Done".
 *
 * [selected]: the cycle shown as chosen ([CreateTodoUiState.shownCycleId]). With no [cycles] and none selected, the
 * chip is the classic cycle, which "Create" or "Save" makes ([DefaultCycle]); a selected cycle the list could not show
 * (it did not load) shows no chip and stays as it is.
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
        if (cycles.isNotEmpty() || selected == null) {
            FieldGroup(s.cycleWord) {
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
