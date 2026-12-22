package com.wangzan101.ultronpro.core.screen.uistate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenJsonTest {
    private val box = UiElement("@e1", "checkbox", "Remember me", 100, 100, listOf(0, 0, 100, 100), null, true, false, false,
        focused = true, states = setOf(UiStates.DISABLED, UiStates.CHECKED))
    private val field = UiElement("@e2", "textbox", "", 100, 300, listOf(0, 200, 100, 400), null, false, true, false, secret = true)
    private val link = UiElement("@e3", "link", "Details", 100, 500, listOf(0, 450, 100, 550), null, true, false, false, href = "/item/9")
    private val list = UiElement("@e4", "list", "", 100, 800, listOf(0, 600, 999, 999), null, false, false, true)

    /** List rows that can only be long-pressed: they have no words and cannot be clicked (starting from #1242, also create entries and get numbers). */
    private val row = UiElement("@e5", "View", "", 100, 650, listOf(0, 600, 999, 700), null, false, false, false, longClickable = true)

    private fun shot(windows: List<UiWindowTree>) =
        ScreenSnapshot("s1", null, listOf(box, field, link, list), 1000, 1000, windows = windows)

    private fun JsonObject.flag(k: String) = this[k]?.jsonPrimitive?.content

    private fun rowShot(windows: List<UiWindowTree>) = ScreenSnapshot("s2", null, listOf(row), 1000, 1000, windows = windows)

    @Test fun longClickableRowStaysInTheTableNextToTheTree() {
        // The node in the tree carries @e5, and the line in the list of elements is this: the tag is written on the tree, the element is not repeated
        val node = UiTreeNode("View", listOf(0, 600, 999, 700), ref = "@e5", longClickable = true)
        val tree = listOf(UiWindowTree(1, "application", 0, null, "com.x", true, true, listOf(node)))
        val (els, hidden) = ScreenJson.elements(rowShot(tree), 10)
        assertEquals(0, hidden)
        val e = els.single().jsonObject
        assertEquals("@e5", e.flag("ref"))
        assertEquals("", e.flag("name"))
        assertNull(e["longClickable"])
    }

    @Test fun withoutTreeLongClickableIsWrittenOnTheElement() {
        val (els, _) = ScreenJson.elements(rowShot(emptyList()), 10)
        assertEquals("true", els.single().jsonObject.flag("longClickable"))
    }

    @Test fun longClickableAloneIsNotInformationForEffectJudgments() {
        // Effect determination, quality determination, as usual, does not look at it: the parent nodes in each row of the long list are counted, the number of elements doubles, the threshold changes
        assertFalse(row.meaningful)
    }

    @Test fun withoutTreeElementsCarryTheirOwnState() {
        val (els, _) = ScreenJson.elements(shot(emptyList()), 10)
        val (b, f, l, s) = els.map { it as JsonObject }
        // Status is fixed, not in the order of the collection
        assertEquals(JsonArray(listOf(JsonPrimitive("checked"), JsonPrimitive("disabled"))), b["states"])
        assertEquals("true", b.flag("focused"))
        assertEquals("true", f.flag("editable")); assertEquals("true", f.flag("secret"))
        assertNull(f["states"])
        assertEquals("/item/9", l.flag("href"))
        assertEquals("true", s.flag("scrollable"))
    }

    @Test fun withTreeStateStaysInTheTree() {
        val tree = listOf(UiWindowTree(1, "application", 0, null, "com.x", true, true, emptyList()))
        val (els, _) = ScreenJson.elements(shot(tree), 10)
        for (e in els.map { it as JsonObject }) {
            for (k in listOf("states", "editable", "scrollable", "focused", "secret")) assertNull("${e["ref"]} $k", e[k])
        }
        assertEquals("/item/9", (els[2] as JsonObject).flag("href"))
    }
}

class ScreenTextLinksTest {
    private fun el(ref: String, name: String, href: String? = null) =
        UiElement(ref, if (href != null) "link" else "text", name, 100, 100, listOf(0, 0, 100, 100), null, href != null, false, false, href = href)

    @Test fun webReadKeepsLinkTargetsAfterTheText() {
        val s = ScreenSnapshot(
            "s1", null,
            listOf(el("@e1", "- The Fox Chief's back-up. - 40's 70K", "https://www.bilibili.com/video/BV1bWst6oEsM/"), el("@e2", "Next Page", "/p/2"), el("@e3", "Hot", "/p/2")),
            1000, 1000, web = WebInfo("https://search.bilibili.com/all", "Search", "t1", 200),
        )
        val lines = screenText(s).lines()
        // Element text is in front, link target is in the last line (to intercept them when you cannot leave them), and the same target is only recorded once
        assertEquals(listOf("- The Fox Chief's back-up. - 40's 70K", "Next Page", "Hot"), lines.subList(2, 5))
        assertEquals(listOf("Linked target: https://www.bilibili.com/video/BV1bWst6oEsM/", "Linked target: /p/2"), lines.drop(5))
        // The video number in the answer from the link target is documented
        assertTrue(com.wangzan101.ultronpro.core.eval.Checks.grounded("Video number BV1bWst6oEsM, play 40 70,000", listOf(screenText(s)), 2))
    }
}
