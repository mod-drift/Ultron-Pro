package com.wangzan101.ultronpro.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Q1+Q2 prototype: `do_each` In the loop, the stable keys for "locating entry + finding the next one, skipping done" and "scrolling to find more."
 *
 * Conclusion (Q1 confirmed, Q2 continued):
 * - `ref` Each screen read reordered; it cannot recognize the "same line" across snapshots;
 * - `resourceId` exists in the real a11y tree, but the list entries are isomorphic (identical widget type, resourceId), and cannot distinguish between items 1 and 2;
 * - The identity that is stable across snapshots and across scrolls is `contentKey = role|name` (content);
 * - Entries with the same name are distinguished by `ordinal` (the sequence number appearing in this snapshot) within **the same screen**, but ordinal is position-dependent and invalidates after scrolling, so cross-screen usage is not possible.
 *
 * This is an unwired prototype, only to verify the stability key and scrolling scheme; `do_each` Closed the mouth only when it is formally implemented.
 */
internal class EachCursor {

    /** A matching entry: Elements visible to the model + location information. */
    data class Item(
        val contentKey: String, // role|name — Stable identity across snapshots and scrolling
        val ordinal: Int,       // The serial numbers (0,1,... of entries with the same name in this snapshot are only distinguished within this snapshot and are not used across screens
        val role: String,
        val name: String,
        val ref: String,        // In this round, click the ref you use (you can click the ancestor's actionRef; if not, use your own ref; Valid within this snapshot)
    )

    /** Press pattern(role? / text?) matches [elements], calculating contentKey and ordinal for each entry. */
    fun match(elements: List<JsonObject>, role: String?, text: String?): List<Item> {
        val count = mutableMapOf<String, Int>()
        val out = mutableListOf<Item>()
        for (e in elements) {
            val r = (e["role"] as? JsonPrimitive)?.contentOrNull ?: ""
            val n = (e["name"] as? JsonPrimitive)?.contentOrNull ?: ""
            // Click must land on the pointable ancestor: in the find result, actionRef is the clickable ancestor, and ref is the hit node itself.
            val ref = (e["actionRef"] as? JsonPrimitive)?.contentOrNull
                ?: (e["ref"] as? JsonPrimitive)?.contentOrNull ?: ""
            val roleOk = role == null || r == role
            val textOk = text == null || n.contains(text)
            if (!roleOk || !textOk) continue
            val ck = "$r|$n"
            val o = count.getOrDefault(ck, 0)
            count[ck] = o + 1
            out += Item(ck, o, r, n, ref)
        }
        return out
    }
}

/**
 * Q2 Prototype: Scrolling Cursor—spanning multiple screens and scrolling, each contentKey is done uniquely once, and the scroll stops at the end.
 *
 * Usage (caller drives scrolling, cursor only makes decisions):
 * ```
 * var justScrolled = false
 * while (true) {
 *     val elements = readScreen()
 *     when (val s = cursor.advance(elements, justScrolled)) {
 *         is DoNext -> { doItem(s.item); cursor.finish(s.item); justScrolled = false }
 *         Scroll    -> { scrollDown(); justScrolled = true }
 *         End       -> break
 *     }
 * }
 * ```
 *
 * Stop condition: Just rolled once, and no new contentKey appeared this time (it's all done).
 * Given boundaries: entries with the same name (same contentKey) converge to "do once"—the element's own information is insufficient to distinguish two entries with the same name across scrolling,
 * The root solution relies on finer item matching (making contentKey unique), not on keys.
 */
internal class ScrollCursor(
    private val role: String?,
    private val text: String?,
) {
    private val each = EachCursor()
    val seen = mutableSetOf<String>()   // Seen contentKey (across scrolling)
    val done = mutableSetOf<String>()   // Processed contentKey

    sealed class Step {
        data class DoNext(val item: EachCursor.Item) : Step()
        object Scroll : Step()
        object End : Step()
    }

    /** Given the [elements] read on the current screen and whether it just passed [justScrolled], return to the next step. */
    fun advance(elements: List<JsonObject>, justScrolled: Boolean): Step {
        val items = each.match(elements, role, text)
        val newContent = items.filter { it.contentKey !in seen }.map { it.contentKey }
        seen += items.map { it.contentKey }
        val next = items.firstOrNull { it.contentKey !in done }
        if (next != null) return Step.DoNext(next)
        return if (justScrolled && newContent.isEmpty()) Step.End else Step.Scroll
    }

    /** After processing [item], mark its contentKey as done. */
    fun finish(item: EachCursor.Item) {
        done += item.contentKey
    }
}
