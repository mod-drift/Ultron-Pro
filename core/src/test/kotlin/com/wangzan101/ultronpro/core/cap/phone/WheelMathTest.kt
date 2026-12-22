package com.wangzan101.ultronpro.core.cap.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelMathTest {
    @Test fun numbersOnWheelItems() {
        assertEquals(9, WheelMath.number("09"))
        assertEquals(9, WheelMath.number("9 a.m"))
        assertEquals(9, WheelMath.number(" 9 points "))
        assertEquals(2026, WheelMath.number("2026"))
        assertEquals(40, WheelMath.number("４０"))
        assertEquals(3, WheelMath.number("Week 3"))
        assertNull(WheelMath.number("a.m"))
        assertNull(WheelMath.number(""))
        assertNull(WheelMath.number(null))
    }

    @Test fun matchingNumbersIgnoresPaddingAndUnits() {
        assertTrue(WheelMath.matches("09", "9"))
        assertTrue(WheelMath.matches("9", "09"))
        assertTrue(WheelMath.matches("40 minutes", "40"))
        assertTrue(WheelMath.matches("2026", "2026"))
        assertFalse(WheelMath.matches("19", "9"))
        assertFalse(WheelMath.matches("4", "40"))
        assertFalse(WheelMath.matches(null, "9"))
    }

    /** The name of the user is always a state word or unit for the selected barrier-free name: "KK0KT" "Selected, 21" "21" (selected) "21 point". */
    @Test fun valueIsFoundInsideLabelsWithStateWords() {
        assertEquals(21, WheelMath.number("Selected, 21"))
        assertEquals(21, WheelMath.number("Selected, 21"))
        assertEquals(21, WheelMath.number("21 (selected)"))
        assertEquals(21, WheelMath.number("21:00"))
        assertEquals(9, WheelMath.number("Selected, 09"))
        assertTrue(WheelMath.matches("Selected, 21", "21"))
        assertTrue(WheelMath.matches("Selected, 21", "21"))
        assertTrue(WheelMath.matches("Selected, 07", "7"))
        assertFalse(WheelMath.matches("Selected, 21", "1"))
        assertTrue(WheelMath.matches("Selected, afternoon", "p.m"))
        assertTrue(WheelMath.matches("Afternoon (selected)", "p.m"))
        assertFalse(WheelMath.matches("Selected, morning", "p.m"))
        // The value of the model is only that part
        assertEquals("21", WheelMath.clean("Selected, 21"))
        assertEquals("21", WheelMath.clean("Selected, 21"))
        assertEquals("21", WheelMath.clean("21 (selected)"))
        assertEquals("21:00", WheelMath.clean("21:00"))
        assertEquals("Selected, afternoon", WheelMath.clean("Selected, afternoon"))
        assertEquals(null, WheelMath.clean(null))
    }

    /** The clock on the real machine: 24 hours, two wheel cycles, the selected item is "Selected, 21", top and bottom, 20, 22. */
    @Test fun stepsFromASelectedLabelWithStatePrefix() {
        val near = listOf("20", "Selected, 21", "22")
        // Can not see the loop by number difference (go back to 14, and the wheel of circulation can also arrive)
        assertEquals(-14, WheelMath.stepsTo(near, 1, "7"))
        // You have seen the 0–23 cycle before, or you can see 23 → 0: the side you are approaching, 10 blocks forward
        assertEquals(10, WheelMath.stepsTo(near, 1, "7", knownModulus = 24))
        assertEquals(10, WheelMath.stepsTo(listOf("18", "19", "20", "Selected, 21", "22", "23", "0"), 3, "7"))
        // Det.: 21 → 25 Forward 4
        assertEquals(4, WheelMath.stepsTo(near, 1, "25"))
        assertEquals(1, WheelMath.stepsTo(listOf("Selected, 21", "22"), 0, "22"))
        assertEquals(-1, WheelMath.stepsTo(listOf("Twenty o'clock", "21:00", "Twenty-two"), 1, "20"))
    }

    @Test fun selectedItemPrefersTheSelectedFlag() {
        val items = listOf(WheelMath.Item("20", 100, 100), WheelMath.Item("Selected, 21", 100, 180, selected = true), WheelMath.Item("22", 100, 260))
        assertEquals(1, WheelMath.selectedIndex(items, 260, 80))
        // No selection marked: on the middle line
        assertEquals(2, WheelMath.selectedIndex(items.map { it.copy(selected = false) }, 260, 80))
    }

    /**
     * The original number wheel sometimes only reports the upper and lower grids (39, 41), and the middle grid is not reported: the neighbor (39) closest to the center line cannot be selected.
     * Stopping at 40 that way also reads 39. When each item has a height, only the one covering the center line will be recognized; if not, press the upper and lower items to push out the middle line.
     */
    @Test fun missingCenterItemIsNotReplacedByANeighbour() {
        val pair = listOf(WheelMath.Item("39", 100, 100, height = 120), WheelMath.Item("41", 100, 340, height = 120))
        assertEquals(-1, WheelMath.selectedIndex(pair, 220, 240))
        val three = listOf(pair[0], WheelMath.Item("40", 100, 220, height = 80), pair[1])
        assertEquals(1, WheelMath.selectedIndex(three, 220, 120))
        assertEquals("40", WheelMath.between("39", "41"))
        assertEquals("00", WheelMath.between("59", "01"))
        assertEquals("23", WheelMath.between("22", "0"))
        assertEquals("0", WheelMath.between("23", "1"))
        assertEquals("1", WheelMath.between("12", "2"))
        assertEquals("12", WheelMath.between("11", "1"))
        assertEquals("12", WheelMath.between("1", "11"))
        assertEquals("Twelve o'clock", WheelMath.between("Eleven o'clock", "One o'clock"))
        assertEquals("0", WheelMath.between("1", "59"))
        assertEquals("0900", WheelMath.between("Eight o'clock", "Ten o'clock"))
        assertEquals(null, WheelMath.between("39", "40"))
        assertEquals(null, WheelMath.between("5", "30"))
        assertEquals(null, WheelMath.between("a.m", "p.m"))
    }

    @Test fun columnDropsTitlesAndButtonsAroundTheWheel() {
        val items = listOf(
            WheelMath.Item("Hours", 100, 20),
            WheelMath.Item("20", 100, 300), WheelMath.Item("21", 100, 380), WheelMath.Item("22", 100, 460),
            WheelMath.Item("Sure", 100, 900),
        )
        assertEquals(listOf("20", "21", "22"), WheelMath.column(items, 2).map { it.text })
        assertEquals(items.take(2), WheelMath.column(items.take(2), 1))
    }

    @Test fun matchingTextIsWholeOrAffix() {
        assertTrue(WheelMath.matches("Beijing", "Beijing"))
        assertTrue(WheelMath.matches("PM", "pm"))
        assertTrue(WheelMath.matches("p.m", "p.m"))
        assertFalse(WheelMath.matches("a.m", "p.m"))
        assertFalse(WheelMath.matches("Nanking", "Beijing"))
    }

    @Test fun wrapLengthFromVisibleItems() {
        assertEquals(60, WheelMath.modulus(listOf("58", "59", "00", "01", "02")))
        assertEquals(24, WheelMath.modulus(listOf("22", "23", "0", "1")))
        assertEquals(12, WheelMath.modulus(listOf("11", "12", "1", "2")))
        assertNull(WheelMath.modulus(listOf("07", "08", "09")))
        assertNull(WheelMath.modulus(listOf("a.m", "p.m")))
        assertNull(WheelMath.modulus(listOf("5")))
    }

    @Test fun distanceTakesTheShortWayRoundWhenItWraps() {
        assertEquals(40, WheelMath.distance(0, 40, null))
        assertEquals(-20, WheelMath.distance(0, 40, 60))
        assertEquals(2, WheelMath.distance(59, 1, 60))
        assertEquals(-3, WheelMath.distance(2, 23, 24))
        assertEquals(10, WheelMath.distance(2026, 2036, null))
        assertEquals(0, WheelMath.distance(7, 7, 60))
    }

    @Test fun movedAcrossTheWrapIsOneStep() {
        assertEquals(1, WheelMath.moved("59", "00", 60))
        assertEquals(-59, WheelMath.moved("59", "00", null))
        assertNull(WheelMath.moved("a.m", "p.m", null))
    }

    @Test fun itemHeightIsTheMedianGap() {
        assertEquals(100, WheelMath.itemHeight(listOf(300, 100, 200, 400)))
        assertEquals(100, WheelMath.itemHeight(listOf(100, 200, 300, 600)))
        assertNull(WheelMath.itemHeight(listOf(100)))
        assertNull(WheelMath.itemHeight(emptyList()))
    }

    @Test fun selectedIsTheItemOnTheCenterLine() {
        assertEquals(2, WheelMath.selected(listOf(100, 200, 300, 400, 500), 310, 100))
        // No right-to-right middle line
        assertEquals(-1, WheelMath.selected(listOf(100, 200), 900, 100))
        assertEquals(-1, WheelMath.selected(emptyList(), 0, null))
    }

    @Test fun stepsToVisibleTargetFollowsPosition() {
        val visible = listOf("a.m", "p.m")
        assertEquals(1, WheelMath.stepsTo(visible, 0, "p.m"))
        assertEquals(-1, WheelMath.stepsTo(visible, 1, "a.m"))
        // Number: Target is placed in front of the scene, not in the difference (one side of the circle that can be seen to be close)
        assertEquals(2, WheelMath.stepsTo(listOf("07", "08", "09", "10", "11"), 2, "11"))
        assertEquals(31, WheelMath.stepsTo(listOf("07", "08", "09", "10", "11"), 2, "40"))
        assertEquals(-19, WheelMath.stepsTo(listOf("58", "59", "00", "01", "02"), 2, "41"))
        assertEquals(-31, WheelMath.stepsTo(listOf("07", "08", "09", "10", "11"), 2, "40", increasingForward = false))
        // Text list, target not present: unknown
        assertNull(WheelMath.stepsTo(listOf("Beijing", "Tianjin!", "Shanghai"), 1, "Guangzhou"))
        assertNull(WheelMath.stepsTo(listOf("07"), 5, "9"))
    }

    @Test fun dragsSplitIntoWheelSizedPieces() {
        assertEquals(listOf(300), WheelMath.drags(3, 100, 400))
        assertEquals(listOf(400, 400, 200), WheelMath.drags(10, 100, 450))
        assertEquals(listOf(-200), WheelMath.drags(-2, 100, 400))
        assertEquals(emptyList<Int>(), WheelMath.drags(0, 100, 400))
        //Drag at least one cell at a time
        assertEquals(listOf(100, 100), WheelMath.drags(2, 100, 50))
    }

    @Test fun calibrationFromWhatADragActuallyMoved() {
        assertEquals(120, WheelMath.calibrated(600, 5))
        assertEquals(120, WheelMath.calibrated(-600, -5))
        assertNull(WheelMath.calibrated(600, 0))
    }

    @Test fun wheelShapeIsShortCenteredEvenlySpacedValues() {
        fun items(vararg t: String, x: Int = 500, gap: Int = 100) = t.mapIndexed { i, s -> WheelMath.Item(s, x, 200 + i * gap) }
        assertTrue(WheelMath.looksLikeWheel(items("08", "09", "10", "11", "12"), 400, 600))
        assertTrue(WheelMath.looksLikeWheel(items("a.m", "p.m", "Night"), 400, 600))
        // Left row setup, too long text, repeat, too few, too little space to count
        assertFalse(WheelMath.looksLikeWheel(items("Wi-Fi", "Bluetooth", "Show", x = 120), 0, 1000))
        assertFalse(WheelMath.looksLikeWheel(items("I'll be meeting at 3:00 this afternoon", "Okay", "Copy that"), 400, 600))
        assertFalse(WheelMath.looksLikeWheel(items("1", "1", "1"), 400, 600))
        assertFalse(WheelMath.looksLikeWheel(items("1", "2"), 400, 600))
        assertFalse(WheelMath.looksLikeWheel(listOf(WheelMath.Item("1", 500, 100), WheelMath.Item("2", 500, 200), WheelMath.Item("3", 500, 500)), 400, 600))
    }
}
