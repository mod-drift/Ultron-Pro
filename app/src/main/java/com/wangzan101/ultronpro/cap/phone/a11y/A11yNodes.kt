package com.wangzan101.ultronpro.cap.phone.a11y

import android.view.accessibility.AccessibilityNodeInfo

// The number of accessible nodes is: the maximums of each location are entered separately. The sequence is inert, stopped when found, and does not lead to more parent or child nodes.

/** The ancestors going up (excluding yourself), from near to far, up to [max]; stop at the root. */
internal fun AccessibilityNodeInfo.ancestors(max: Int): Sequence<AccessibilityNodeInfo> =
    generateSequence(parent) { it.parent }.take(max)

/** Self, and up to [maxUp] level ancestors. */
internal fun AccessibilityNodeInfo.selfAndAncestors(maxUp: Int): Sequence<AccessibilityNodeInfo> =
    generateSequence(this) { it.parent }.take(maxUp + 1)

/** You and the nodes below, by level (breadth first), can go up to [max] times. */
internal fun AccessibilityNodeInfo.breadthFirst(max: Int): Sequence<AccessibilityNodeInfo> = sequence {
    val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(this@breadthFirst) }
    var visited = 0
    while (queue.isNotEmpty() && visited++ < max) {
        val n = queue.removeFirst()
        yield(n)
        for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
    }
}
