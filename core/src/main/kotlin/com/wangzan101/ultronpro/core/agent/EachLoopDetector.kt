package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.tool.Verb

/**
 * Recognition of each action: remind the do_each once when the motif in the recent verb sequence "open details→ action→ return is repeated [REPEATS] times.
 * Look only at shape, not content; Fail and non-screen verbs are interrupted; The model disarmed itself after using do_each. Pure state machine, one instance per task.
 */
internal class EachLoopDetector {
    private val seq = ArrayDeque<Verb>()
    private var fired = false
    private var disarmed = false

    fun reset() = seq.clear()

    /** Feed a round of verbs ([ok] indicates success in this round); This reminder returns true (at most once per task). */
    fun feed(verb: Verb?, ok: Boolean): Boolean {
        if (verb == Verb.DoEach) disarmed = true
        if (verb == null || !ok || verb !in COUNTED) { reset(); return false }
        seq.addLast(verb)
        while (seq.size > WINDOW) seq.removeFirst()
        if (fired || disarmed) return false
        if (!repeating()) return false
        fired = true
        return true
    }

    /** The most recent [REPEATS]× l verbs have an L cycle, and the motif contains exactly one Back and at least one Tap (the signature returned → the action → details). */
    private fun repeating(): Boolean {
        for (l in 2..MAX_MOTIF) {
            if (seq.size < REPEATS * l) continue
            val window = seq.toList().takeLast(REPEATS * l)
            val motif = window.take(l)
            if (window.chunked(l).any { it != motif }) continue
            if (motif.count { it == Verb.Back } == 1 && Verb.Tap in motif) return true
        }
        return false
    }

    companion object {
        const val REPEATS = 3
        const val MAX_MOTIF = 5
        const val WINDOW = REPEATS * MAX_MOTIF
        private val COUNTED = setOf(
            Verb.Observe, Verb.ListElements, Verb.Tap, Verb.TypeText, Verb.ClearText,
            Verb.Scroll, Verb.Swipe, Verb.Back, Verb.PressKey, Verb.Wait, Verb.WaitFor,
        )
    }
}
