package com.wangzan101.ultronpro.core.capability

import com.wangzan101.ultronpro.core.screen.uistate.ScreenFamily
import com.wangzan101.ultronpro.core.screen.uistate.Surface
import com.wangzan101.ultronpro.core.safety.guard.OffScreenGuard
import com.wangzan101.ultronpro.core.learn.knowledge.BundledScripts
import com.wangzan101.ultronpro.core.screen.observation.Look
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.serialization.json.JsonObject

/** Whether the ability can be used at this moment. */
sealed interface CapabilityStatus {
    data object Available : CapabilityStatus
    /** It works, but there are still some shortcomings (the operating environment is being prepared, and some functions are not available). */
    data class Degraded(val reason: String) : CapabilityStatus
    data class Unavailable(val reason: String) : CapabilityStatus
}

/**
 * What can be seen in each group of paragraphs when spelling system prompt words: the tool name and switch sent to the model for this task;
 * [screens] refers to the types of screens in the tools sent to the model in this task (mobile phones, web pages..., even if only the entrance is included).
 */
class PromptEnv(
    val offered: Set<String>, val inlineScreen: Boolean, val screens: Int = 1,
    /** Expanded abilities (including those that are not closed); null means all abilities are expanded. The ability to collect is not given to your own paragraphs. */
    val open: Set<String>? = null,
    /** The expanded screens in [screens]. */
    val openScreens: Int = screens,
) {
    /** Capability [id] has been expanded (or not closed). */
    fun isOpen(id: String): Boolean = open == null || id in open

    /**
     * A line created in a paragraph only when certain tools are available,Line First `<!-- needs: Toolname, … -->`:The tools are on the list of tools for this task.(Remove the tag.),
     * Otherwise, the entire line is omitted. Unmarked rows are left as is.
     */
    fun gate(text: String): String = text.lines().mapNotNull { line ->
        val m = NEEDS.find(line) ?: return@mapNotNull line
        val tools = m.groupValues[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tools.all { it in offered }) m.groupValues[1] + m.groupValues[3] else null
    }.joinToString("\n")

    private companion object {
        val NEEDS = Regex("^(\\s*)<!-- needs: ([a-z0-9_, ]+) -->\\s?(.*)$")
    }
}

/** A group of paragraphs in the system prompt words; one group for each ability, and the core itself. */
internal fun interface PromptSections {
    fun sections(env: PromptEnv): List<String>
}

/**
 * An ability (mobile phone, web page, sandbox...): own tools, paragraphs in system prompt words, screens and guards.
 * The core only knows capabilities through this interface; one instance per task, and the port is given during construction.
 */
internal interface Capability : PromptSections {
    val id: String

    fun status(): CapabilityStatus

    /** This group of tools will be expanded only after they are used (see [com.wangzan101.ultronpro.core.tool.ToolGroups]): only the entrance tools are available at the beginning; all the tools that are not collected are always there. */
    val folds: Boolean get() = false

    /** When port availability changes with external selection, the directory and execution are rechecked every time; normal capabilities still freeze the deployment directory. */
    val dynamicAvailability: Boolean get() = false

    /** If you click this time ([task]), this group will be expanded at the beginning (must be used); it will not be expanded by default. */
    fun preload(task: String): Boolean = false

    /** The user types his/her own words after the user ' s first sentence ([text]) has been removed from the description of the ability (such as the page description on the browser page); no such description returns in its original form. */
    fun userWords(text: String): String = text

    /** All tools that this capability may provide; whether this task can be used depends on the context of each tool. */
    fun tools(): List<AgentTool>

    /** The screen capability gives the appearance of its set of screen tools (also given when no port is connected). */
    val family: ScreenFamily? get() = null

    /** The screen connected to the port; null if not. The set of screen tools for this ability only works on it. */
    val surface: Surface? get() = null

    /** Given when skill scripts can be run. */
    val scripts: BundledScripts? get() = null

    /** Start of this task: Put the port and status to be used by the tool into the tool context. */
    fun onTaskStart(ctx: ToolContext) {}

    /** The end of this task (completed, failed, canceled): let go of things started during the task (background commands, etc.). */
    fun onTaskEnd(ctx: ToolContext) {}

    /** The user answered the question in the task (answered the follow-up question and handed over the takeover). */
    fun onUserAnswered(ctx: ToolContext) {}

    /**
     * To perform an external action (send, submit, see [com.wangzan101.ultronpro.core.action.OutwardPacing]) on the screen of this ability; [site] is the website or App where it is located.
     * After finishing, be sure to follow [onOutwardEnd]([done]: Done).
     */
    fun onOutwardStart(ctx: ToolContext, site: String) {}

    fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) {}

    /**
     * There is an action ([verb]) to be made on the screen of this ability to change the screen: stop for a while according to the rhythm of this ability (see [com.wangzan101.ultronpro.core.action.ActionExecutor],
     * Each step in a single step or a batch goes through here). [outward]: This step is an external action (send, submit). The default is non-stop.
     */
    suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced = Paced.NONE

    /** The action is completed ([result] is its result); [beforeWrite] stops and does not adjust what has not been done. */
    fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {}

    /** Guards for tools that do not move on the screen, one for each task; null if not. */
    fun guard(): OffScreenGuard? = null

    /**
     * Look at this power at the moment before checking it (without changing anything in the model); [withImage] is accompanied by a frame. There is no null.
     */
    suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = null
}

/**
 * The result of stopping according to the rhythm of the ability before changing the screen action: stopped [waitMs] (counted into the wait of this call), and lightly scrolled [idleScrolls] while staying (only entered the running record);
 * When [stop] is not null, this action will not be performed. It is the result of this call (the upper limit of the number of screens has been reached, and the user interrupted while staying).
 */
internal class Paced(val waitMs: Long = 0, val idleScrolls: Int = 0, val stop: ToolExecution? = null) {
    companion object {
        val NONE = Paced()
    }
}

/** The key to the power that goes into the context of the tool; the core doesn't know what's inside. */
class CapabilityKey<T : Any>(val name: String)
