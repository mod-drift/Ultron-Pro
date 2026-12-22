package com.wangzan101.ultronpro.core.screen.user

import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class UserScreenTest {
    private val zone = ZoneOffset.UTC
    private val at = 1_761_624_120_000L

    @Test fun composeAndParse() {
        val text = UserScreenMessage.compose("s1", " Is there a hole in the third?? ")
        assertEquals("[[screen:s1]]\nIs there a hole in the third??", text)
        val p = UserScreenMessage.parse(text)
        assertEquals(listOf("s1"), p.screens)
        assertEquals("Is there a hole in the third??", p.words)
        assertEquals("[[screen:s1]]", UserScreenMessage.compose("s1", ""))
        assertEquals("", UserScreenMessage.parse("[[screen:s1]]").words)
    }

    @Test fun ordinaryTextAndAttachmentsAreNotScreens() {
        val text = "Look at this.\nAnnex:/workspace/inbox/a.jpg(12 KB)"
        assertFalse(UserScreenMessage.has(text))
        assertEquals(text, UserScreenMessage.parse(text).words)
        // It doesn't count in the middle of the sentence.
        assertFalse(UserScreenMessage.has("I did. [[screen:s1]] The words."))
    }

    @Test fun saidSentences() {
        val s = UserScreen("s1", at, "com.example.pay", "Payments")
        assertEquals("The user just captured the screen they are looking at (Payments, Oct 28 04:02), with no words.", UserScreenPrompt.said("s1", s, "", zone))
        assertEquals("The user just captured the screen they are looking at (Payments, Oct 28 04:02), with these words: Remember that.", UserScreenPrompt.said("s1", s, "Remember that.", zone))
        assertTrue(UserScreenPrompt.said("s1", s.copy(blocked = true), "", zone).contains("does not allow screenshots"))
        assertTrue(UserScreenPrompt.said("s9", null, "", zone).contains("no longer available"))
    }

    @Test fun earlierLine() {
        val s = UserScreen("s1", at, "com.example.pay", "Payments", lines = listOf(ScreenLine("Payment successful", 500, 200), ScreenLine("¥38.50", 500, 260)))
        assertEquals("(Screen s1 the user sent earlier: Payments, Oct 28 04:02; the screen begins with 「Payment successful ¥38.50」)", UserScreenPrompt.earlier("s1", s, zone))
        assertTrue(UserScreenPrompt.earlier("s1", s.copy(lines = emptyList()), zone).contains("no text was read"))
        assertTrue(UserScreenPrompt.earlier("s1", s.copy(blocked = true), zone).contains("does not allow screenshots"))
        val long = s.copy(lines = listOf(ScreenLine("Word".repeat(100), 0, 0)))
        assertEquals(UserScreenPrompt.GIST_CHARS + 1, UserScreenPrompt.gist(long)!!.length)
    }

    @Test fun appFallsBackToPackage() {
        assertEquals("com.example.pay", UserScreen("s", 0, "com.example.pay", null).app)
        assertEquals(UserScreen.UNKNOWN_APP, UserScreen("s", 0, null, null).app)
    }

    @Test fun jsonRoundTrip() {
        val s = UserScreen("s1", at, "com.example.pay", "Payments", blocked = false, lines = listOf(ScreenLine("Payment successful", 500, 200)), fromOcr = true)
        assertEquals(s, UserScreenJson.decode(UserScreenJson.encode(s)))
        assertNull(UserScreenJson.decode("not json"))
    }

    /** Same as the reading port.:Central is pixels.(Press 1080×2400),bounds United 0–999;[x]/[y]/[w]/[h] Press both 0–999 Here.。 */
    private fun el(name: String, x: Int, y: Int, secret: Boolean = false, w: Int = 100, h: Int = 20) =
        UiElement("r", "TextView", name, Math.round(x * 1079 / 999.0).toInt(), Math.round(y * 2399 / 999.0).toInt(),
            listOf(x - w / 2, y - h / 2, x + w / 2, y + h / 2), null, false, false, false, secret = secret)

    @Test fun linesFromTreeAndOcrTopToBottomLeftToRight() {
        val snap = ScreenSnapshot("u", "com.example.chat", listOf(el("On the right.", 800, 300), el("On the left.", 200, 302), el("Password", 500, 500, secret = true)), 1080, 2400)
        val ocr = listOf(
            VisibleTextLine("The words in the picture.", listOf(100, 600, 400, 640)),
            VisibleTextLine("12:30", listOf(20, 2, 120, 20)),
        )
        val (lines, fromOcr) = UserScreenText.lines(snap, ocr, top = 30, bottom = 960)
        assertEquals(listOf("On the left.", "On the right.", "The words in the picture."), lines.map { it.text })
        // The center of the model is... 0–999,Not pixels.
        assertEquals(200, lines[0].x)
        assertEquals(302, lines[0].y)
        assertTrue(fromOcr)
        val (treeOnly, noOcr) = UserScreenText.lines(snap, null)
        assertEquals(2, treeOnly.size)
        assertFalse(noOcr)
    }

    @Test fun rowThatOnlyJoinsItsChildrenIsLeftOut() {
        // Line Settings:The whole line is called the two words in it.,Only those two paragraphs in it.(There's room for each other.);You keep your name when you have your own.
        val snap = ScreenSnapshot("u", "com.example.settings", listOf(
            el("WLAN Home network.", 500, 400, w = 900, h = 60), el("WLAN", 250, 400), el("Home network.", 800, 400),
            el("Mobile Network", 500, 500, w = 900, h = 60), el("Mobile Network", 280, 500),
            el("Bluetooth.,Open", 500, 600, w = 900, h = 60), el("Bluetooth.", 250, 600),
        ), 1080, 2400)
        val (lines, _) = UserScreenText.lines(snap, null)
        assertEquals(listOf("WLAN", "Home network.", "Mobile Network", "Bluetooth.", "Bluetooth.,Open"), lines.map { it.text })
    }

    @Test fun poorTreeNeedsOcr() {
        assertTrue(UserScreenText.needsOcr(ScreenSnapshot("u", "com.example.chat", emptyList(), 1080, 2400)))
        val rich = (0 until 10).map { el("I'm sorry. $it Okay.", 500, 50 + it * 80) }
        assertFalse(UserScreenText.needsOcr(ScreenSnapshot("u", "com.example.chat", rich, 1080, 2400)))
    }

    // emoji Two units:Not half of the cut in between.(The model reads a question mark.),Back up.
    @Test fun theEarlierScreenGistIsNotCutInsideAnEmoji() {
        val s = UserScreen("s1", at, "com.example.chat", "Chat", lines = listOf(ScreenLine("Word".repeat(39) + "🎉Happy birthday.", 500, 200)))
        assertEquals("Word".repeat(39) + "…", UserScreenPrompt.gist(s))
    }

    @Test fun aLongLineIsNotCutInsideAnEmoji() {
        val snap = ScreenSnapshot("u", "com.example.chat", listOf(el("Word".repeat(199) + "🎉There's more behind you.", 500, 300)), 1080, 2400)
        val ocr = listOf(VisibleTextLine("Word".repeat(199) + "😂There's more behind you.", listOf(100, 600, 900, 640)))
        val (lines, _) = UserScreenText.lines(snap, ocr)
        assertEquals(listOf("Word".repeat(199) + "…", "Word".repeat(199) + "…"), lines.map { it.text })
    }
}
