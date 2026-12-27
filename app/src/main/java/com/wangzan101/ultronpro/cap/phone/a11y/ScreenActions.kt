package com.wangzan101.ultronpro.cap.phone.a11y

import android.graphics.Rect
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.BackAffordance
import com.wangzan101.ultronpro.core.screen.uistate.DEFAULT_SWIPE_MS
import com.wangzan101.ultronpro.core.screen.uistate.SystemCommandResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Actions such as tap/slide/scroll/back: send touch, tap, scroll, or press a button, and verify the result.
 * Fields and methods sharing [AndroidScreen] are accessed by reference after [[screen].
 */
internal class ScreenActions(private val screen: AndroidScreen) {

    suspend fun systemCommand(command: String): SystemCommandResult? = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext null
        val result = screen.shell.runSystemCommand(screen.displayId, command)
        SystemCommandResult(result.getInt("exitCode", -1), result.getString("output").orEmpty())
    }

    // ---------- Action ----------

    suspend fun tapRef(ref: String, snapshotId: String): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        val (node, relocatedTo) = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
        val target = screen.ancestorOrSelf(node) { screen.isClickableTarget(it) }
        val rect = Rect().also(node::getBoundsInScreen)
        // Take a look at the screen near the landing point: check boxes or similar small changes, and you won't notice the thick grids on the whole screen
        val spot = rect.centerX() to rect.centerY()
        val touchFallback: suspend (AndroidScreen.EventClock) -> Boolean = { clock ->
            clock.mark()
            screen.touch(screen.pacing.within(rect.left, rect.top, rect.right, rect.bottom))
        }
        if (target == null) return@withContext screen.verified(relocatedTo = relocatedTo, spot = spot) {
            screen.touch(screen.pacing.within(rect.left, rect.top, rect.right, rect.bottom))
        }
        val outward = ClickFallback.mayBeOutward(ScreenReader.labelOf(node), node.viewIdResourceName) ||
            ClickFallback.mayBeOutward(ScreenReader.labelOf(target), target.viewIdResourceName)
        screen.verified(relocatedTo = relocatedTo, fallback = touchFallback, retryWhenUnchanged = !outward, spot = spot) {
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    suspend fun tapXY(x: Int, y: Int): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        screen.verified(fallback = { clock -> screen.clickNodeAt(x, y, clock) }, spot = x to y) { screen.tapAt(x, y) }
    }

    suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        val target = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
        val rect = android.graphics.Rect().also { target.first.getBoundsInScreen(it) }
        screen.verified(relocatedTo = target.second) { doubleTapAt(screen.pacing.within(rect.left, rect.top, rect.right, rect.bottom)) }
    }

    suspend fun doubleTapXY(x: Int, y: Int): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        screen.verified { doubleTapAt(screen.pacing.near(x, y)) }
    }

    /** Long press number: If a control has its own long press action, it will be released; if not, press and hold [[holdMs] in the center of the control. */
    suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        val (node, relocatedTo) = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
        val rect = Rect().also(node::getBoundsInScreen)
        val at = screen.pacing.within(rect.left, rect.top, rect.right, rect.bottom)
        val spot = rect.centerX() to rect.centerY()
        val target = screen.ancestorOrSelf(node) { screen.isLongClickableTarget(it) }
        if (target == null) return@withContext screen.verified(relocatedTo = relocatedTo, spot = spot) { screen.holdAt(at, holdMs) }
        // The controls say you hold down but the screen doesn't change (some apps recognize the hold gesture, and the long press returns success but nothing turns on): press and hold it in place once more.
        // Once the menu is opened, the screen changes; it won't be filled, and you won't open the newly opened menu
        screen.verified(
            relocatedTo = relocatedTo,
            fallback = { clock -> clock.mark(); screen.holdAt(at, holdMs) },
            spot = spot,
        ) { target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) }
    }

    suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        screen.verified(spot = x to y) { screen.holdAt(screen.pacing.near(x, y), holdMs) }
    }

    // Double-clicking can only be used as two strokes in a single gesture: sent in two parts, with the callback delay in the middle possibly exceeding the system's time limit for recognizing double-taps
    internal suspend fun doubleTapAt(at: Pair<Int, Int>): Boolean {
        delay(screen.pacing.approach())
        return screen.a11y.taps(screen.displayId, at.first.toFloat(), at.second.toFloat(), 2, screen.pacing.doublePress(), screen.pacing.doubleGap())
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = DEFAULT_SWIPE_MS): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        screen.verified { screen.drag(listOf(x1 to y1, x2 to y2), durationMs, bow = true) }
    }

    suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        if (paths.isEmpty() || paths.size > 2 || paths.any { it.size < 2 || it.size > 32 }) return@withContext ActionResult.Failed("invalid_gesture")
        screen.verified {
            // One finger follows the drawn path, arranging the pace according to the rhythm; A few fingers moving together only allowed the duration to fluctuate slightly
            if (paths.size == 1) return@verified screen.drag(paths.single(), durationMs, bow = false)
            delay(screen.pacing.approach())
            screen.a11y.gesture(screen.displayId, paths.map(screen::pathOf), screen.pacing.duration(durationMs))
        }
    }

    suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        var relocatedTo: String? = null
        val start = if (ref != null && snapshotId != null) {
            val target = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
            relocatedTo = target.second
            target.first
        } else {
            screen.read().entries.firstOrNull { it.element.scrollable }?.node
        }
        val node = start?.let { screen.ancestorOrSelf(it) { n -> n.isScrollable } }
        if (node == null) {
            // When there are no scrollable controls, use the swipe in the middle of the screen instead
            val cx = screen.screenWidth / 2
            val (from, to) = if (down) screen.screenHeight * 3 / 4 to screen.screenHeight / 4 else screen.screenHeight / 4 to screen.screenHeight * 3 / 4
            val r = swipe(cx, from, cx, to)
            return@withContext if (r is ActionResult.Ok && relocatedTo != null) r.copy(relocated = true, relocatedTo = relocatedTo) else r
        }
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        screen.verified(relocatedTo = relocatedTo) { node.performAction(action) }
    }

    /**
     * When pausing, gently scroll with your hand: in the middle of the scrollable content (info stream, main text) that occupies most of the screen, slowly swipe [fraction] screen height, pause until you hold it, then raise your hand without shaking.
     * Pop the input method, hold the focus in the input box, cover another window (pop-up, floating layer), and don't scroll when there isn't enough scrollable content.
     */
    suspend fun idleScroll(fraction: Double): Boolean = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay || screen.textInput.imeBox() != null || screen.focusedEditable() != null) return@withContext false
        if (ScreenReader.contentWindows(screen.windows()).count { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } > 1) return@withContext false
        val area = screen.read().entries.filter { it.element.scrollable }
            .map { e -> android.graphics.Rect().also { e.node.getBoundsInScreen(it) } }
            .maxByOrNull { it.width().toLong() * it.height() } ?: return@withContext false
        if (area.width().toLong() * area.height() < screen.screenWidth.toLong() * screen.screenHeight * AndroidScreen.IDLE_MIN_AREA) return@withContext false
        val dist = (screen.screenHeight * kotlin.math.abs(fraction)).roundToInt().coerceAtMost(area.height() / 2)
        if (dist < AndroidScreen.IDLE_MIN_PX) return@withContext false
        val cx = area.centerX()
        val mid = area.centerY()
        // Look down (fraction is positive) and swipe your finger upward
        val (from, to) = if (fraction > 0) mid + dist / 2 to mid - dist / 2 else mid - dist / 2 to mid + dist / 2
        screen.drag(listOf(cx to from, cx to to), AndroidScreen.IDLE_SCROLL_MS, bow = true)
    }

    suspend fun back(): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        // Press the key to inject → return control on the dot screen. Downgrade step by step, so that a single point of failure on a device is not considered unavailable as a whole.
        // No longer falls back performGlobalAction (GLOBAL_ACTION_BACK): It works on the screen currently focused on the service; when focused on the main screen, the main screen is dropped by one layer (#789).
        screen.verified(fallback = { clock -> tapBackControl(clock) }) {
            screen.injectKey(KeyEvent.KEYCODE_BACK)
        }
    }

    /** If the back injection is not working, tap the visible return control on the screen. If you can't recognize the return control, it returns false, so don't be hard. */
    internal suspend fun tapBackControl(clock: AndroidScreen.EventClock): Boolean {
        val c = BackAffordance.find(screen.peek().elements, screen.screenWidth, screen.screenHeight) ?: return false
        clock.mark()
        return screen.tapAt(c.centerX, c.centerY)
    }

    suspend fun pressKey(keyCode: Int): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        screen.verified { screen.injectKey(keyCode) }
    }
}
