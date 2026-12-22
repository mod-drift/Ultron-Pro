package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.model.ToolSpec

/**
 * Tools are sent to the model in two layers: those that are always there (core general tools, abilities that cannot be collected), and groups divided by abilities (only entrance tools when collected, use short descriptions;
 * When used for the first time, expand it into a whole group and change it back to the full text, which will be kept in this task). Common tools only provided when groups with screens are expanded (takeover, reporting obstacles, reviewing the screen, multiple steps at a time)
 * Counted as a group of [SCREENS], any screen will expand when it is expanded.
 *
 * Fixed order: always there → [SCREENS] → groups of each ability (in the order of registration). Expand a group and change only the parts starting from that group,
 * The preceding bytes remain unchanged; the request prefix will be invalidated at most once due to expansion.
 */
internal object ToolGroups {
    /** The group that is shared by several groups with screens. */
    const val SCREENS = "screens"

    /** A frozen tool: full text definition, entry definition when closed (not the entry is null), group to which it belongs (always null). */
    class Slot(val full: ToolSpec, val entry: ToolSpec?, val group: String?)

    /**
     * The tools sent to the model at this moment: [expanded] is the expanded group (including [SCREENS]); [extra] is the definition given by the loop itself and belongs to a certain group
     * (multiple steps at a time belong to [SCREENS]), ranked at the end of that group, and only given when that group is expanded.
     */
    fun layout(slots: List<Slot>, expanded: Set<String>, extra: Map<String, List<ToolSpec>> = emptyMap()): List<ToolSpec> =
        order(slots).flatMap { g ->
            val members = slots.filter { it.group == g }
            if (g == null || g in expanded) members.map { it.full } + extra[g].orEmpty()
            else members.mapNotNull { it.entry }
        }

    /** The order of each group: always there, [SCREENS], and then in the order of the ability first appearing. */
    fun order(slots: List<Slot>): List<String?> = listOf(null, SCREENS) + slots.mapNotNull { it.group }.filter { it != SCREENS }.distinct()
}
