package com.wangzan101.ultronpro.cap.phone.a11y

import android.view.accessibility.AccessibilityNodeInfo

// Traversal of the accessible node tree: each upper limit is passed in independently. The sequence is lazy; it stops once found, and does not retrieve multiple parent or child nodes.

/** Ancestors above (excluding oneself), from nearest to farthest, up to [max] number; Stop at the root. */
internal fun AccessibilityNodeInfo.ancestors(max: Int): Sequence<AccessibilityNodeInfo> =
    generateSequence(parent) { it.parent }.take(max)

/** and above that, at most [maxUp] of ancestors. */
internal fun AccessibilityNodeInfo.selfAndAncestors(maxUp: Int): Sequence<AccessibilityNodeInfo> =
    generateSequence(this) { it.parent }.take(maxUp + 1)

/** For yourself and the nodes below you, you can go up to [max] in order of level (breadth priority). */
internal fun AccessibilityNodeInfo.breadthFirst(max: Int): Sequence<AccessibilityNodeInfo> = sequence {
    val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(this@breadthFirst) }
    var visited = 0
    while (queue.isNotEmpty() && visited++ < max) {
        val n = queue.removeFirst()
        yield(n)
        for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
    }
}
