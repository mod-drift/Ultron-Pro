package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.prompt.Prompts

/**
 * Tools for this task: [all] are all the tools that may be provided by each capability and core (in the order issued to the model). The tools that can be called by this task are filtered by configuration.
 * Each time it is called, find the tool by name and execute it. The distributor does not know the specific tool. [groupOf] gives the group to which the tool belongs (see [ToolGroups]; always null).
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

    /** Statement of the name-checking tool (risk, target determination ...), available as well as not provided by this mandate; unknown is null. */
    fun declared(name: String): AgentTool? = declared[name]

    private data class RegisteredSlot(val tool: AgentTool, val slot: ToolGroups.Slot)

    /**
     * Ordinary tools freeze the definition when fetching the directory for the first time; dynamic capabilities also freeze the immutable definition text, but filter by the current port each time.
     * The short description of the entrance is... prompts/entries/<Toolname>.md,Parameters are the same as the whole text.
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

    /** All tools provided for this task at this time (each group is expanded, full text). */
    fun definitions(): List<ToolSpec> = currentSlots().map { it.full }

    /** Tools sent to the model at this moment: only expand the groups in [expanded] (see [ToolGroups.layout]). */
    fun layered(expanded: Set<String>, extra: Map<String, List<ToolSpec>>): List<ToolSpec> =
        ToolGroups.layout(currentSlots(), expanded, extra)

    /** Group [group] currently contains the entry tool issued to the model. */
    fun hasEntry(group: String): Boolean = currentSlots().any { it.group == group && it.entry != null }

    /** The tool name currently sent to the model in group [group] (in the order of registration). */
    fun members(group: String): List<String> = currentSlots().filter { it.group == group }.map { it.full.name }

    /** Tool names that can be put into do_steps (those not provided in this task are also listed), in the order of registration. */
    fun batchable(): List<String> = declared.values.filter { it.batchable }.map { it.name }

    /** The names listed in the Note on Unknown Tools: those available at this time (the set of unmoved screens is ready to run, not listed). */
    fun listedNames(): List<String> = all.filter { tool ->
        !tool.offScreen && if (dynamic(tool)) tool.available(ctx) else tools.containsKey(tool.name)
    }.map { it.name }
}
