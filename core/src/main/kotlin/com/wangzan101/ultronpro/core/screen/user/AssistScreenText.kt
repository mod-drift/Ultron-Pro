package com.wangzan101.ultronpro.core.screen.user

import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import com.wangzan101.ultronpro.core.screen.uistate.normalize

/**
 * By default, the digital assistant receives a segment of text in the interface (Android hands over the frontend app's interface structure to the assistant, flattening it into a paragraph):
 * [left].. [bottom] is the position of its pixel on the screen; [secret] is a password box or similar item, not accepted.
 */
data class AssistText(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val secret: Boolean = false)

/**
 * The interface structure obtained by the assistant is replaced with text on the screen: the same set as the capsule screenshot ([UserScreenText.lines]), except the text source has changed from the accessibility tree to the interface structure handed over to the assistant.
 * Items with a center point outside the screen (such as rolled-out list items or other pages) do not count; [ocr] are characters (0–999) recognized when there are no characters in the structure, just like in screenshots, only filling in those missing in the structure.
 */
object AssistScreenText {
    fun lines(texts: List<AssistText>, width: Int, height: Int, ocr: List<VisibleTextLine>? = null): Pair<List<ScreenLine>, Boolean> {
        val elements = texts.mapIndexedNotNull { i, t ->
            val name = t.text.trim()
            val cx = (t.left + t.right) / 2
            val cy = (t.top + t.bottom) / 2
            if (name.isEmpty() || cx !in 0 until width || cy !in 0 until height) return@mapIndexedNotNull null
            UiElement(
                ref = "@a$i", role = "text", name = name, centerX = cx, centerY = cy,
                bounds = listOf(normalize(t.left, width), normalize(t.top, height), normalize(t.right, width), normalize(t.bottom, height)),
                resourceId = null, clickable = false, editable = false, scrollable = false, secret = t.secret,
            )
        }
        return UserScreenText.lines(ScreenSnapshot("assist", null, elements, width, height), ocr)
    }
}
