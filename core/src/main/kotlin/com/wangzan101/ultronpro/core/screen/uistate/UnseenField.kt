package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.prompt.Feedback

/**
 * Type into input boxes not visible in the tree (the app draws the interface itself; there are no input boxes in the tree, but it might hold the focus):
 * Characters are pasted into the clipboard but cannot be read back into the box; they can only compare the text read on the screen before and after typing (OCR).
 * No need to pop input methods: select all, paste keys are sent to the window holding the focus on this screen; the box holding the focus can be pasted without the input method.
 */
object UnseenField {
    private const val NO_FOCUS = "no_focus"
    /** Type on a dot, and after pasting, the front and back points remain unchanged: that point is not a typing box. */
    const val POINT_NOT_TYPED = "point_not_typed"

    /**
     * What to report after pasting. [keyboardUp]: Before pasting, the input method pops up on the screen (the focus is indeed on a certain box).
     * No input method pop-up, no text on the front or back screens changed at all (MISMATCH): Usually the focus is not on the frame, no_focus is reported. Please click the frame first, no more blindly re-gluing;
     * When popping the input method, submit the verification result as usual (if not entered, the input tool will report it).
     * [atPoint]: Click the point given by the model before pasting; If the previous and final moments do not change, it means the character was not caught at that point (regardless of whether it bounced the input method). Reporting [[POINT_NOT_TYPED], please ask the model to relocate the frame; do not retry automatically.
     */
    fun typed(
        text: String, before: List<VisibleTextLine>?, after: List<VisibleTextLine>?, changed: Boolean, keyboardUp: Boolean, atPoint: Boolean = false,
    ): ActionResult {
        val v = verify(text, before, after, changed)
        if (v == Verification.MISMATCH && atPoint) return ActionResult.Failed(POINT_NOT_TYPED, Feedback["type.point_not_typed"])
        if (v == Verification.MISMATCH && !keyboardUp) return ActionResult.Failed(NO_FOCUS, Feedback["type.unseen_not_focused"])
        return ActionResult.Ok(changed = changed, verification = v, hint = Feedback["type.unseen_pasted"])
    }

    /** After selecting all and adding the delete key, what does it say: No input method popping up, no interface changes at all. Same as [typed], please click the box first; The rest are handed over as is, with instructions for emptying the area as applied. [atPoint] and [typed]. */
    fun cleared(r: ActionResult, keyboardUp: Boolean, atPoint: Boolean = false): ActionResult = when {
        r !is ActionResult.Ok -> r
        r.changed == false && atPoint -> ActionResult.Failed(POINT_NOT_TYPED, Feedback["clear.point_not_cleared"])
        r.changed == false && !keyboardUp -> ActionResult.Failed(NO_FOCUS, Feedback["clear.unseen_not_focused"])
        else -> r.copy(hint = Feedback["clear.unseen_cleared"])
    }

    /** Clicking that point switches to [pkg] (clicking the link or button): No typing, please go back and find the frame again. */
    fun tapSwitched(pkg: String): ActionResult = ActionResult.Failed(POINT_NOT_TYPED, Feedback.format("type.point_switched", "pkg" to pkg))

    /** If the words to be checked (after removing spaces and punctuation) are this long, just look at the beginning and end [PROBE] characters: OCR often misrecognizes the middle few characters in long sentences. */
    private const val LONG = 16
    private const val PROBE = 6

    /**
     * Verification result: After typing, this text appears on the screen one more time than before typing, as [Verification.MATCH]; I read the text both front and back, the text is the same, and neither the interface nor the screen is changed to MISMATCH (not typed);
     * The rest (which one didn't read the words, changed but couldn't find this paragraph) are UNKNOWN, no guess. [changed]: Changes in the interface or screen before and after typing.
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

    /** Remove lines centered in [box] (0–999 [l,t,r,b], as in input method windows): words on the keyboard and candidate words do not count as words in the box. */
    fun outside(lines: List<VisibleTextLine>, box: List<Int>?): List<VisibleTextLine> {
        if (box == null || box.size != 4) return lines
        return lines.filterNot { l ->
            l.bounds.size == 4 && (l.bounds[0] + l.bounds[2]) / 2 in box[0]..box[2] && (l.bounds[1] + l.bounds[3]) / 2 in box[1]..box[3]
        }
    }

    /** Connecting from top to bottom, left to right; OCR breaks a sentence into several lines and misrecognizes punctuation and spaces, only comparing letters, numbers, and Chinese characters. */
    private fun joined(lines: List<VisibleTextLine>): String =
        lines.sortedWith(compareBy({ it.bounds.getOrElse(1) { 0 } }, { it.bounds.getOrElse(0) { 0 } })).joinToString("") { key(it.text) }

    private fun key(s: String) = s.lowercase().filter(Char::isLetterOrDigit)

    private fun count(hay: String, needle: String): Int {
        var n = 0; var i = hay.indexOf(needle)
        while (i >= 0) { n++; i = hay.indexOf(needle, i + needle.length) }
        return n
    }
}
