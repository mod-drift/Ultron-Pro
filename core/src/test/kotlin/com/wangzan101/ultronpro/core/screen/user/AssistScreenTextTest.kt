package com.wangzan101.ultronpro.core.screen.user

import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistScreenTextTest {
    @Test fun linesUseCentresOnTheZeroTo999GridAndSkipSecretsAndOffscreen() {
        val texts = listOf(
            AssistText("The other side: What time is tomorrow?", 0, 400, 500, 500),
            AssistText("I: 10 o'clock", 600, 600, 1000, 700),
            AssistText("hunter2", 0, 800, 1000, 900, secret = true),
            // The one that got out of the screen
            AssistText("Even earlier", 0, -300, 1000, -200),
        )
        val (lines, ocr) = AssistScreenText.lines(texts, width = 1001, height = 2001)
        assertEquals(listOf(ScreenLine("The other side: What time is tomorrow?", 250, 225), ScreenLine("I: 10 o'clock", 799, 325)), lines)
        assertEquals(false, ocr)
    }

    @Test fun emptyStructureTakesRecognisedText() {
        val ocr = listOf(VisibleTextLine("Pay now", listOf(100, 500, 300, 520)))
        val (lines, fromOcr) = AssistScreenText.lines(emptyList(), 1080, 2400, ocr)
        assertEquals(listOf(ScreenLine("Pay now", 200, 510)), lines)
        assertTrue(fromOcr)
    }
}
