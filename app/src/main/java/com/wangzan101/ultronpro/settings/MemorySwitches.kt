package com.wangzan101.ultronpro.settings

/**
 * Whether memory and learning can be activated during a single run. On the user's end, there is no switch: memory keeps in use, keeps remembering, keeps learning skills and app knowledge, keeps recording task summaries,
 * ULTRON-PRO does not accept what they themselves summarize; Only guest mode and reviews are turned off one by one (see `RunPrepStages`).
 * Previously saved `memory_settings.json` will no longer be read, and closed ones will also be opened.
 */
data class MemorySwitches(
    /** Off = No retrieval, no injection, no extraction, no memory tools provided. */
    val useMemory: Boolean = true,
    /** After completing the task, it automatically organizes memories from the user's original words. */
    val autoRemember: Boolean = true,
    /** Learn skills and app knowledge from completed tasks. */
    val learnSkills: Boolean = true,
    /** At the end of the task, record a cross-session summary for retrieval of similar tasks next time; Closing it means neither recording nor providing a search tool. */
    val rememberTasks: Boolean = true,
) {
    val taskMemoryEnabled: Boolean get() = useMemory && rememberTasks
}
