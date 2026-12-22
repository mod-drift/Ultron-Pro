package com.wangzan101.ultronpro.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Chinese alignment is only between words and words, and it is [cjkGapRanges] that determines where to spread it. */
class JustifiedTextTest {
    private fun ranges(text: String) = cjkGapRanges(text, 0, text.length)

    @Test
    fun gapsBetweenHanCharacters() {
        // There's a 3 next to the four words
        assertEquals(listOf(0..0, 1..1, 2..2), ranges("Medium Text Number"))
    }

    @Test
    fun noGapsAroundPunctuation() {
        // "and" on both sides: Chinese points with full angles, and then it's gone
        assertEquals(listOf(0..0), ranges("Chinese, word"))
    }

    @Test
    fun noGapsAroundLatinAndDigits() {
        assertEquals(emptyList<IntRange>(), ranges("App123"))
        // The Chinese word is not in the same place as English, and the English word is not to be drawn apart
        assertEquals(emptyList<IntRange>(), ranges("PDF read"))
        assertEquals(listOf(1..1), ranges("a Chinese b"))
    }

    @Test
    fun kanaCounted() {
        assertEquals(listOf(0..0, 1..1, 2..2), ranges("Zenium"))
    }

    @Test
    fun surrogatePairsStayWhole() {
        // The extension of the B area is a proxy
        val text = "𠀀𠀁" // 𠀀𠀁
        assertEquals(listOf(0..1), ranges(text))
    }

    @Test
    fun clampedToLineWindow() {
        val text = "One, two, three, four, five"
        assertEquals(listOf(1..1, 2..2), cjkGapRanges(text, 1, 4))
    }
}
