package com.wangzan101.ultronpro.core.screen.uistate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object ScreenJson {
    /**
     * an array of elements in observe; center is replaced with the same TAP coordinates as 0–999 (pixels are only used inside the port); Replace bounds with size = [width, height] (same grid, saving two redundant angular coordinates); Returns the array and the number of truncated elements.
     * The state bits (states, editable, scrollable, focused, secret) are usually carried by the window tree ([UiTreeJson]); When the snapshot has no window tree (web page), write on the element,
     * Otherwise, the model won't be able to tell whether it's checked, whether it can be clicked, or which part can roll. The link target href is only available on web pages, so it's always written about it.
     * Rows that can only be long-pressed (#1242 and above, also create entries, and have refs in the window tree) remain inside the table, so the refs in the tree all match;
     * It has no name and cannot be clicked; [UiElement.meaningful] does not count as it (the number of elements for effect and quality judgments remains unchanged).
     */
    fun elements(s: ScreenSnapshot, maxElements: Int): Pair<JsonArray, Int> {
        val all = s.elements.filter { it.meaningful || it.longClickable }
        val ownStates = s.windows.isEmpty()
        val arr = buildJsonArray {
            for (e in all.take(maxElements)) add(buildJsonObject {
                put("ref", e.ref)
                put("role", e.role)
                put("name", e.name)
                put("center", buildJsonObject { put("x", normalize(e.centerX, s.width)); put("y", normalize(e.centerY, s.height)) })
                if (e.bounds.size == 4) put("size", JsonArray(listOf(JsonPrimitive(e.bounds[2] - e.bounds[0]), JsonPrimitive(e.bounds[3] - e.bounds[1]))))
                e.resourceId?.let { put("resourceId", it) }
                if (e.hint) put("hint", true)
                if (ownStates) {
                    val states = UiStates.ALL.filter { it in e.states }
                    if (states.isNotEmpty()) put("states", JsonArray(states.map(::JsonPrimitive)))
                    if (e.editable) put("editable", true)
                    if (e.scrollable) put("scrollable", true)
                    if (e.longClickable) put("longClickable", true)
                    if (e.focused) put("focused", true)
                    if (e.secret) put("secret", true)
                }
                e.href?.let { put("href", it) }
            })
        }
        return arr to (all.size - arr.size).coerceAtLeast(0)
    }
}
