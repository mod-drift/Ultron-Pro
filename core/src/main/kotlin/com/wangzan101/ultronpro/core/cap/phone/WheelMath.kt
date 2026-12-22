package com.wangzan101.ultronpro.core.cap.phone

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The algorithm of the wheel selector (which rotates one frame at a time, date, region, etc.) has nothing to do with how to rotate: recognize the value, calculate the direction and number of cells, and estimate the height of one cell.
 * The port is moved into place as it is in one tool call, no need to look at the model frame by frame.
 *
 * "Go forward" means moving back on the wheel (the next one moves to the middle, the numbers usually get bigger); is it the value correction that was read back?
 */
object WheelMath {
    private val ONLY_NUMBER = Regex("""^-?\d{1,6}$""")
    private val LEADING_NUMBER = Regex("""^\D{0,3}?(\d{1,6})(?!\d)""")
    private val DIGITS = Regex("""(?<!\d)\d{1,6}(?!\d)""")
    /** The text of a given article contains values and status words ( "selected" selected...), and the points of the unit separated. */
    private val SEPARATORS = Regex("""[,，、:：;；|/()（）\[\]【】<>《》·•]+""")

    /** To compare text: remove blanks, replace full-width numbers with half-width, and ignore case. */
    fun normalize(s: String): String = buildString {
        for (c in s.trim()) when {
            c.isWhitespace() -> Unit
            c in '０'..'９' -> append('0' + (c - '０'))
            else -> append(c.lowercaseChar())
        }
    }

    /**
     * The integer number in the text shown: "09" → 9, "/" →9" →9, "2026" →2026, "3rd week" →3;
     * Accessible names often have status words before and after the value ("Selected, 21", "Selected, 21", "21 (selected)"), and this is it when there is only one number in the entire paragraph.
     * When there are several numbers, the first one near the beginning is taken (if there are more than three characters in the front, it is null); if there is no number, it is null.
     */
    fun number(s: String?): Int? {
        val t = s?.let(::normalize)?.ifEmpty { null } ?: return null
        if (ONLY_NUMBER.matches(t)) return t.toIntOrNull()
        DIGITS.findAll(t).toList().singleOrNull()?.let { return it.value.toIntOrNull() }
        return LEADING_NUMBER.find(t)?.groupValues?.get(1)?.toIntOrNull()
    }

    /** Several segments cut by punctuation (processed by [normalize]): "Selected, 21" → [Selected, 21]. */
    fun segments(s: String): List<String> = normalize(s).split(SEPARATORS).filter { it.isNotEmpty() }

    /**
     * Value reported to the model: When the name contains a status word, only the value segment is left ("Selected, 21" → "21", "Selected, 21" → "21");
     * If you cannot cut out the only paragraph with numbers, leave it as it is (the text value does not guess which paragraph is the status word).
     */
    fun clean(label: String?): String? {
        val t = label?.trim()?.ifEmpty { null } ?: return null
        val parts = t.split(SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return t
        return parts.filter { p -> p.any { it.isDigit() || it in '０'..'９' } }.singleOrNull() ?: t
    }

    /** The target is a number in itself (9, 09, ２０２６), not a text with a number. */
    fun numericTarget(target: String): Int? = normalize(target).takeIf(ONLY_NUMBER::matches)?.toIntOrNull()

    /**
     * Is the [shown] displayed on the wheel at the moment the desired [target]: when the target is a pure number, press the numerical ratio ("09" is "9", "40 minutes" is "40",
     * "KK0KT" is "21" if selected; otherwise, the text is identical, or the display (or a section cut by a point) begins with the target at the end of the / ( "Beijing City" versus "Beijing".
     */
    fun matches(shown: String?, target: String): Boolean {
        val s = shown?.let(::normalize)?.ifEmpty { null } ?: return false
        val t = normalize(target).ifEmpty { return false }
        numericTarget(target)?.let { return number(s) == it }
        fun affix(x: String) = x == t || x.startsWith(t) || x.endsWith(t)
        return affix(s) || segments(s).any(::affix)
    }

    /**
     * Several of the upper-down readings estimate the length of the cycle:There's a "lower down" in the numbers.(…58 59 00 01…),Cycle length = Maximum value before breakpoint − Minimal value after breakpoint + 1;
     * Can't see the loop.(It's all incremental, not numerical, too little.)Yes null。
     */
    fun modulus(visible: List<String>): Int? {
        val n = visible.map { number(it) ?: return null }
        if (n.size < 2) return null
        val drops = (1 until n.size).filter { n[it] < n[it - 1] }
        if (drops.size != 1) return null
        val i = drops.single()
        return (n.subList(0, i).max() - n.subList(i, n.size).min() + 1).takeIf { it >= 2 }
    }

    /** How many squares to go from [current] to [target] to the side with larger numbers (negative numbers to the side with smaller numbers): When the loop length [modulus] is known, take the closest side. */
    fun distance(current: Int, target: Int, modulus: Int?): Int {
        val d = target - current
        if (modulus == null || modulus < 2) return d
        val m = ((d % modulus) + modulus) % modulus
        return if (m <= modulus / 2) m else m - modulus
    }

    /** How many spaces does the number go from [before] to [after] (when the loop length is known, 59→0 is +1, not −59); if it is not a number, it is null. */
    fun moved(before: String?, after: String?, modulus: Int?): Int? {
        val b = number(before) ?: return null
        val a = number(after) ?: return null
        return distance(b, a, modulus)
    }

    /** How high is one grid: take the median distance between the centers of adjacent items; if there are less than two items and the distance is too small, it will be null. */
    fun itemHeight(centers: List<Int>): Int? {
        val sorted = centers.sorted()
        val gaps = (1 until sorted.size).map { sorted[it] - sorted[it - 1] }.filter { it > 2 }
        if (gaps.isEmpty()) return null
        return gaps.sorted()[gaps.size / 2]
    }

    /**
     * The selected item: There is only one item marked selected ([Item.selected], accessible isSelected); when each item has its own height,
     * It is the item whose upper and lower range covers the center line [centerY] (not covered is -1: the middle square is not reported, and the upper and lower neighbors are not used to charge);
     * Otherwise press [selected] to find the center line.
     */
    fun selectedIndex(items: List<Item>, centerY: Int, itemHeight: Int?): Int {
        items.indices.filter { items[it].selected }.singleOrNull()?.let { return it }
        if (items.isNotEmpty() && items.all { it.height > 0 }) {
            return items.indices.filter { abs(items[it].centerY - centerY) * 2 <= items[it].height }
                .minByOrNull { abs(items[it].centerY - centerY) } ?: -1
        }
        return selected(items.map { it.centerY }, centerY, itemHeight)
    }

    /**
     * The grid on the center line is not reported (some rollers only report the upper and lower grids). The two items immediately above and below are counting hours. The text in the middle grid:
     * The difference between upper and lower 2 is the number sandwiched in the middle; when the difference is much greater, only the interface that has been rotated once will be recognized (the middle between 59 and 1 is 0, the middle between 22 and 0 is 23, the middle between 12 and 2 is 1,
     * 11 and 1 are between 12,1 and 59. 1-12 clockwise on 12 when it is not reported 11 and 1, cannot be pushed to 0 by "minus one"
     * (0 is not on this roller); arranged backwards (1 on top, 11 on bottom) is also 12. The writing method is as above (unit; if there are zeros at the top and bottom, add zeros); if it cannot be deduced, it is null.
     */
    fun between(above: String, below: String): String? {
        val a = number(above) ?: return null
        val b = number(below) ?: return null
        val mid = when {
            abs(b - a) == 2 -> (a + b) / 2
            // 1-12:11 and 1 are between 12. You have to line up before "Small One" or you'll push 0
            (a == 11 && b == 1) || (a == 1 && b == 11) -> 12
            b < a && b <= 2 -> if (b >= 1) b - 1 else a + 1
            a < b && a <= 2 -> if (a >= 1) a - 1 else b + 1
            else -> return null
        }
        if (mid < 0) return null
        val token = DIGITS.find(above.trim())?.value ?: return null
        val other = DIGITS.find(below.trim())?.value.orEmpty()
        // Zero-plus wheel (one top and one below starts with 0, e. g. 09, 01) also fills zero to the same width
        val padded = listOf(token, other).any { it.length > 1 && it.startsWith('0') }
        return above.trim().replaceFirst(token, if (padded) mid.toString().padStart(token.length, '0') else mid.toString())
    }

    /**
     * Among the several items from top to bottom, the section that is in a row with the [anchor] item and has a similar distance: the titles and buttons above and below the scroll wheel in the same block are not included.
     * The height of a grid is calculated based on the distance between it and the adjacent items above and below (whichever is smaller). If there are less than three items and the height of one block cannot be estimated, return it as it is.
     */
    fun column(items: List<Item>, anchor: Int): List<Item> {
        if (items.size < 3 || anchor !in items.indices) return items
        val near = listOfNotNull(
            items.getOrNull(anchor - 1)?.let { items[anchor].centerY - it.centerY },
            items.getOrNull(anchor + 1)?.let { it.centerY - items[anchor].centerY },
        ).filter { it > 2 }
        val h = near.minOrNull() ?: return items
        fun even(gap: Int) = gap > h * 0.4 && gap < h * 1.8
        var lo = anchor
        var hi = anchor
        while (lo > 0 && even(items[lo].centerY - items[lo - 1].centerY)) lo--
        while (hi < items.lastIndex && even(items[hi + 1].centerY - items[hi].centerY)) hi++
        return items.subList(lo, hi + 1)
    }

    /** The subscript of the item on the center line [centerY]: the center is closest to the center line; if it is more than half a square away (not facing the center line), it is -1. */
    fun selected(centers: List<Int>, centerY: Int, itemHeight: Int?): Int {
        val best = centers.indices.minByOrNull { abs(centers[it] - centerY) } ?: return -1
        if (itemHeight != null && abs(centers[best] - centerY) > itemHeight * 0.75) return -1
        return best
    }

    /**
     * How many spaces do you need to turn forward to arrive (negative numbers go backwards): when the target is among the several items that can be seen, the calculation is based on the position difference (the following is forward); when the target and the selected ones are both numbers, the calculation is based on the number difference
     * (See the side of the loop that is approaching, and the previous [knownModulus] that was seen when it was not visible; the [increasingForward] moves down to the false;
     * None (text list, target is not in front of you) is null.
     */
    fun stepsTo(visible: List<String>, selectedIndex: Int, target: String, increasingForward: Boolean = true, knownModulus: Int? = null): Int? {
        if (selectedIndex !in visible.indices) return null
        visible.indexOfFirst { matches(it, target) }.takeIf { it >= 0 }?.let { return it - selectedIndex }
        val t = numericTarget(target) ?: return null
        val cur = number(visible[selectedIndex]) ?: return null
        val d = distance(cur, t, modulus(visible) ?: knownModulus)
        return if (increasingForward) d else -d
    }

    /**
     * The distance to be dragged to turn the [steps] grid (pixels, positive finger drag up = move forward), one grid [itemHeight]; dragging cannot exceed [maxDrag] at one time, and it will be divided into several times if it exceeds.
     * Returns the distance of each drag.
     */
    fun drags(steps: Int, itemHeight: Int, maxDrag: Int): List<Int> {
        if (steps == 0 || itemHeight <= 0) return emptyList()
        val perDrag = (maxDrag / itemHeight).coerceAtLeast(1)
        val sign = if (steps > 0) 1 else -1
        val out = mutableListOf<Int>()
        var left = abs(steps)
        while (left > 0) {
            val n = minOf(left, perDrag)
            out += sign * n * itemHeight
            left -= n
        }
        return out
    }

    /** One item visible in the scroll wheel: text and center (pixels); [selected] barrier-free selection; [height] how high it is (I don’t know if it is 0). */
    data class Item(val text: String, val centerX: Int, val centerY: Int, val selected: Boolean = false, val height: Int = 0)

    /**
     * Whether a container that can be scrolled vertically looks like a scroll wheel, I would rather miss it than identify it: three to nine items, each item is a short value (no more than [MAX_ITEM_CHARS] characters), different from each other,
     * All are in the positive middle of the horizontal packaging (deviation from 15% below width), and lined from the top to the bottom at equal intervals (less than twice the maximum space of 1.5).
     * The short tabs and chat lists on the left row of the settings page are nothing like it.
     */
    fun looksLikeWheel(items: List<Item>, left: Int, right: Int): Boolean {
        if (items.size !in 3..9 || right <= left) return false
        val texts = items.map { normalize(it.text) }
        if (texts.any { it.isEmpty() || it.length > MAX_ITEM_CHARS } || texts.toSet().size != texts.size) return false
        val mid = (left + right) / 2.0
        if (items.any { abs(it.centerX - mid) > (right - left) * 0.15 }) return false
        val ys = items.map { it.centerY }
        if (ys.zipWithNext().any { (a, b) -> b <= a }) return false
        val gaps = ys.zipWithNext { a, b -> b - a }
        return gaps.max() < gaps.min() * 1.5
    }

    private const val MAX_ITEM_CHARS = 8

    /** The dragged [dragged] pixel is actually rotated by the [moved] grid: the actual height of one grid; not converted to null. */
    fun calibrated(dragged: Int, moved: Int): Int? =
        if (moved == 0) null else abs((dragged.toDouble() / moved).roundToInt()).takeIf { it > 2 }
}

/**
 * Next step in the roller wheel of the accessible "/ rolls backwards": each batch is followed by the value of the readback, which says which side to roll, or stop.
 * It is not necessarily one cell that is transferred at one time (the list is scrolled one page at a time), so it is recalculated according to the value read back after each batch:
 * - The target is: to set the direction and lower number by number; to see whether the first reading is to be larger or smaller; to show whether the value is not moving; and to stop when the target is out of range;
 *   Several times (more than one cell, no one) were crossed and stopped and were dragged to calibration.
 * - The target is text: when it is in front of you, press the position difference; when it is not there, scan forward one by one, and when it reaches the end, scan in reverse until both ends are reached.
 */
class WheelSteps(private val target: String, private val cap: Int = 80, private val burst: Int = 5) {
    sealed interface Step {
        data object Done : Step
        /** Roll [count] toward [forward]. */
        data class Act(val forward: Boolean, val count: Int) : Step
        /**
         * Stop: [reason] is at_end (the end, the target is not on this side), not_moving (the cycle wheel has not rolled), cap (it has rolled too many times),
         * overshoot (cannot stop), unknown_value (cannot read value).
         */
        data class Stop(val reason: String) : Step
    }

    /** A few rolls so far. */
    var actions: Int = 0
        private set
    private val numeric = WheelMath.numericTarget(target)
    private var increasingForward = true
    private var calibrated = false
    private var modulus: Int? = null
    private var last: String? = null
    private var lastAct: Step.Act? = null
    private var reversals = 0
    private var scanForward = true
    private var scanReversed = false

    /** After the previous batch: the value selected at this moment [current] and the several items visible [visible] (from top to bottom). It didn’t roll over the first time I adjusted it. */
    fun next(current: String?, visible: List<String> = emptyList()): Step {
        if (WheelMath.matches(current, target)) return Step.Done
        if (current == null) return Step.Stop("unknown_value")
        WheelMath.modulus(visible)?.let { modulus = it }
        val prev = lastAct
        val unchanged = prev != null && current == last
        if (actions >= cap) return Step.Stop("cap")
        if (numeric != null && WheelMath.number(current) != null) {
            if (prev != null) {
                // The value does not move: It can be seen that the circulating wheel has no end. It does not work this time, not the end.
                if (unchanged) return Step.Stop(if (modulus != null) "not_moving" else "at_end")
                val moved = WheelMath.moved(last, current, modulus)
                if (!calibrated && moved != null && moved != 0) {
                    calibrated = true
                    if ((moved > 0) != prev.forward) increasingForward = false
                }
            }
            val d = WheelMath.distance(WheelMath.number(current)!!, numeric, modulus).let { if (increasingForward) it else -it }
            val forward = d > 0
            val turned = prev != null && forward != prev.forward
            if (turned && ++reversals > 3) return Step.Stop("overshoot")
            // Just crossed the target back: a little bit
            val n = if (turned) 1 else minOf(abs(d), burst)
            return act(forward, n.coerceAtMost(cap - actions), current)
        }
        val sel = visible.indexOfFirst { it == current }
        val at = visible.indexOfFirst { WheelMath.matches(it, target) }
        if (sel >= 0 && at >= 0) return act(at > sel, minOf(abs(at - sel), burst, cap - actions), current)
        if (unchanged) {
            if (scanReversed) return Step.Stop("at_end")
            scanReversed = true
            scanForward = !scanForward
        }
        return act(scanForward, 1, current)
    }

    private fun act(forward: Boolean, count: Int, current: String?): Step {
        val a = Step.Act(forward, count.coerceAtLeast(1))
        last = current
        lastAct = a
        actions += a.count
        return a
    }
}

/**
 * The next step when dragging the scroll wheel (drawn by the App itself and cannot be scrolled without any obstacles): After each dragging, hand in the column read back, and it will tell you how many more spaces to drag, how to drag, or to stop.
 * - Press [WheelMath.stepsTo] flat (numbers by number, the side of the loop that is close, the length of the cycle that was seen earlier); look "traw up" when you first turn
 * Whether it becomes larger or smaller, the height of one grid is calibrated according to the actual number of grids rotated.
 * - Dragging the value without moving does not mean that it has reached the end: it is considered the end (at_end) only when the loop cannot be seen and there is no item in the direction you want to go to; otherwise it will not work this time.
 * Next time, change the speed (if the difference is only one frame, drag it further), and report not_moving after [maxStill] times.
 * - Text list, the target is not in front of you: scroll through the few items you can see at one time and swipe to one side, then reverse it when you reach the end, and stop at both ends.
 */
class WheelDrags(private val target: String, rowHeight: Int, private val maxMoves: Int = 5, private val maxStill: Int = 3) {
    sealed interface Step {
        data object Done : Step
        /** Drag through the [steps] grid (positive finger pointing up = move forward), multiply the distance by [boost]; [slow] drag slowly without shaking, otherwise swipe quickly. */
        data class Drag(val steps: Int, val boost: Double, val slow: Boolean) : Step
        /** Stop: [reason] is at_end, not_moving, not_reached (it has not been reached after a few rounds, or it has been calculated according to the number but does not have this value), unknown_value. */
        data class Stop(val reason: String) : Step
    }

    /** How high is one grid (in pixels): First, estimate based on the results obtained, then rotate and calibrate based on the actual number of grids rotated. */
    var itemHeight: Int = rowHeight.coerceAtLeast(1)
        private set
    private val numeric = WheelMath.numericTarget(target)
    private var started = false
    private var increasingForward = true
    private var directionKnown = false
    private var modulus: Int? = null
    private var last: String? = null
    private var lastDrag: Step.Drag? = null
    private var lastScanning = false
    private var scanForward = true
    private var scanReversed = false
    private var moves = 0
    private var still = 0

    /**
     * After the drag just now: several [items] in this column from top to bottom, the ordinate of each center [centers], the subscript of the selected item [selected] (-1 if not found),
     * and the pixels actually traveled by the finger [dragged] (up is positive; the first adjustment has not been dragged, give 0).
     */
    fun next(items: List<String>, selected: Int, centers: List<Int> = emptyList(), dragged: Int = 0): Step {
        val current = items.getOrNull(selected)
        if (WheelMath.matches(current, target)) return Step.Done
        if (items.isEmpty()) return Step.Stop("unknown_value")
        if (!started) {
            started = true
            WheelMath.itemHeight(centers)?.let { itemHeight = it }
        }
        WheelMath.modulus(items)?.let { modulus = it }
        val prev = lastDrag
        if (prev != null) {
            if (current != last) {
                still = 0
                moves++
                val moved = WheelMath.moved(last, current, modulus)
                if (moved != null && moved != 0) {
                    if (!directionKnown && numeric != null) {
                        directionKnown = true
                        if ((moved > 0) != (dragged > 0)) increasingForward = false
                    }
                    WheelMath.calibrated(dragged, moved)?.let { itemHeight = it }
                }
            } else if (atEnd(items, selected, forward = prev.steps > 0)) {
                if (!lastScanning || scanReversed) return Step.Stop("at_end")
                scanReversed = true
                scanForward = !scanForward
            } else {
                still++
            }
        }
        if (still >= maxStill) return Step.Stop("not_moving")
        if (moves >= maxMoves) return Step.Stop("not_reached")
        val planned = WheelMath.stepsTo(items, selected, target, increasingForward, modulus)
        // The number has arrived but it's not true: it's not on the wheel
        if (planned == 0) return Step.Stop("not_reached")
        lastScanning = planned == null
        val steps = planned ?: ((items.size - 1).coerceAtLeast(1) * if (scanForward) 1 else -1)
        last = current
        // It didn't work: a new one came back, a shorter one, a bit longer
        val boost = if (abs(steps) <= 1) 1.0 + BOOST * still else 1.0
        return Step.Drag(steps, boost, slow = still % 2 == 0).also { lastDrag = it }
    }

    /** Can't see the cycle. The way to where it's going is gone. */
    private fun atEnd(items: List<String>, selected: Int, forward: Boolean): Boolean {
        if (modulus != null || items.size < 2 || selected !in items.indices) return false
        return if (forward) selected == items.lastIndex else selected == 0
    }

    private companion object {
        const val BOOST = 0.6
    }
}
