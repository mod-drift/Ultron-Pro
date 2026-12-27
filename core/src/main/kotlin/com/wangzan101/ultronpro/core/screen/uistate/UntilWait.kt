package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.tool.Until
import com.wangzan101.ultronpro.core.tool.UntilOutcome
import com.wangzan101.ultronpro.core.run.waitOrSteer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** At least this long interval between two screen reads: interface events come in waves, so you don't have to read every single one. */
private const val MIN_GAP_MS = 200L
/** When a port does not report interface events, reread every such period; It is also the longest interval between two times to check if the user has interrupted. */
private const val POLL_MS = 500L
/** When the interface is stable, each time the upper limit is set by the port (the port is determined by its own quiet duration). */
private const val STABLE_SLICE_MS = 1_500L
/** Unexpected pages must be read several times in a row before counting (when page transitions, the new and old windows will briefly appear simultaneously). */
private const val CONFIRM_READS = 2

/**
 * Waiting after completing one step in a batch of actions: use [Until] to read the screen one by one (without registering the number) for a literal comparison. The same setup for mobile phones and web pages, only [ScreenPort] is used to compare the screen reading results.
 * If a port has interface events, wake up early ([ScreenPort.awaitChange]), otherwise reread after a while. Noticed surprises (pop-ups, other bags coming on, changing apps),
 * When the user interrupts and the time limit is reached, the user stops waiting and returns the phone for the model to judge. The reference is the screen that starts the waiting time: this step itself triggers the switch and is separately verified by the execution entry.
 */
internal class UntilWait(
    private val screen: ScreenPort,
    private val read: suspend () -> ScreenSnapshot?,
    private val clock: () -> Long,
    private val interrupted: () -> Boolean,
) {
    suspend fun run(until: Until): UntilOutcome {
        val start = clock()
        val timeout = until.timeoutMs.coerceIn(0, Until.MAX_MS)
        // When the clock doesn't run (tests, clock errors), it must also end: each round takes at least MIN_GAP_MS
        val maxRounds = timeout / MIN_GAP_MS + 2
        var base: ScreenSnapshot? = null
        var stableNow = false
        var suspect: String? = null
        var seen = 0
        fun done(met: Boolean, stopped: String?) = UntilOutcome(met, stopped, (clock() - start).coerceAtLeast(0))
        repeat(maxRounds.toInt()) {
            val snap = read()
            if (snap != null) {
                val first = base ?: snap.also { base = it }
                // If there is an accident, this round does not count: the words shown behind the pop-up do not mean you can continue
                val odd = unexpected(first, snap, until)
                if (odd == null && (!until.stable || stableNow) && holds(until, snap)) return done(true, null)
                if (odd != null && odd == suspect) seen++ else { suspect = odd; seen = if (odd == null) 0 else 1 }
                // When the page popup is hanging, the page stops and does not need to be read again to confirm
                if (suspect != null && (seen >= CONFIRM_READS || snap.web?.dialog != null)) return done(false, suspect)
            }
            if (interrupted()) return done(false, UntilOutcome.NEW_MESSAGE)
            val left = timeout - (clock() - start)
            if (left <= 0) return done(false, UntilOutcome.TIMEOUT)
            // Each wait segment ends immediately when the user interjects (see waitOrSteer), without waiting for the next round
            if (until.stable) {
                stableNow = waitOrSteer { waitStable(minOf(left, STABLE_SLICE_MS)) } ?: return done(false, UntilOutcome.NEW_MESSAGE)
            } else if (waitOrSteer { awaitChange(minOf(left, POLL_MS)) } ?: return done(false, UntilOutcome.NEW_MESSAGE)) {
                delay(MIN_GAP_MS)
            }
        }
        return done(false, UntilOutcome.TIMEOUT)
    }

    private suspend fun waitStable(ms: Long): Boolean =
        try { screen.waitStable(ms) } catch (e: CancellationException) { throw e } catch (e: Exception) { delay(ms); false }

    private suspend fun awaitChange(ms: Long): Boolean =
        try { screen.awaitChange(ms) } catch (e: CancellationException) { throw e } catch (e: Exception) { delay(ms); false }

    companion object {
        /** Whether the condition is valid at this moment (depends only on the few items given); Just like the 'expect' check in the action result, compare by element name, case-indiscriminate. */
        fun holds(until: Until, s: ScreenSnapshot): Boolean {
            val names = s.elements.map { it.name }
            until.appears?.trim()?.let { want -> if (names.none { it.contains(want, ignoreCase = true) }) return false }
            // Reading nothing (protected, unreadable) does not count as "gone"
            until.gone?.trim()?.let { gone -> if (names.isEmpty() || names.any { it.contains(gone, ignoreCase = true) }) return false }
            until.place?.trim()?.let { p -> if (!inPlace(s, p)) return false }
            return true
        }

        private fun inPlace(s: ScreenSnapshot, p: String) =
            s.packageName?.contains(p, ignoreCase = true) == true || s.web?.url?.contains(p, ignoreCase = true) == true

        /**
         * Compared to the screen [base] at the start of the wait, is there any obvious surprise at this moment [now]? Not null.
         * The page pop-up is hanging, and the same app has an extra app window [UntilOutcome.POPUP]; Applications or system windows with extra packages are [UntilOutcome.SYSTEM_DIALOG];
         * Switch the front end to another app (and not the one [[[0] is waiting for) to [UntilOutcome.APP_SWITCHED]. Switching sites on a webpage is a normal redirect, not a change of app.
         */
        fun unexpected(base: ScreenSnapshot, now: ScreenSnapshot, until: Until): String? {
            if (now.web?.dialog != null && base.web?.dialog == null) return UntilOutcome.POPUP
            val top = now.packageName
            val foreign = { s: ScreenSnapshot ->
                s.windows.filter { it.type in OVERLAY_TYPES && it.packageName != null && it.packageName != s.packageName }.map { it.id }.toSet()
            }
            if ((foreign(now) - foreign(base)).isNotEmpty()) return UntilOutcome.SYSTEM_DIALOG
            if (now.web == null && top != null && top != base.packageName && until.place?.let { inPlace(now, it.trim()) } != true) return UntilOutcome.APP_SWITCHED
            val own = { s: ScreenSnapshot -> s.windows.count { it.type == APPLICATION && it.packageName == top } }
            if (top == base.packageName && own(now) > own(base)) return UntilOutcome.POPUP
            return null
        }

        private const val APPLICATION = "application"
        private val OVERLAY_TYPES = setOf(APPLICATION, "system")
    }
}
