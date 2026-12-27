package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.prompt.Prompts

/**
 * Tools for this task: [all] are all tools that capabilities and cores can provide (in the order they are issued to the model). Those that can be called in this task are filtered according to configuration.
 * Each time you call the tool by name, find it and execute it; the distributor does not recognize the specific tool. [groupOf] Provides the group to which the tool belongs (see [ToolGroups]; Always for null).
 */
internal class ToolRegistry(
    private val ctx: ToolContext,
    private val all: List<AgentTool>,
    private val groupOf: (AgentTool) -> String? = { null },
    private val dynamicCapabilities: Set<String> = emptySet(),
) {
    private val declared: Map<String, AgentTool> = all.associateBy { it.name }
    private fun dynamic(tool: AgentTool) = tool.capability in dynamicCapabilities
    private val tools: Map<String, AgentTool> = all.filter { !dynamic(it) && it.available(ctx) }.associateBy { it.name }

    init {
        check(declared.size == all.size) { "duplicate tool names" }
    }

    operator fun get(name: String): AgentTool? = declared[name]?.let { tool ->
        if (dynamic(tool)) tool.takeIf { it.available(ctx) } else tools[name]
    }

    /** Search tool declarations by name (risk, target determination ......); you can also find items not provided in this task; If you don't recognize it, it is null. */
    fun declared(name: String): AgentTool? = declared[name]

    private data class RegisteredSlot(val tool: AgentTool, val slot: ToolGroups.Slot)

    /**
     * Normal tools freeze definitions when first fetching a directory; The dynamic capability also freezes immutable definition text, but filters by the current port each time.
     * The short entry description is in prompts/entries/<Tool name>.md, with parameters the same as the full text.
     */
    private val frozen: List<RegisteredSlot> by lazy {
        all.filter { dynamic(it) || tools.containsKey(it.name) }
            .filter { dynamic(it) || it.offered(ctx) }
            .map { t ->
                val d = t.def(ctx)
                RegisteredSlot(t, ToolGroups.Slot(
                    d.spec(),
                    t.entry?.let { ToolDef(d.name, Prompts.entry(d.name), d.props, d.required).spec() },
                    groupOf(t),
                ))
            }
    }

    private fun currentSlots(): List<ToolGroups.Slot> = frozen.filter { registered ->
        !dynamic(registered.tool) || registered.tool.available(ctx) && registered.tool.offered(ctx)
    }.map { it.slot }

    /** All the tools provided for this task at this moment (each group expanded, full text). */
    fun definitions(): List<ToolSpec> = currentSlots().map { it.full }

    /** Tools given to the model at this moment: expand only groups in [expanded] (see [ToolGroups.layout]). */
    fun layered(expanded: Set<String>, extra: Map<String, List<ToolSpec>>): List<ToolSpec> =
        ToolGroups.layout(currentSlots(), expanded, extra)

    /** Group [group] currently contains the entry tool sent to the model. */
    fun hasEntry(group: String): Boolean = currentSlots().any { it.group == group && it.entry != null }

    /** The tool name currently assigned to the model in group [group] (in the order registered). */
    fun members(group: String): List<String> = currentSlots().filter { it.group == group }.map { it.full.name }

    /** Names of tools that can fit into do_steps (also listed if not provided in this task), in the order they are registered. */
    fun batchable(): List<String> = declared.values.filter { it.batchable }.map { it.name }

    /** The names listed in the description of "Unknown Tools": those available at this moment (the set of screen-free ones is ready to check the runtime environment, not listed). */
    fun listedNames(): List<String> = all.filter { tool ->
        !tool.offScreen && if (dynamic(tool)) tool.available(ctx) else tools.containsKey(tool.name)
    }.map { it.name }
}
