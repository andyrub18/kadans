package app.kadans.ui.pomodoro

import app.kadans.api.KadansApi
import app.kadans.api.model.CreatePomodoroTemplate
import app.kadans.api.model.PomodoroTemplateResponse
import app.kadans.ui.templates.TemplateEditorState

/**
 * The cycle a todo gets when the person picked none: their newest one (the server lists the newest first), else the
 * classic pomodoro, made for them. A focus session started on a todo without a cycle and the forms' "Work on it in
 * focus sessions" both take it, so the cycle the forms show first is the one a session would have used.
 */
internal object DefaultCycle {
    /** A cycle's name is the person's own data, kept as written: this one reads the same in every language. */
    const val NAME = "Pomodoro 4×25"

    /** The real pomodoro: four 25-minute focuses with short breaks, the last break long. A session's loop repeats it. */
    fun request() = CreatePomodoroTemplate(
        NAME,
        TemplateEditorState.classicCycle(focus = 25, shortBreak = 5, rounds = 4, longBreak = 30),
    )

    /** The cycle to use: the first of [known] (the cycles already loaded), else asked of the server, else made. */
    suspend fun of(api: KadansApi, known: List<PomodoroTemplateResponse> = emptyList()): PomodoroTemplateResponse =
        known.firstOrNull() ?: api.pomodoro.templates().firstOrNull() ?: api.pomodoro.createTemplate(request())
}
