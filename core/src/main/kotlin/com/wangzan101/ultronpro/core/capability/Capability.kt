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

/** Can the ability be used at this moment? */
sealed interface CapabilityStatus {
    data object Available : CapabilityStatus
    /** It works, but still lacks something (runtime environment is still in preparation, some features are missing). */
    data class Degraded(val reason: String) : CapabilityStatus
    data class Unavailable(val reason: String) : CapabilityStatus
}

/**
 * When composing system prompts, each group of paragraphs can see the following: the tool name and switch assigned to the model in this task;
 * [screens] This is how many types of screens (phone, web...... are included in the tools assigned to the model in this task; the ones only shown as entry points count).
 */
class PromptEnv(
    val offered: Set<String>, val inlineScreen: Boolean, val screens: Int = 1,
    /** Expanded abilities (including those not collected); null means when everything is expanded. The ability to hold back does not give itself passages. */
    val open: Set<String>? = null,
    /** [screens] The screens that have already been unfolded. */
    val openScreens: Int = screens,
) {
    /** Ability [id] has been deployed (or not collected). */
    fun isOpen(id: String): Boolean = open == null || id in open

    /**
     * A line in the paragraph that only holds true when certain tools are provided, with '<!-- needs: Tool name, ... -->': Those tools are only left in the toollist for this task (remove the marks).
     * Otherwise, the entire line is not allowed. Unmarked rows are left as they are.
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

/** A set of paragraphs in the system prompt; Each is assigned a set of abilities, and the core is also included. */
internal fun interface PromptSections {
    fun sections(env: PromptEnv): List<String>
}

/**
 * One ability (phone, web, sandbox, ......): your own tools, paragraphs in system prompts, screens, and guards.
 * The core only recognizes this interface ability; One instance per task, ports are given at construct.
 */
internal interface Capability : PromptSections {
    val id: String

    fun status(): CapabilityStatus

    /** This set of tools only expands when used (see [com.wangzan101.ultronpro.core.tool.ToolGroups]): only the entry tool is available at the start; All the uncollected items have always been there. */
    val folds: Boolean get() = false

    /** When port availability changes with external selection, the directory and execution are rechecked each time; Normal abilities still freeze the starting directory. */
    val dynamicAvailability: Boolean get() = false

    /** According to this case ([task]), start with this set (when you will definitely need it); By default, it does not expand. */
    fun preload(task: String): Boolean = false

    /** A user's sentence ([text]) removes any explanations related to this capability (such as browser page descriptions), and the user types it themselves; Returns as is without such instructions. */
    fun userWords(text: String): String = text

    /** All tools that this capability may provide; Can this task be used to view the context with each tool itself? */
    fun tools(): List<AgentTool>

    /** The ability to have a screen provides what it looks like as a set of screen tools (even when no ports are connected). */
    val family: ScreenFamily? get() = null

    /** Connected to the port screen; Not null. The screen tools in this ability only work on it. */
    val surface: Surface? get() = null

    /** Provided when you can run skill scripts. */
    val scripts: BundledScripts? get() = null

    /** This task begins: place the ports and states used by the tool into the tool's context. */
    fun onTaskStart(ctx: ToolContext) {}

    /** Task completion (completed, failed, canceled all count): Release anything started during the mission (background commands, etc.). */
    fun onTaskEnd(ctx: ToolContext) {}

    /** The user has answered in the task (answered follow-up questions, returned the takeover). */
    fun onUserAnswered(ctx: ToolContext) {}

    /**
     * On the screen of this ability, you need to perform an external action (send, submit, see [com.wangzan101.ultronpro.core.action.OutwardPacing]); [site] is the website or app it hosts.
     * After finishing, you must continue with [onOutwardEnd]([[done]: done).
     */
    fun onOutwardStart(ctx: ToolContext, site: String) {}

    fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) {}

    /**
     * The screen of this ability needs to perform a screen change action ([verb]): pause for a moment according to the rhythm of this ability (see [com.wangzan101.ultronpro.core.action.ActionExecutor],
     * Every step in a single step or a batch passes through here). [outward]: This step is an external action (sending, submitting). By default, it never stops.
     */
    suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced = Paced.NONE

    /** The action is completed ([result] is its result); [beforeWrite] Stop the unfinished discord. */
    fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {}

    /** Guarding tools that don't move the screen, one for each task; Not null. */
    fun guard(): OffScreenGuard? = null

    /**
     * Before verifying, take another look at the current state of this ability (without altering anything in the model's hands); [withImage] is displayed along with the same frame. Nothing to see is null.
     */
    suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = null
}

/**
 * Before changing screen actions, stopping at the rhythm of the ability: stopped [waitMs] (counted as waiting for this call), lightly rolled [idleScrolls] in the pause (only entered the run record);
 * [stop] If not null, this action is not performed; it is the result of this call (user interrupted at screen limit, hover).
 */
internal class Paced(val waitMs: Long = 0, val idleScrolls: Int = 0, val stop: ToolExecution? = null) {
    companion object {
        val NONE = Paced()
    }
}

/** Ability to put things into the tool's context key; The core doesn't know what's inside. */
class CapabilityKey<T : Any>(val name: String)
