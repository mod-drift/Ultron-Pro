package com.wangzan101.ultronpro.settings

/**
 * Memory and learning cannot be enabled in one run. There is no switch on the user side: the memory is always used, always memorized, always learning skills and App knowledge, and always memorizing task summaries.
 * ULTRON-PRO does not accept self-generated results; only guest mode and evaluation can be turned off on a case-by-case basis (see `RunPrepStages`).
 * The previously saved `memory_settings.json` is no longer read, and the ones that have been turned off are also turned on.
 */
data class MemorySwitches(
    /** Off = No retrieval, no injection, no extraction, no memory facility. */
    val useMemory: Boolean = true,
    /** The memory is automatically collated from the user's original language after the task has ended. */
    val autoRemember: Boolean = true,
    /** Learn skills and App knowledge from completed tasks. */
    val learnSkills: Boolean = true,
    /** At the end of the task, a cross-session summary will be recorded for retrieval for the next similar task; if turned off, it will neither be remembered nor provide retrieval tools. */
    val rememberTasks: Boolean = true,
) {
    val taskMemoryEnabled: Boolean get() = useMemory && rememberTasks
}
