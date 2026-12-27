package com.wangzan101.ultronpro.core.cap.phone

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The algorithm of the wheel selector (which rotates one grid at a time or another for time, date, region, etc.) is unrelated to how you rotate: recognizing values, calculating direction and number of spaces, estimating how high a grid is.
 * Ports are moved to the right position in a single tool call, so you don't need to look at each frame in the model.
 *
 * "Forward" means the value on the wheel moves backward (the next item moves to the middle, and the number usually increases); Whether the value increases is corrected by the value it reads.
 */
object WheelMath {
    private val ONLY_NUMBER = Regex("""^-?\d{1,6}$""")
    private val LEADING_NUMBER = Regex("""^\D{0,3}?(\d{1,6})(?!\d)""")
    private val DIGITS = Regex("""(?<!\d)\d{1,6}(?!\d)""")
    /** Punctuation marks separating values and status words ("selected" ......) and units within the text of a single item. */
    private val SEPARATORS = Regex("""[,\uff0c\u3001:\uff1a;\uff1b|/()\uff08\uff09\[\]\u3010\u3011<>\u300a\u300b\u00b7\u2022]+""")

    /** For text comparison: remove whitespace, convert full-width numbers to half-width, ignore case and case. */
    fun normalize(s: String): String = buildString {
        for (c in s.trim()) when {
            c.isWhitespace() -> Unit
            c in '\uff10'..'\uff19' -> append('0' + (c - '\uff10'))
            else -> append(c.lowercaseChar())
        }
    }

    /**
     * Integer in the displayed text: "09" → 9, "9 o'clock"/"9 o'clock" → 9, "2026" → 2026, "Week 3" → 3;
     * Accessibility names often include status words before and after the value ("Selected, 21", "Selected, 21", "21 (selected)"), and when the entire paragraph has only one number, it is the name.
     * If there are several numbers, take the first near the beginning (if the first three characters are null); No number is null.
     */
    fun number(s: String?): Int? {
        val t = s?.let(::normalize)?.ifEmpty { null } ?: return null
        if (ONLY_NUMBER.matches(t)) return t.toIntOrNull()
        DIGITS.findAll(t).toList().singleOrNull()?.let { return it.value.toIntOrNull() }
        return LEADING_NUMBER.find(t)?.groupValues?.get(1)?.toIntOrNull()
    }

    /** Several sections cut by punctuation (processed as [normalize]): "Selected, 21" → [Selected, 21]. */
    fun segments(s: String): List<String> = normalize(s).split(SEPARATORS).filter { it.isNotEmpty() }

    /**
     * Values reported to the model: if the name contains a status word, only the value segment is left ("Selected, 21" → "21", "Selected, 21" → "21");
     * If you can't cut the only segment with a number, leave it as is (don't guess which segment is a status word).
     */
    fun clean(label: String?): String? {
        val t = label?.trim()?.ifEmpty { null } ?: return null
        val parts = t.split(SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return t
        return parts.filter { p -> p.any { it.isDigit() || it in '\uff10'..'\uff19' } }.singleOrNull() ?: t
    }

    /** The goal itself is a number ("9", "09", "2026"), not a number of words. */
    fun numericTarget(target: String): Int? = normalize(target).takeIf(ONLY_NUMBER::matches)?.toIntOrNull()

    /**
     * The scroll wheel now shows [shown], is it the [target]]: When the target is a pure number, it is a fractional ratio ("09" means "9", "40 points" means "40"),
     * "Selected, 21" means "21"); Otherwise, the text is the same, or the displayed (or a section cut by punctuation) starts or ends with the target ("Beijing" to "Beijing").
     */
    fun matches(shown: String?, target: String): Boolean {
        val s = shown?.let(::normalize)?.ifEmpty { null } ?: return false
        val t = normalize(target).ifEmpty { return false }
        numericTarget(target)?.let { return number(s) == it }
        fun affix(x: String) = x == t || x.startsWith(t) || x.endsWith(t)
        return affix(s) || segments(s).any(::affix)
    }

    /**
     * Several items visible from top to bottom estimate the length of the loop: the number shows a "decrease downward" (... 58 59 00 01...), cycle length = maximum value before breakpoint − minimum value after breakpoint + 1;
     * I can't see that the loop (all increasing, not numeric, too little) is null.
     */
    fun modulus(visible: List<String>): Int? {
        val n = visible.map { number(it) ?: return null }
        if (n.size < 2) return null
        val drops = (1 until n.size).filter { n[it] < n[it - 1] }
        if (drops.size != 1) return null
        val i = drops.single()
        return (n.subList(0, i).max() - n.subList(i, n.size).min() + 1).takeIf { it >= 2 }
    }

    /** From [current] to [target]] you need to move a few blocks toward the side with the larger number (toward the smaller negative number): if the loop length [modulus] is known, take the side closest to it. */
    fun distance(current: Int, target: Int, modulus: Int?): Int {
        val d = target - current
        if (modulus == null || modulus < 2) return d
        val m = ((d % modulus) + modulus) % modulus
        return if (m <= modulus / 2) m else m - modulus
    }

    /** The number moves from [before] to [after] (when the loop length is known, 59→0 is +1, not −59); The number is not null. */
    fun moved(before: String?, after: String?, modulus: Int?): Int? {
        val b = number(before) ?: return null
        val a = number(after) ?: return null
        return distance(b, a, modulus)
    }

    /** How high is one grid: take the median of the spacing between the centers of adjacent items; If fewer than two terms and spacing too small, null. */
    fun itemHeight(centers: List<Int>): Int? {
        val sorted = centers.sorted()
        val gaps = (1 until sorted.size).map { sorted[it] - sorted[it - 1] }.filter { it > 2 }
        if (gaps.isEmpty()) return null
        return gaps.sorted()[gaps.size / 2]
    }

    /**
     * Selected item: Only one item marked as selected ([Item.selected], accessible isSelected) is it; When everything carries its own height,
     * The item that covers the middle line [centerY] within your own upper and lower range (if none are covered, it is -1: the middle cell is not reported, so the upper and lower neighbors are not used as filling);
     * Otherwise, press [selected] to find the middle line.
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
     * When the middle line cell is not reported (some scroll wheels only show the top and bottom squares), and the two adjacent terms are counting, the text in the middle cell is:
     * The difference of 2 is the number sandwiched in the middle; When the difference is much greater, only the port that has been rotated once is recognized (59 and 1 are 0 in between, 22 and 0 are 23, 12 and 2 are 1 in between,
     * The middle of 11 and 1 is 12, and the middle of 1 and 59 is 0). When the hour hand of 1–12 is not reported in the 12 square, the top and bottom are 11 and 1, so you cannot use 'minus one on the smaller side' to make it 0
     * (0 is not on this wheel); Arranged backwards (1 on top, 11 below) is also 12. Write according to the item above (unit; If there is zero supplementation above or below, then add zero supplementation); Cannot push to null.
     */
    fun between(above: String, below: String): String? {
        val a = number(above) ?: return null
        val b = number(below) ?: return null
        val mid = when {
            abs(b - a) == 2 -> (a + b) / 2
            // 1–12:11 and 1 are 12 in between. It must be placed before "the smaller side minus one," otherwise it will be pushed to zero
            (a == 11 && b == 1) || (a == 1 && b == 11) -> 12
            b < a && b <= 2 -> if (b >= 1) b - 1 else a + 1
            a < b && a <= 2 -> if (a >= 1) a - 1 else b + 1
            else -> return null
        }
        if (mid < 0) return null
        val token = DIGITS.find(above.trim())?.value ?: return null
        val other = DIGITS.find(below.trim())?.value.orEmpty()
        // The zero-filling wheel (with items starting with 0 at the top and bottom, such as 09 or 01) still completes zeros to the same width
        val padded = listOf(token, other).any { it.length > 1 && it.startsWith('0') }
        return above.trim().replaceFirst(token, if (padded) mid.toString().padStart(token.length, '0') else mid.toString())
    }

    /**
     * Among the items from top to bottom, the segment where the [anchor] item forms a row with roughly equal spacing: titles and buttons above and below the scroll wheel in the same block are not counted.
     * The height of one cell is calculated by the smaller spacing between it and adjacent items above and below it. If there are fewer than three items and you can't estimate how high it is by one block, return as is.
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

    /** The subscript of the term on the median [centerY]: the center closest to the median; If the distance exceeds more than half a grid (without a direct centerline), it is -1. */
    fun selected(centers: List<Int>, centerY: Int, itemHeight: Int?): Int {
        val best = centers.indices.minByOrNull { abs(centers[it] - centerY) } ?: return -1
        if (itemHeight != null && abs(centers[best] - centerY) > itemHeight * 0.75) return -1
        return best
    }

    /**
     * How many steps forward to reach (negative backward): when the target is within the visible items, the difference in position is calculated (the lower part is forward); When both the target and the selected are numbers, the difference is calculated by the number difference
     * (If you can see the cycle, move closer to the side; if you can't see it in front of you, use the [knownModulus]]; [increasingForward] When false, advance decreases);
     * None of these works (text list, target not in sight) is null.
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
     * Move the [steps] grid to drag the distance (pixels, positive finger drag up = forward), one frame [itemHeight]; One delay should not exceed [maxDrag]; if exceeded, it is divided into several times.
     * Returns the distance for each drag.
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

    /** Items visible in the scroll wheel: text and center (pixels); [selected] Accessibility marked and selected; [height] How tall is it itself (not sure if it's 0). */
    data class Item(val text: String, val centerX: Int, val centerY: Int, val selected: Boolean = false, val height: Int = 0)

    /**
     * A container that can roll vertically looks like a roller, better to miss or not: three to nine terms, each with a short value (no more than [MAX_ITEM_CHARS] characters), and different from each other,
     * All are arranged at the center of the container's lateral layout (deviating less than 15% of the width), evenly spaced from top to bottom (maximum spacing less than 1.5 times the minimum).
     * The short tabs and chat lists on the settings page on the left row don't look like it.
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

    /** Dragging [dragged] pixels actually rotated [[moved] grid: how high is one frame actually performed; Not converted to null. */
    fun calibrated(dragged: Int, moved: Int): Int? =
        if (moved == 0) null else abs((dragged.toDouble() / moved).roundToInt()).takeIf { it > 2 }
}

/**
 * Next steps when turning the wheel with Barrier-Free "Forward/Backward": After each batch, input the value you read, and it will tell you how to roll a few more times or stop.
 * What is turned in one batch is not necessarily a single cell (the list scrolls one page), so after each batch, recalculate based on the value read:
 * - Target is number: determine direction and number based on the difference in numbers; The first time you read back, check whether "forward" has become larger or smaller; If the value stops, it means this side is at the end and the target is not within the range, stop;
 *   Jump over the target several times (more than one frame at a time, can't stop accurately), then pause and leave it to drag for calibration.
 * - The goal is text: positional differences right in front of your eyes; If it's not there, swipe forward one by one; when it reaches the end, flip it around, both ends stop.
 */
class WheelSteps(private val target: String, private val cap: Int = 80, private val burst: Int = 5) {
    sealed interface Step {
        data object Done : Step
        /** Roll down to [forward] and [count]. */
        data class Act(val forward: Boolean, val count: Int) : Step
        /**
         * Stop: [reason] for at_end (it's over, the target isn't on this side), not_moving (the wheel in the loop doesn't move), cap (rolled too much),
         * overshoot (unable to stop accurately), unknown_value (no readable value).
         */
        data class Stop(val reason: String) : Step
    }

    /** So far, I've rolled a few times. */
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

    /** After the previous batch: the selected value [current] and the visible items [[visible] (from top to bottom). The first time I tuned, I hadn't been rolling yet. */
    fun next(current: String?, visible: List<String> = emptyList()): Step {
        if (WheelMath.matches(current, target)) return Step.Done
        if (current == null) return Step.Stop("unknown_value")
        WheelMath.modulus(visible)?.let { modulus = it }
        val prev = lastAct
        val unchanged = prev != null && current == last
        if (actions >= cap) return Step.Stop("cap")
        if (numeric != null && WheelMath.number(current) != null) {
            if (prev != null) {
                // Zhi Bu Dong: You can see the cycle wheel has no head, meaning it didn't work this time, not the end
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
            // Just past the target and walking back: one step after another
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
 * Next step when dragging the scroll wheel (drawn by the app itself, not accessible scrolling): After each drag, you submit the column you read back. It tells you how to drag a few more spaces, how to drag, or stop.
 * - Press [WheelMath.stepsTo] to fix the number (numbers are divided by the difference to show which side the loop is approaching; remember the loop length you saw before); The first time you turn, watch 'drag up'
 *   Whether it gets bigger or smaller, calibrate how high one grid is based on the actual number of turns used.
 * - Dragging the value and not moving does not mean it is the end: only when the loop cannot be seen and there are no terms left on the desired side is the end (at_end); Otherwise, this strike wouldn't work,
 *   Next time, change the speed (if it's only one square off, drag it a bit farther), and keep [maxStill] unmoving for not_moving.
 * - Text list, target not in sight: flip through several visible items at once and swipe to one side; when you reach the end, reverse the other way, stopping at both ends.
 */
class WheelDrags(private val target: String, rowHeight: Int, private val maxMoves: Int = 5, private val maxStill: Int = 3) {
    sealed interface Step {
        data object Done : Step
        /** Drag across the [steps] grid (positive fingers up = forward), multiply the distance by [boost]; [slow] Slow to drag and not shake off, otherwise quickly swipe quickly. */
        data class Drag(val steps: Int, val boost: Double, val slow: Boolean) : Step
        /** Stop: [reason] is at_end, not_moving, not_reached (after several rounds of spinning but not reaching, or counting the number but not having this value), unknown_value. */
        data class Stop(val reason: String) : Step
    }

    /** How high is one frame (pixels): first estimate by the visible parameters, then calibrate according to the actual number of frames rotated. */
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
     * After the previous drag: this column has several items from top to bottom [items], the vertical axis of their respective centers [centers], the subscript of the selected item [selected] (if not found, it is -1),
     * and the pixel your finger actually passes on [dragged] (upward is positive; The first adjustment was not delayed yet, so 0 is given).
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
        // Calculating by number means already up but not matched: this value is not on the wheel (for example, finding 75 in 0–59)
        if (planned == 0) return Step.Stop("not_reached")
        lastScanning = planned == null
        val steps = planned ?: ((items.size - 1).coerceAtLeast(1) * if (scanForward) 1 else -1)
        last = current
        // If the previous move didn't work: try switching to a faster and slower pace and try again; If you're just one notch apart, drag shorter, then a bit farther (don't add more if you drag too much, so you don't turn around and misalign the calibration when you act together).
        val boost = if (abs(steps) <= 1) 1.0 + BOOST * still else 1.0
        return Step.Drag(steps, boost, slow = still % 2 == 0).also { lastDrag = it }
    }

    /** You can't see the loop; if you go toward the direction (moving forward is below), there are no more terms. */
    private fun atEnd(items: List<String>, selected: Int, forward: Boolean): Boolean {
        if (modulus != null || items.size < 2 || selected !in items.indices) return false
        return if (forward) selected == items.lastIndex else selected == 0
    }

    private companion object {
        const val BOOST = 0.6
    }
}
