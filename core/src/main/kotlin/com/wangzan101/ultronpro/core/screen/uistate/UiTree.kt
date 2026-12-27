package com.wangzan101.ultronpro.core.screen.uistate

/** One accessible window on one screen. The root node remains open even if unreadable, letting the model know there is an occlusion or loading interface. */
data class UiWindowTree(
    val id: Int,
    val type: String,
    val layer: Int,
    val title: String?,
    val packageName: String?,
    val active: Boolean,
    val focused: Boolean,
    val nodes: List<UiTreeNode>,
)

/** Accessible nodes are visible; Only nodes that can be parsed from the element list on this screen will have [ref]. */
data class UiTreeNode(
    val role: String,
    val bounds: List<Int>,
    val ref: String? = null,
    val text: String? = null,
    val description: String? = null,
    val hintText: String? = null,
    val resourceId: String? = null,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val focused: Boolean = false,
    val secret: Boolean = false,
    /** Looks like a scroll wheel selector (rotate time, date, region, ...... one by one): use the scroll wheel tool to turn the value at once. */
    val wheel: Boolean = false,
    /** Nodes that can only be long-pressed (list rows that open the menu after holding down). */
    val longClickable: Boolean = false,
    val children: List<UiTreeNode> = emptyList(),
) {
    /** Stable numbering only replaces the model address; The node itself remains untouched by the reference table on the Android side. */
    fun withRefs(refs: Map<String, String>): UiTreeNode = copy(
        ref = ref?.let { refs[it] ?: it },
        children = children.map { it.withRefs(refs) },
    )
}
