package com.wangzan101.ultronpro.core.frontdesk

/** Front desk task board: List the tasks assigned in this conversation into several lines, and place each round into the front desk's context. The front desk can read and say it, no need to check it yourself. */
object DeskBoard {
    /** One line per task: number, title, status (listed as rank when queuing), progress; Null when there are no tasks. */
    fun render(views: List<DeskTaskView>): String? = views.takeIf { it.isNotEmpty() }?.joinToString("\n") { view ->
        val state = when (view.state) {
            DeskTaskPhase.Queued -> view.position?.let { "queued (position $it)" } ?: "queued"
            else -> word(view.state)
        }
        listOfNotNull("- task_id ${view.taskId}", view.title, state, progress(view), need(view.need)).joinToString(" · ")
    }

    /** Listing the user's tasks in full text (problems, tasks to take over, prerequisites to be handled first; If options are present, add options). */
    private fun need(need: DeskNeed?): String? {
        val prompt = need?.prompt ?: return null
        val options = need.options?.takeIf { it.isNotEmpty() }?.joinToString(" | ", " (options: ", ")").orEmpty()
        return "waiting on the user for: $prompt$options"
    }

    /**
     * Make a list of every step you have taken (the old ones first, not a single step lost); Other states list only the current sentence.
     * The task board is a note at the end of each request and does not go into the dialogue history, so it is given throughout the entire process, not by clicking "last time you saw it," only the new one.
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
