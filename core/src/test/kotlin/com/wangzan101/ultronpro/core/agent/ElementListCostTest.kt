package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.screen.uistate.ScreenJson
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Test

/**
 * Cost analysis of element list (page structure): Use a close-to-real screen (dozens of elements) to measure
 * The token difference between the current serialization (bounds→size, lossless) and the old bounds format.
 * Only measurements will be made, no production code changes will be made. Running method: ./gradlew :core:test --tests '*ElementListCostTest' --info
 */
class ElementListCostTest {

    private fun realisticScreen(): ScreenSnapshot {
        val els = mutableListOf<UiElement>()
        var n = 0
        fun el(role: String, name: String, y: Int, clickable: Boolean = false, editable: Boolean = false, scrollable: Boolean = false) {
            n++
            val top = (y - 40).coerceAtLeast(0)
            val bottom = (y + 40).coerceAtMost(2400)
            els += UiElement("@e$n", role, name, 540, y * 24 / 10, listOf(0, top, 999, bottom), null, clickable, editable, scrollable)
        }
        // Topbar + Title
        el("text", "Back", 60, clickable = true)
        el("text", "Commodity Details", 60)
        el("text", "Collection", 60, clickable = true)
        el("image", "Commodity master charts", 300)
        el("text", "【Flag shop.】New wireless noise-mitigator Active Noise Reduction Bluetooth.5.3 Long voyage.", 460)
        el("text", "¥ 899", 560)
        el("text", "Sold 12,000+", 620)
        // Service label line
        el("text", "Fake to ten", 700)
        el("text", "Delivery at extreme speed", 700)
        el("text", "Seven days without reason", 700)
        // Coupons, services
        el("text", "Tickets", 780, clickable = true)
        el("text", "899 minus 100", 780)
        el("text", "Services", 860, clickable = true)
        el("text", "Supporting the phasing of official quality assurance", 860)
        // Select Specifications
        el("text", "Colour Classification", 940, clickable = true)
        el("text", "Zivory White, Peak Blue", 940)
        el("text", "Number", 1020, clickable = true)
        el("edit", "Number 1", 1020, editable = true)
        // Evaluation
        el("text", "Commodity evaluation (2 30,000+)", 1120, clickable = true)
        el("text", "Good sound. It's a good noise reduction. It's comfortable", 1200)
        el("text", "Re-engage. We'll get a full-time shuttle once a week", 1260)
        // Text Details
        el("text", "Text Details", 1360, clickable = true)
        el("text", "It's a shop recommendation", 1460, clickable = true)
        el("text", "It's a good store", 1560, clickable = true)
        // Guess you like it
        el("text", "Guess you like it", 1680)
        el("text", "Similar commodity 1 wireless headphones ¥399", 1780)
        el("text", "Similar commodities2 Headphones on. ￥599", 1880)
        el("text", "Similar 3 sports headphones", 1980)
        el("text", "Similar to commodity 4 charger ¥129", 2080)
        el("text", "Similar to commodity 5", 2180)
        // Bottom Operator Bar
        el("text", "Shop", 2360, clickable = true)
        el("text", "- The customer service", 2360, clickable = true)
        el("text", "Shopping van", 2360, clickable = true)
        el("button", "Join the shopping cart", 2360, clickable = true)
        el("button", "Purchased immediately", 2360, clickable = true)
        // Blast windows: Select specifications
        el("text", "Select the number of /s to classify the colours", 1200)
        el("text", "♪ Black and white ♪", 1300, clickable = true)
        el("text", "Ivory White", 1300, clickable = true)
        el("text", "Peak Blue", 1300, clickable = true)
        el("button", "Confirm", 1500, clickable = true)
        return ScreenSnapshot("s1", "com.example.shop", els, 1080, 2400)
    }

    private fun resultWith(elements: JsonArray) = buildJsonObject {
        put("snapshotId", "s1")
        put("currentApp", "com.example.shop")
        put("elements", elements)
    }

    /** Restore the current size format to the old bounds format ([l,t,r,b]), simulating the content sent before the change. */
    private fun toOldBounds(e: JsonElement): JsonElement {
        val o = e.jsonObject
        val c = o["center"]?.jsonObject
        val sz = o["size"] as? JsonArray
        val cx = (c?.get("x") as? JsonPrimitive)?.content?.toIntOrNull()
        val cy = (c?.get("y") as? JsonPrimitive)?.content?.toIntOrNull()
        val w = (sz?.getOrNull(0) as? JsonPrimitive)?.content?.toIntOrNull()
        val h = (sz?.getOrNull(1) as? JsonPrimitive)?.content?.toIntOrNull()
        return buildJsonObject {
            o.forEach { (k, v) ->
                if (k == "size" && cx != null && cy != null && w != null && h != null)
                    put("bounds", JsonArray(listOf(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2).map(::JsonPrimitive)))
                else put(k, v)
            }
        }
    }

    private fun dropField(elements: JsonArray, drop: String) = JsonArray(elements.map { e ->
        val o = e.jsonObject
        buildJsonObject { o.forEach { (k, v) -> if (k != drop) put(k, v) } }
    })

    @Test fun measure() {
        val s = realisticScreen()
        val (full, _) = ScreenJson.elements(s, Int.MAX_VALUE)
        val oldBounds = JsonArray(full.map(::toOldBounds))
        val noSize = dropField(full, "size")
        val noCenter = dropField(full, "center")

        val fullRaw = resultWith(full).toString()
        val oldBoundsRaw = resultWith(oldBounds).toString()
        val noSizeRaw = resultWith(noSize).toString()
        val noCenterRaw = resultWith(noCenter).toString()
        val fullTable = ScreenElementTable.text(resultWith(full), true)
        val oldBoundsTable = ScreenElementTable.text(resultWith(oldBounds), true)

        val t = { x: String -> TokenEstimate.of(x) }
        val n = s.elements.size
        val sb = StringBuilder()
        sb.append("=== Cost profile for the list of elements (in thousands of US dollars)$n An element, a real screen) ===\n\n")
        sb.append("%-24s %8s %8s\n".format("Sequenced Method", "token", "Relative old format"))
        sb.append("%-24s %8d %8s\n".format("Old bounds (before change)", t(oldBoundsRaw), "—"))
        sb.append("%-24s %8d %7.0f%%\n".format("Current size (no damage, D)", t(fullRaw), t(fullRaw) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("And then we'll get rid of size", t(noSizeRaw), t(noSizeRaw) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("And then we'll get rid of center", t(noCenterRaw), t(noCenterRaw) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("Old format + table compression", t(oldBoundsTable), t(oldBoundsTable) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("Current + Table Compression (Open)", t(fullTable), t(fullTable) * 100.0 / t(oldBoundsRaw)))
        sb.append("\n")

        fun fieldCost(drop: String): Int = t(fullRaw) - t(resultWith(dropField(full, drop)).toString())
        val perElem = t(fullRaw).toDouble() / n
        sb.append("%6.1f token; field share (token / full volume of the current JSON removed from this field): \n".format(perElem))
        for (f in listOf("size", "center", "name", "role", "ref", "resourceId", "hint")) {
            val cost = fieldCost(f)
            if (cost > 0) sb.append("  %-12s %5d token  (%4.0f%%)\n".format(f, cost, cost * 100.0 / t(fullRaw)))
        }

        // Convert to one mission: 8 subscreen, 16 wheel, re-issuing each round full (disconnection chain every 5 break time, ≈ full amount, this is upper mass)
        val perScreenSave = t(oldBoundsRaw) - t(fullRaw)
        sb.append("\nD（bounds→size) per screen %d token；8 Second-read screen ≈ Province %d token（%d Unit of measure,1.25× It's written for the first time.\n".format(
            perScreenSave, perScreenSave * 8, (perScreenSave * 8 * 1.25).toInt()))
        println(sb)
    }
}
