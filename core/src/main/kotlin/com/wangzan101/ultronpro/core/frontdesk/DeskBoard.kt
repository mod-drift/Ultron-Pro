package com.wangzan101.ultronpro.core.frontdesk

/** Task board at the front desk: List the tasks assigned in this conversation into a few lines, and put them into the context of the front desk for each round. The front desk will look at them and say it, without having to check it yourself. */
object DeskBoard {
    /** One line for each task: number, title, status (with the ranking when queuing), progress; null when there is no task. */
    fun render(views: List<DeskTaskView>): String? = views.takeIf { it.isNotEmpty() }?.joinToString("\n") { view ->
        val state = when (view.state) {
            DeskTaskPhase.Queued -> view.position?.let { "queued (position $it)" } ?: "queued"
            else -> word(view.state)
        }
        listOfNotNull("- task_id ${view.taskId}", view.title, state, progress(view), need(view.need)).joinToString(" · ")
    }

    /** The thing to wait for the user is as listed in the original text (problem, what needs to be done, and the prerequisite for doing it first; when options are included, the options are included). */
    private fun need(need: DeskNeed?): String? {
        val prompt = need?.prompt ?: return null
        val options = need.options?.takeIf { it.isNotEmpty() }?.joinToString(" | ", " (options: ", ")").orEmpty()
        return "waiting on the user for: $prompt$options"
    }

    /**
     * List every step you have taken while you are working on it (the old one first, don’t lose a step); for the rest of the status, just list the current sentence.
     * The taskboard is a note at the end of each request, not a conversational history, so it is given every time the whole journey, instead of "where we saw last" it is new.
     */
    private fun progress(view: DeskTaskView): String? = when (view.state) {
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> view.steps.takeIf { it.isNotEmpty() }?.joinToString(" → ") { it.text } ?: view.line
        else -> view.line
    }

    private fun word(phase: DeskTaskPhase): String = when (phase) {
        DeskTaskPhase.Running -> "running"
        DeskTaskPhase.Queued -> "queued"
        DeskTaskPhase.NeedsYou -> "needs_you"
        DeskTaskPhase.Done -> "done"
        DeskTaskPhase.Failed -> "failed"
        DeskTaskPhase.Cancelled -> "cancelled"
    }
}
