package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.prompt.Feedback

/**
 * Typing into the input box that cannot be seen in the tree (the App draws its own interface, there is no input box in the tree, but it may hold the focus):
 * The characters are pasted into the clipboard, and the characters in the box cannot be read back. They can only be compared with the characters read on the screen before and after typing (OCR).
 * Does not require the input method to be played: Select all and paste keys are sent to the window with focus on this screen, and the frame with focus will be pasted without input method.
 */
object UnseenField {
    private const val NO_FOCUS = "no_focus"
    /** Type at a point, and the point before and after pasting remains unchanged: that point is not a typing box. */
    const val POINT_NOT_TYPED = "point_not_typed"

    /**
     * What to report after pasting. [keyboardUp]: The input method is playing on the screen before pasting (the focus is indeed on a certain box).
     * There is no input method, and the words on the front and rear screens have not changed at all (MISMATCH): Most of the focus is not on the frame, and no_focus is reported. Please click the frame first, and do not blindly re-attach it;
     * The verification result will still be handed over when playing the input method (if the input method is not entered, the input tool will report it).
     * [atPoint]: Click on the point given by the model first and then paste it; if the point does not change before and after, it means that the point does not catch the word (regardless of whether the input method is played or not), [POINT_NOT_TYPED] is reported, please find the frame again in the model, and it will not automatically retry.
     */
    fun typed(
        text: String, before: List<VisibleTextLine>?, after: List<VisibleTextLine>?, changed: Boolean, keyboardUp: Boolean, atPoint: Boolean = false,
    ): ActionResult {
        val v = verify(text, before, after, changed)
        if (v == Verification.MISMATCH && atPoint) return ActionResult.Failed(POINT_NOT_TYPED, Feedback["type.point_not_typed"])
        if (v == Verification.MISMATCH && !keyboardUp) return ActionResult.Failed(NO_FOCUS, Feedback["type.unseen_not_focused"])
        return ActionResult.Ok(changed = changed, verification = v, hint = Feedback["type.unseen_pasted"])
    }

    /** What will be reported after selecting all and adding the delete key: If the input method is not played and the interface has not changed at all, the same as [typed]. Please click the box on the model first; hand over the rest as they are, and attach the clearing method. [atPoint] Same as [typed]. */
    fun cleared(r: ActionResult, keyboardUp: Boolean, atPoint: Boolean = false): ActionResult = when {
        r !is ActionResult.Ok -> r
        r.changed == false && atPoint -> ActionResult.Failed(POINT_NOT_TYPED, Feedback["clear.point_not_cleared"])
        r.changed == false && !keyboardUp -> ActionResult.Failed(NO_FOCUS, Feedback["clear.unseen_not_focused"])
        else -> r.copy(hint = Feedback["clear.unseen_cleared"])
    }

    /** Click on that point to switch to [pkg] (click on the link or button): No typing, please go back and find the frame again. */
    fun tapSwitched(pkg: String): ActionResult = ActionResult.Failed(POINT_NOT_TYPED, Feedback.format("type.point_switched", "pkg" to pkg))

    /** When the words to be checked (after removing blanks and punctuation) exceed this length, only look at the beginning and [PROBE] words at the end: long sentences OCR often misunderstands the middle words. */
    private const val LONG = 16
    private const val PROBE = 6

    /**
     * Verification results: The word appears one more time on the screen after typing than before typing, which is [Verification.MATCH]; the words are read both before and after, but the words are the same, and the interface and screen do not move, which is MISMATCH (not typed);
     * The rest (which time I didn’t read the word, changed but can’t find the word) are UNKNOWN, don’t guess. [changed]: The interface or screen has changed before and after typing.
     */
    fun verify(typed: String, before: List<VisibleTextLine>?, after: List<VisibleTextLine>?, changed: Boolean): Verification {
        val want = key(typed)
        if (after != null && before != null && want.isNotEmpty()) {
            val probes = if (want.length <= LONG) listOf(want) else listOf(want.take(PROBE), want.takeLast(PROBE))
            val a = joined(after); val b = joined(before)
            if (probes.all { count(a, it) > count(b, it) }) return Verification.MATCH
        }
        if (!changed && after != null && before != null && joined(after) == joined(before)) return Verification.MISMATCH
        return Verification.UNKNOWN
    }

    /** Remove rows whose center falls in [box] ([l,t,r,b] of 0–999, such as input method window): words on the keyboard and candidate words are not counted in the box. */
    fun outside(lines: List<VisibleTextLine>, box: List<Int>?): List<VisibleTextLine> {
        if (box == null || box.size != 4) return lines
        return lines.filterNot { l ->
            l.bounds.size == 4 && (l.bounds[0] + l.bounds[2]) / 2 in box[0]..box[2] && (l.bounds[1] + l.bounds[3]) / 2 in box[1]..box[3]
        }
    }

    /** Connect from top to bottom, left to right; OCR will split a sentence into several lines, and will also misunderstand punctuation and spaces, only letters, numbers and Chinese characters. */
    private fun joined(lines: List<VisibleTextLine>): String =
        lines.sortedWith(compareBy({ it.bounds.getOrElse(1) { 0 } }, { it.bounds.getOrElse(0) { 0 } })).joinToString("") { key(it.text) }

    private fun key(s: String) = s.lowercase().filter(Char::isLetterOrDigit)

    private fun count(hay: String, needle: String): Int {
        var n = 0; var i = hay.indexOf(needle)
        while (i >= 0) { n++; i = hay.indexOf(needle, i + needle.length) }
        return n
    }
}
