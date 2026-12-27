package com.wangzan101.ultronpro.core.cap.web.cdp

import com.wangzan101.ultronpro.core.screen.uistate.DOUBLE_TAP_GAP_MS
import kotlinx.coroutines.delay

/**
 * Double click: Lift twice on the same point, the second clickCount is 2, and the page receives click, click, dblclick (same as a real human double click).
 * The interval between the two times is [gapMs], within the time limit recognized by the browser for double-clicking.
 */
suspend fun InputTrack.mouseDoubleClick(x: Double, y: Double, gapMs: Long = DOUBLE_TAP_GAP_MS) {
    mouse("mouseMoved", x, y, "none", 0, 0)
    mouse("mousePressed", x, y, "left", 1, 1)
    mouse("mouseReleased", x, y, "left", 0, 1)
    delay(gapMs)
    mouse("mousePressed", x, y, "left", 1, 2)
    mouse("mouseReleased", x, y, "left", 0, 2)
}
