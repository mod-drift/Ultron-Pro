package com.wangzan101.ultronpro.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Test

/** Number normalization shared by memory verification and skill desensitization: decimal numbers written in different languages must fall into the same string of ASCII. */
class NumberTextTest {
    @Test fun separatesAndCollapsesAsciiDigits() {
        assertEquals("13800138000", NumberText.collapse("138 0013 8000"))
        assertEquals("1234", NumberText.collapse("1,234"))
        assertEquals("123", NumberText.collapse("1.2.3"))
        assertEquals("12345", NumberText.collapse("１２３４５"))
    }

    @Test fun chineseDigitRunsCollapseToAscii() {
        assertEquals("13800138000", NumberText.collapse("One, eight, eight, one, three, eight, zero"))
        assertEquals("Ten thousand", NumberText.collapse("Ten thousand"))
    }

    @Test fun nonAsciiDecimalDigitsAreNormalizedBeforeCollapsing() {
        assertEquals("123456", NumberText.collapse("١٢٣ ٤٥٦"))   // Arabic-Indic
        assertEquals("123456", NumberText.collapse("۱۲۳ ۴۵۶"))   // Extended Arabic-Indic (Persian)
        assertEquals("123456", NumberText.collapse("१२३ ४५६"))   // Devanagari
        assertEquals("123456", NumberText.collapse("１２３ ４５６")) // fullwidth, separated
        assertEquals("13800138000", NumberText.collapse("١٣٨ 0013 ٨٠٠٠"))
    }

    @Test fun shortGroupsAndPlainTextStayAsTheyAre() {
        assertEquals("1 2", NumberText.collapse("1 2"))
        assertEquals("Authentication code ab12", NumberText.collapse("Authentication code ab12"))
        assertEquals("", NumberText.collapse(""))
    }
}
