package com.wangzan101.ultronpro.core.screen.uistate

/** An element is given its own context, and it is only given these, not the whole screen: the text on the same line (a label attached, description in the line). */
object ElementContext {
    /** The same line: the center falls in the upper and lower range of the element, or the center of the element falls in its upper and lower range. */
    fun row(e: UiElement, s: ScreenSnapshot): List<UiElement> {
        if (e.bounds.size != 4) return emptyList()
        val cy = (e.bounds[1] + e.bounds[3]) / 2
        return s.elements.filter { o ->
            o !== e && o.bounds.size == 4 && ((o.bounds[1] + o.bounds[3]) / 2 in e.bounds[1]..e.bounds[3] || cy in o.bounds[1]..o.bounds[3])
        }
    }
}
