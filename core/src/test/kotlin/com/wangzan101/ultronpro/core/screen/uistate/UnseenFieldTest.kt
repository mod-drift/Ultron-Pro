package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.prompt.Feedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnseenFieldTest {
    private fun line(text: String, top: Int, left: Int = 100) = VisibleTextLine(text, listOf(left, top, left + 400, top + 40))

    private val chat = listOf(line("Zhang San", 50), line("See you tomorrow", 200))

    @Test fun typedTextNewlyOnScreenMatches() {
        val after = chat + line("Okay, I'm on the 7", 850)
        assertEquals(Verification.MATCH, UnseenField.verify("Okay, I'll be there at 7:00", chat, after, changed = true))
        // The markers, the spaces, the spaces, the same
        assertEquals(Verification.MATCH, UnseenField.verify("Okay, I'm 7.", chat, after, changed = false))
    }

    @Test fun textAlreadyOnScreenMustAppearOnceMore() {
        // There's "See you tomorrow" in the pre-typist chat: that's not exactly the one that goes in
        assertEquals(Verification.UNKNOWN, UnseenField.verify("See you tomorrow", chat, chat + line("Other", 850), changed = true))
        assertEquals(Verification.MATCH, UnseenField.verify("See you tomorrow", chat, chat + line("See you tomorrow", 850), changed = true))
    }

    @Test fun longTextIsCheckedByItsEnds() {
        val typed = "Can I meet you at the coffee shop downstairs at 3:00 this afternoon?"
        // OCR recognized a wrong character in the middle and split it into two lines
        val after = chat + line("At 3:00 this afternoon, downstairs", 800) + line("Can we meet at the curry shop?", 850)
        assertEquals(Verification.MATCH, UnseenField.verify(typed, chat, after, changed = true))
        assertEquals(Verification.UNKNOWN, UnseenField.verify(typed, chat, chat + line("It's 3:00 this afternoon", 800), changed = true))
    }

    @Test fun nothingChangedIsMismatchOnlyWhenBothReadsAgree() {
        assertEquals(Verification.MISMATCH, UnseenField.verify("Hello", chat, chat, changed = false))
        // I don't guess when I can't read
        assertEquals(Verification.UNKNOWN, UnseenField.verify("Hello", null, chat, changed = false))
        assertEquals(Verification.UNKNOWN, UnseenField.verify("Hello", chat, null, changed = false))
        assertEquals(Verification.UNKNOWN, UnseenField.verify("Hello", chat, chat, changed = true))
        // It’s all expressions and punctuation: there are no comparable words
        assertEquals(Verification.UNKNOWN, UnseenField.verify("👍!!", chat, chat + line("👍", 850), changed = true))
    }

    @Test fun keyboardLinesAreIgnored() {
        val ime = listOf(0, 600, 999, 999)
        val keyboard = line("Hello", 700)
        assertEquals(chat, UnseenField.outside(chat + keyboard, ime))
        assertEquals(chat + keyboard, UnseenField.outside(chat + keyboard, null))
        // The words in the candidate entries cannot be regarded as the words in the box
        assertEquals(Verification.UNKNOWN, UnseenField.verify("Hello", chat, UnseenField.outside(chat + keyboard, ime), changed = true))
    }

    @Test fun pastedWithoutKeyboardIsReportedLikeWithIt() {
        val after = chat + line("Okay", 850)
        for (keyboardUp in listOf(false, true)) {
            val r = UnseenField.typed("Okay", chat, after, changed = true, keyboardUp = keyboardUp) as ActionResult.Ok
            assertEquals(Verification.MATCH, r.verification)
            assertEquals(Feedback["type.unseen_pasted"], r.hint)
        }
        // Changed but no sign of this word: no guess, just hand it over
        val unknown = UnseenField.typed("Okay", chat, chat + line("Something else", 850), changed = true, keyboardUp = false) as ActionResult.Ok
        assertEquals(Verification.UNKNOWN, unknown.verification)
    }

    @Test fun nothingChangedWithoutKeyboardAsksToTapTheBoxFirst() {
        val r = UnseenField.typed("Okay", chat, chat, changed = false, keyboardUp = false) as ActionResult.Failed
        assertEquals("no_focus", r.reason)
        assertEquals(Feedback["type.unseen_not_focused"], r.hint)
        // The focus is indeed on the frame when you click the input method: the old paper didn't go in, the input tool said
        val up = UnseenField.typed("Okay", chat, chat, changed = false, keyboardUp = true) as ActionResult.Ok
        assertEquals(Verification.MISMATCH, up.verification)
    }

    @Test fun clearingWithoutKeyboardThatChangedNothingAsksToTapFirst() {
        val failed = UnseenField.cleared(ActionResult.Ok(changed = false), keyboardUp = false) as ActionResult.Failed
        assertEquals("no_focus", failed.reason)
        assertEquals(Feedback["clear.unseen_not_focused"], failed.hint)
        for ((changed, keyboardUp) in listOf(true to false, false to true, true to true)) {
            val r = UnseenField.cleared(ActionResult.Ok(changed = changed), keyboardUp) as ActionResult.Ok
            assertEquals(Feedback["clear.unseen_cleared"], r.hint)
        }
        val error = ActionResult.Failed("action_failed")
        assertTrue(UnseenField.cleared(error, keyboardUp = false) === error)
    }

    @Test fun atAPointNothingChangedMeansThePointDidNotTakeTheText() {
        for (keyboardUp in listOf(false, true)) {
            val r = UnseenField.typed("Okay", chat, chat, changed = false, keyboardUp = keyboardUp, atPoint = true) as ActionResult.Failed
            assertEquals(UnseenField.POINT_NOT_TYPED, r.reason)
            assertEquals(Feedback["type.point_not_typed"], r.hint)
        }
        val ok = UnseenField.typed("Okay", chat, chat + line("Okay", 850), changed = true, keyboardUp = false, atPoint = true) as ActionResult.Ok
        assertEquals(Verification.MATCH, ok.verification)
        val cleared = UnseenField.cleared(ActionResult.Ok(changed = false), keyboardUp = true, atPoint = true) as ActionResult.Failed
        assertEquals(UnseenField.POINT_NOT_TYPED, cleared.reason)
        assertEquals(UnseenField.POINT_NOT_TYPED, (UnseenField.tapSwitched("com.example.web") as ActionResult.Failed).reason)
    }
}
