package com.wangzan101.ultronpro.cap.phone.a11y

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.wangzan101.ultronpro.core.cap.phone.WheelDrags
import com.wangzan101.ultronpro.core.cap.phone.WheelMath
import com.wangzan101.ultronpro.core.cap.phone.WheelSteps
import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import com.wangzan101.ultronpro.core.screen.uistate.WheelOutcome
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Turn a scroll wheel to a value and complete it in a single call. Try what the controls can do in order (if you can, do it; if not, move on to the next one):
 * 1. The scroll wheel contains input boxes (the original number wheel did): directly enter the value to make it lose focus and confirm it, then read back;
 * 2. The scroll wheel can smoothly "roll forward/backward" (the original number wheel moved one position at a time): read the current value, set the direction and number by [WheelSteps], roll in batches, and read back each batch;
 * 3. None of them work (the app's own scroll wheel): Read the items visible in this column (if you can't read them, recognize the text on the screen), estimate the height of one bar and the current value, then drag slowly on this column
 *    (Don't shake it, so you don't turn your head), read it back and then correct; If the value doesn't move, drag it further and switch faster, then try again. If it still doesn't move, report not_moving and return the model.
 *
 * The assigned number can be the scroll wheel or a specific item it displays (usually the selected item): in this case, the scroll wheel is the column aligned horizontally with that item,
 * Other parallel scroll wheels in the same block (the next to the clock) are not read or dragged.
 * Reading values, dragging, and interface silence are all injected by [AndroidScreen]; here we focus only on the steps.
 */
internal class WheelDriver(
    private val width: Int,
    private val height: Int,
    /** Wait until the interface remains continuously quiet, at most wait for capMs. */
    private val quiet: suspend (quietMs: Long, capMs: Long) -> Unit,
    /** One finger drags along these points (pixels): [slow] when set to true, drag slowly, then release and stop, holding without shaking; false, like a person, quickly swipe once. */
    private val drag: suspend (points: List<Pair<Int, Int>>, slow: Boolean) -> Boolean,
    /** Recognize the characters on the screen (coordinates 0–999); Not null. */
    private val ocr: suspend () -> List<VisibleTextLine>?,
    /** On this screen, the input method popped up. */
    private val imeShown: () -> Boolean,
    /** Click to return (Collapse Input Method). */
    private val back: () -> Boolean,
) {
    private var attempts = 0

    /** One-time reading: the selected item [current] (not read as null) and the number of items visible in this column (from top to bottom), [selected] is the index of the selected item. */
    private class Reading(val current: String?, val items: List<WheelMath.Item>, val selected: Int) {
        val texts get() = items.map { it.text }
    }

    /**
     * The column to rotate: read down from [root], only recognize horizontal strokes falling on [left]: [right] Terms; [mid] is the center line of the selected square;
     * [rowHeight] is the fallback when you can't overestimate a single square (when you get a single item, it is its own height).
     */
    private class Column(val root: AccessibilityNodeInfo, val box: Rect, val left: Int, val right: Int, val mid: Int, val rowHeight: Int)

    suspend fun set(start: AccessibilityNodeInfo, value: String): WheelOutcome {
        val startBox = Rect().also(start::getBoundsInScreen)
        if (startBox.isEmpty) return outcome(false, null, null, "none", "not_a_wheel")
        val wheel = scrollableWheel(start, startBox)
        val col = columnOf(start, startBox, wheel)
        var now = read(col)
        val from = now.current
        if (from == null && now.items.size < 2) {
            val scrollable = wheel != null || start.isScrollable
            return outcome(false, null, null, "none", if (scrollable) "unknown_value" else "not_a_wheel")
        }
        if (WheelMath.matches(from, value)) return outcome(true, from, from, "none")

        // 1. Direct input
        editableOf(wheel ?: start)?.let { field ->
            if (typeInto(field, value)) {
                now = settled(col)
                if (WheelMath.matches(now.current, value)) return outcome(true, now.current, from, "text")
            }
        }

        // 2. Seamless scrolling
        if (wheel != null && canStep(wheel)) {
            val steps = WheelSteps(value, cap = MAX_STEPS)
            var stopped: String? = null
            var rechecks = 0
            loop@ while (true) {
                when (val s = steps.next(now.current, now.texts)) {
                    WheelSteps.Step.Done -> {
                        // When reading the target, the scroll wheel may still move: stop steadily and check again; if not, keep rolling
                        now = settled(col)
                        if (WheelMath.matches(now.current, value)) return outcome(true, now.current, from, "actions")
                        if (++rechecks > MAX_RECHECKS) { stopped = "not_reached"; break@loop }
                    }
                    is WheelSteps.Step.Stop -> { stopped = s.reason; break@loop }
                    is WheelSteps.Step.Act -> {
                        val action = if (s.forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        var done = 0
                        repeat(s.count) { if (wheel.performAction(action)) done++ }
                        attempts += s.count
                        quiet(STEP_QUIET_MS, STEP_CAP_MS)
                        wheel.refresh()
                        now = settled(col)
                        // No rolling at all: This side is done (or this side won't roll)
                        if (done == 0 && !WheelMath.matches(now.current, value)) { stopped = "at_end"; break@loop }
                    }
                }
            }
            if (stopped == "at_end" || stopped == "unknown_value") return outcome(false, now.current, from, "actions", stopped)
        }

        // 3. Drag
        return dragTo(col, value, from, now)
    }

    private suspend fun dragTo(col: Column, value: String, from: String?, first: Reading): WheelOutcome {
        var now = first
        val plan = WheelDrags(value, rowHeight = col.rowHeight)
        var dragged = 0
        var rechecks = 0
        while (true) {
            when (val s = plan.next(now.texts, now.selected, now.items.map { it.centerY }, dragged)) {
                WheelDrags.Step.Done -> {
                    // Stop steadily and check again (after releasing, the scroll wheel will stick to the nearest slot)
                    now = settled(col)
                    if (WheelMath.matches(now.current, value)) return outcome(true, now.current, from, "drag")
                    if (++rechecks > MAX_RECHECKS) return outcome(false, now.current, from, "drag", "not_reached")
                }
                is WheelDrags.Step.Stop -> return outcome(false, now.current, from, "drag", s.reason)
                is WheelDrags.Step.Drag -> {
                    dragged = dragSteps(col, now, s.steps, plan.itemHeight, s.boost, s.slow)
                        ?: return outcome(false, now.current, from, "drag", "not_reached")
                    now = settled(col)
                }
            }
        }
    }

    /**
     * Drag [steps] cells (positive digits up = forward) on this column, multiplying each cell by [itemHeight] and multiplying by [boost]; Returns the pixel your finger actually passed on (positive if moving up),
     * Cannot drag out to null. Place your finger on the horizontal center of this column, drag it up, starting from the lower part of this column, or dragging it down from the upper part, to drag out this column (without lifting the finger,
     * The scroll wheel follows as usual), and is only clipped inside the screen.
     */
    private suspend fun dragSteps(col: Column, r: Reading, steps: Int, itemHeight: Int, boost: Double, slow: Boolean): Int? {
        val h = itemHeight.coerceAtLeast(1)
        val x = r.items.map { it.centerX }.sorted().getOrNull(r.items.size / 2) ?: (col.left + col.right) / 2
        val top = r.items.minOfOrNull { it.centerY - h / 2 } ?: (col.mid - h / 2)
        val bottom = r.items.maxOfOrNull { it.centerY + h / 2 } ?: (col.mid + h / 2)
        val maxDrag = maxOf(bottom - top - h, h * MIN_DRAG_ROWS)
        var dragged = 0
        for (piece in WheelMath.drags(steps, h, maxDrag)) {
            val len = maxOf((abs(piece) * boost).roundToInt(), MIN_DRAG_PX)
            val up = piece > 0
            val y0 = (if (up) bottom - h / 2 else top + h / 2).coerceIn(maxOf(top + 1, 1), minOf(bottom - 1, height - 2).coerceAtLeast(maxOf(top + 1, 1)))
            val y1 = (if (up) y0 - len else y0 + len).coerceIn(1, height - 2)
            if (!drag(listOf(x.coerceIn(0, width - 1) to y0, x.coerceIn(0, width - 1) to y1), slow)) return null
            attempts++
            dragged += y0 - y1
            quiet(DRAG_QUIET_MS, DRAG_CAP_MS)
        }
        return dragged
    }

    /** Write the value into the input box in the scroll wheel and confirm (when the focus is lost, the original scroll wheel is set according to the input value); Therefore, the pop-up input method is put away. */
    private suspend fun typeInto(field: AccessibilityNodeInfo, value: String): Boolean {
        val imeBefore = imeShown()
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        val set = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        attempts++
        field.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        quiet(STEP_QUIET_MS, STEP_CAP_MS)
        if (!imeBefore && imeShown()) {
            back()
            quiet(STEP_QUIET_MS, STEP_CAP_MS)
        }
        return set
    }

    // ---------- Read ----------

    /**
     * Reading after stopping: After scrolling or dragging, the scroll wheel will spin for a while and snap to the nearest square (the original number wheel animation lasts about 0.3 seconds).
     * Accessibility incidents may not necessarily occur. After reading [SETTLE_MS] twice in a row, the value is the same only when it is considered stable, with a maximum of [MAX_SETTLE_READS] reads.
     */
    private suspend fun settled(col: Column): Reading {
        var last = read(col)
        repeat(MAX_SETTLE_READS - 1) {
            delay(SETTLE_MS)
            val again = read(col)
            if (again.current == last.current) return again
            last = again
        }
        return last
    }

    private suspend fun read(col: Column): Reading {
        col.root.refresh()
        col.root.getBoundsInScreen(col.box)
        val found = treeItems(col)
        if (found.isNotEmpty()) {
            val h = WheelMath.itemHeight(found.map { it.centerY })
            val anchor = WheelMath.selectedIndex(found, col.mid, h)
            val items = if (anchor >= 0) WheelMath.column(found, anchor) else found
            val i = WheelMath.selectedIndex(items, col.mid, WheelMath.itemHeight(items.map { it.centerY }) ?: h)
            if (i >= 0) return Reading(items[i].text, items, i)
            // If no item covers the middle line: it may be that the middle cell was not reported (only the two boxes above and below), so the middle cell is inferred from the two adjacent items;
            // If pushing is not possible, it returns to the item closest to the midline
            val below = items.indexOfFirst { it.centerY > col.mid }
            val mid = (if (below > 0) WheelMath.between(items[below - 1].text, items[below].text) else null) ?: run {
                val j = WheelMath.selected(items.map { it.centerY }, col.mid, WheelMath.itemHeight(items.map { it.centerY }) ?: h)
                return Reading(items.getOrNull(j)?.text, items, j)
            }
            val withMid = items.toMutableList().apply {
                add(below, WheelMath.Item(mid, (items[below - 1].centerX + items[below].centerX) / 2, col.mid, selected = true))
            }
            return Reading(mid, withMid, below)
        }
        // Scroll wheel you drew yourself: recognize the characters in this column
        val lines = ocr().orEmpty().mapNotNull { l ->
            val cx = px((l.bounds[0] + l.bounds[2]) / 2, width)
            val cy = px((l.bounds[1] + l.bounds[3]) / 2, height)
            if (!col.box.contains(cx, cy) || cx !in col.left..col.right || l.text.isBlank() || l.text.trim().length > MAX_ITEM_CHARS) null
            else WheelMath.Item(l.text.trim(), cx, cy)
        }.sortedBy { it.centerY }
        val i = WheelMath.selected(lines.map { it.centerY }, col.mid, WheelMath.itemHeight(lines.map { it.centerY }))
        return Reading(lines.getOrNull(i)?.text, lines, i)
    }

    /** The items in this column that are visible and marked (look down a few levels), from top to bottom; The same item is not repeated. */
    private fun treeItems(col: Column): List<WheelMath.Item> {
        val out = mutableListOf<WheelMath.Item>()
        val r = Rect()
        fun add(n: AccessibilityNodeInfo): Boolean {
            val label = itemLabel(n) ?: return false
            n.getBoundsInScreen(r)
            if (r.isEmpty || !col.box.contains(r.centerX(), r.centerY()) || r.centerX() !in col.left..col.right) return false
            if (out.none { it.text == label && abs(it.centerY - r.centerY()) < 4 }) out += WheelMath.Item(label, r.centerX(), r.centerY(), n.isSelected, r.height())
            return true
        }
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                if (!c.isVisibleToUser) continue
                if (!add(c) && depth < MAX_DOWN) walk(c, depth + 1)
            }
        }
        if (col.root.childCount == 0) add(col.root) else walk(col.root, 0)
        return out.sortedBy { it.centerY }
    }

    /** Name of an item; If the system reports a separately reported status (such as "Selected"), if it is included in the name, remove it first. Anything too long doesn't count as a single item. */
    private fun itemLabel(n: AccessibilityNodeInfo): String? {
        var label = ScreenReader.ownLabel(n) ?: return null
        // stateDescription only appears on Android 11; Earlier systems did not report status separately.
        val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) n.stateDescription?.toString()?.trim() else null
        if (!state.isNullOrEmpty() && label != state && label.contains(state)) {
            label = label.replace(state, "").trim { it.isWhitespace() || !it.isLetterOrDigit() }.ifEmpty { label }
        }
        return label.takeIf { it.length <= MAX_ITEM_CHARS }
    }

    // ---------- Recognizing the Scroll Wheel ----------

    /**
     * Scroll wheel that can roll without obstacles: the node itself, the one that can roll a few layers up (when given an item in the wheel), or the one found below;
     * The scroll you find above should be horizontally placed right in the center of the given item (the entire scroll area covers several side by side scroll wheels, so you can't scroll them around). Not null.
     */
    private fun scrollableWheel(start: AccessibilityNodeInfo, startBox: Rect): AccessibilityNodeInfo? {
        if (scrollable(start)) return start
        start.ancestors(MAX_UP).firstOrNull(::scrollable)?.let { p ->
            val r = Rect().also(p::getBoundsInScreen)
            return p.takeIf { r.centerX() in startBox.left..startBox.right }
        }
        return start.breadthFirst(MAX_WHEEL_SEARCH).firstOrNull(::scrollable)
    }

    /**
     * The column to read. What is given is a roller (which can roll) or contains several items inside: that's it. It was given one item (often like this when drawing your own scroll wheel):
     * Look up to the nearest layer where the horizontally aligned items have at least three items. Only items aligned horizontally with it are recognized, so the adjacent scroll wheel is excluded.
     */
    private fun columnOf(start: AccessibilityNodeInfo, startBox: Rect, wheel: AccessibilityNodeInfo?): Column {
        val ownHeight = startBox.height().coerceAtLeast(1)
        if (wheel != null && wheel != start && Rect().also(wheel::getBoundsInScreen).let { it.width() <= startBox.width() * 2 }) {
            // It gives you an item in the scroll wheel, which is only one column wide: read the entire scroll wheel
            val box = Rect().also(wheel::getBoundsInScreen)
            return Column(wheel, box, box.left, box.right, startBox.centerY(), ownHeight)
        }
        if (start.childCount > 0) {
            val own = Column(start, Rect(startBox), startBox.left, startBox.right, startBox.centerY(), startBox.height() / ASSUMED_ROWS)
            if (treeItems(own).size >= 2) return own
        }
        var best: Column? = null
        for (p in start.ancestors(MAX_UP)) {
            val box = Rect().also(p::getBoundsInScreen)
            val c = Column(p, box, startBox.left, startBox.right, startBox.centerY(), ownHeight)
            val n = treeItems(c).size
            if (n >= 3) return c
            if (n >= 2 && best == null) best = c
        }
        return best ?: Column(start, Rect(startBox), startBox.left, startBox.right, startBox.centerY(), ownHeight)
    }

    private fun scrollable(n: AccessibilityNodeInfo): Boolean = n.isScrollable || canStep(n)

    private fun canStep(n: AccessibilityNodeInfo): Boolean = n.actionList.any {
        it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
    }

    /** The scroll wheel itself or the input box inside (the middle cell of the original number scroll wheel was the one). */
    private fun editableOf(wheel: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (wheel.isEditable) return wheel
        for (i in 0 until wheel.childCount) {
            val c = wheel.getChild(i) ?: continue
            if (c.isEditable && c.isVisibleToUser) return c
        }
        return null
    }

    private fun px(n: Int, size: Int) = (n * (size - 1) / 999.0).roundToInt()

    private fun outcome(reached: Boolean, value: String?, from: String?, method: String, error: String? = null) =
        WheelOutcome(reached, WheelMath.clean(value), WheelMath.clean(from), attempts, method, if (reached) null else error ?: "not_reached")

    private companion object {
        const val MAX_STEPS = 80
        const val MAX_UP = 5
        /** Looking for scroll wheels to scroll down, you can look at so many nodes. */
        const val MAX_WHEEL_SEARCH = 60
        const val MAX_DOWN = 4
        /** The name of a item often carries a status word ('Selected, 21'), which is a bit more relaxed. */
        const val MAX_ITEM_CHARS = 24
        /** If you can't estimate more than one slot, count it as one screen and five elements. */
        const val ASSUMED_ROWS = 5
        /** You can drag at least this many frames at once (you can still drag when the list only reads one or two items), at least this many pixels (dragging too short will be treated as a click). */
        const val MIN_DRAG_ROWS = 3
        const val MIN_DRAG_PX = 48
        /** Judgment of stable pause: After such a long time, read twice in a row with the same value; Read it a few times at most; After reading the target, it stops steadily but is off, at most continuing to turn a few more times. */
        const val SETTLE_MS = 350L
        const val MAX_SETTLE_READS = 5
        const val MAX_RECHECKS = 2
        const val STEP_QUIET_MS = 150L
        const val STEP_CAP_MS = 700L
        const val DRAG_QUIET_MS = 300L
        const val DRAG_CAP_MS = 1_500L
    }
}
