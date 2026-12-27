package com.wangzan101.ultronpro.core.learn.knowledge

/** Can a script in the knowledge or skill directory run at this moment? When unable to run, [reason] write the reason. */
data class ScriptState(val file: String, val runnable: Boolean, val reason: String?)

/** The ability to run built-in scripts is entrusted to knowledge_read, skill_read, and reference notes. */
interface BundledScripts {
    /** This task provides tools for running scripts (the runtime environment may still be in preparation). */
    fun offered(): Boolean

    /** When the runtime environment is ready, first verify the skill directory to the packaged version and return true; Not ready to be false. */
    suspend fun ready(): Boolean

    /** [skillDir] The script in the list and whether it can run at this moment. */
    fun scripts(skillDir: String): List<ScriptState>
}
