package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.model.ToolSpec

/**
 * Tools are distributed to the model in two layers: those that are always present (core general tools, capabilities that are not collected), and groups divided by capability (when collected, only the entry tools are used, briefly explained;
 * When used for the first time, expand into a whole group and switch back to the full text; keep it in this quest). Universal tools provided only when expanding the groups with screens (takeover, fault report, screen review, multi-step at once)
 * Count as a [SCREENS] group; any screen unfolds to unfold it.
 *
 * Fixed order: Always present → [SCREENS] → groups of abilities (in the order registered). Expand a set that only changes from that group,
 * The preceding byte remains unchanged; The request prefix is invalid at most once due to expansion.
 */
internal object ToolGroups {
    /** The group with screens shared by several groups. */
    const val SCREENS = "screens"

    /** A frozen tool: full text definition, entry definition when stored (not null), group to which it belongs (always null). */
    class Slot(val full: ToolSpec, val entry: ToolSpec?, val group: String?)

    /**
     * The tool sent to the model at this moment: [expanded] is an expanded group (including [SCREENS]); [extra] is a definition given by the loop itself that belongs to a certain group
     * (Multiple steps at once belong to [SCREENS]), placed at the end of that group, only given when that group is expanded.
     */
    fun layout(slots: List<Slot>, expanded: Set<String>, extra: Map<String, List<ToolSpec>> = emptyMap()): List<ToolSpec> =
        order(slots).flatMap { g ->
            val members = slots.filter { it.group == g }
            if (g == null || g in expanded) members.map { it.full } + extra[g].orEmpty()
            else members.mapNotNull { it.entry }
        }

    /** The order of each group: Always present, [SCREENS], then in the order in which abilities first appeared. */
    fun order(slots: List<Slot>): List<String?> = listOf(null, SCREENS) + slots.mapNotNull { it.group }.filter { it != SCREENS }.distinct()
}
