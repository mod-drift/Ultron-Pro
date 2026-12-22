package com.wangzan101.ultronpro.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Q1+Q2 prototype: "Loving Entry + Find Next Does" in the `do_each` cycle, and "Scrolling for More".
 *
 * Conclusion (Q1 verified, Q2 continued):
 * - `ref` is re-aligned every time it is read, and cannot be recognized as "same" across the snapshot;
 * - `resourceId` exists in the real a11y tree, but the list entries are isomorphic (same widget type, resourceId is exactly the same), and item 1 and item 2 cannot be distinguished;
 * - A cross-snapshot, cross-scroll stable identity is `contentKey = role|name`(content);
 * - Entries with the same name are distinguished **within the same screen** by `ordinal` (the serial number where the same name appears in this snapshot), but ordinal is position-dependent, invalid after scrolling, and cannot be used across screens.
 *
 * This is an unwired prototype, just to verify the stable key and scrolling scheme; `do_each` will be closed when it is officially implemented.
 */
internal class EachCursor {

    /** A matched entry: elements visible to the model + positioning information. */
    data class Item(
        val contentKey: String, // role|name - Trans-facing, Trans-Scrolling and Stable Identity
        val ordinal: Int,       // The serial number of the same entry in this snapshot (0,1,...) is only distinguished in this snapshot, and is not used across screens
        val role: String,
        val name: String,
        val ref: String,        // ref for this cycle point (a little ancestral actionRef, not to use ref; valid for this snapshot)
    )

    /** Match [elements] according to pattern (role? / text?), and calculate the contentKey and ordinal for each item. */
    fun match(elements: List<JsonObject>, role: String?, text: String?): List<Item> {
        val count = mutableMapOf<String, Int>()
        val out = mutableListOf<Item>()
        for (e in elements) {
            val r = (e["role"] as? JsonPrimitive)?.contentOrNull ?: ""
            val n = (e["name"] as? JsonPrimitive)?.contentOrNull ?: ""
            // The dots are going to fall on the ancestors.:find In the result, actionRef A kind of a forebear.ref It's hit node itself.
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
 * Q2 prototype: scrolling cursor - span multiple screen readings and multiple scrolls, uniquely do each contentKey once, and stop when scrolling to the end.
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
 * Stop condition: It has just scrolled once, and no new contentKey appears during this screen reading (the end).
 * Known Borders: The same name entry (same as contentKey) will accumulate into "do it once" - the element itself does not have sufficient information to move across the scroll to distinguish between the same name entries
 * The root cause depends on more detailed item matching (making contentKey unique), not on keys.
 */
internal class ScrollCursor(
    private val role: String?,
    private val text: String?,
) {
    private val each = EachCursor()
    val seen = mutableSetOf<String>()   // contentKey (Scrolling)
    val done = mutableSetOf<String>()   // processed contentKey

    sealed class Step {
        data class DoNext(val item: EachCursor.Item) : Step()
        object Scroll : Step()
        object End : Step()
    }

    /** Given the [elements] read on the current screen and whether [justScrolled] has just been scrolled, return to the next step. */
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
