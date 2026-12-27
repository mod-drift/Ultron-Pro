package com.wangzan101.ultronpro.core.screen.uistate.tools

import com.wangzan101.ultronpro.core.screen.uistate.ScreenFamily
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.uistate.PressKeys
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.screen.uistate.sessions

/**
 * One of the screen tools in a set is named '<Screen>_<Verb>', which only works on the screen [family] (the distributor notes it before calling).
 * Instructions use the shared template prompts/<Verb>tools/.md (if this screen has its own copy, use <Screen>_<Verb>.md), and replace all the tools in the template with this set of names.
 */
internal abstract class ScreenTool(val family: ScreenFamily, val base: String) : AgentTool {
    final override val name: String = family.tool(base)
    override val capability: String get() = family.id
    /** In this mobile setup, if the result is text, you can adjust it from the sandbox; Viewing images (image results, visual models) is not accessible. */
    override val sandboxCallable: Boolean get() = family.sandboxCallable && verb !in IMAGE_VERBS
    override val promptFile: String get() = if (base in family.ownPrompts) name else base

    /** This screen only provides the port when connected; [usable] is an additional condition for each tool. */
    final override fun available(ctx: ToolContext): Boolean = family.id in ctx.sessions && usable(ctx)

    protected open fun usable(ctx: ToolContext): Boolean = true

    /** Full explanation: Replace the {{verb}} in the template with the tool name in this set, and {{keys}} is the key that this screen can press. */
    protected fun describe(vararg vars: Pair<String, Any?>): String =
        Prompts.tool(promptFile, *(MIRRORED.map { it to family.tool(it) } + ("keys" to keyNames(family)) + vars).toTypedArray())

    override fun toString() = name

    companion object {
        private val IMAGE_VERBS = setOf(Verb.Screenshot, Verb.Describe, Verb.FindVisually)

        /** Each screen contains verbs, in the order they are sent to the model. */
        val MIRRORED = listOf(
            "observe", "list_elements", "screenshot", "describe", "find_visually",
            "tap", "scroll", "swipe", "type_text", "clear_text", "back", "press_key", "diagnose",
        )

        /** A key name that can be pressed by a press_key on the screen. */
        fun keyNames(f: ScreenFamily): String =
            PressKeys.BY_NAME.filterValues { f.keys == null || it in f.keys }.keys.joinToString()

        /** The set of screen tools on a single screen is arranged in the order [MIRRORED]. */
        fun of(f: ScreenFamily): List<AgentTool> = listOf(
            Observe(f), ListElements(f), Screenshot(f), Describe(f), FindVisually(f),
            Tap(f), Scroll(f), Swipe(f), TypeText(f), ClearText(f), Back(f), PressKey(f), Diagnose(f),
        ).also { tools -> check(tools.map { it.base } == MIRRORED) }
    }
}
